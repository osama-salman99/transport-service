package work.osmosis.transport.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import work.osmosis.transport.config.TransportProperties;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * The drawn shape of a single bus journey, for the "route ahead" overlay on the live map.
 *
 * <p>drgl exposes {@code /journey/{id}/{date}/polyline} as {@code {"polyLines":[<google-encoded>]}}.
 * This is on a public, un-walled board, so the id and date are pinned to a strict shape before
 * they ever reach drgl — only a well-formed journey id (operator:line:trip) can, which keeps the endpoint from
 * being usable as an open proxy (the reason the old raw pass-through proxy was removed).
 */
@Service
public class JourneyShapeService {

    private static final Logger log = LoggerFactory.getLogger(JourneyShapeService.class);

    private static final Pattern ID_RE = Pattern.compile("[A-Z]{2,8}:\\d+:\\d+");
    private static final Pattern DATE_RE = Pattern.compile("\\d{8}");
    private static final long CACHE_TTL_MS = 5 * 60_000;   // a journey's shape does not change
    // Cache an *empty* result too, on a short TTL: this is a public, un-walled endpoint, so
    // without a negative cache a bogus or shape-less id drives a fresh drgl fetch on every
    // single request (an outbound-amplification lever). Mirrors JourneyRouteService.
    private static final long NEGATIVE_TTL_MS = 45_000;
    // Bound the map so distinct ids can't grow it without limit (same guard as JourneyRouteService).
    private static final int MAX_CACHE_ENTRIES = 1000;

    private final RestTemplate rt;
    private final String baseUrl;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(List<double[]> pts, long expiry) {}

    public JourneyShapeService(RestTemplate rt, TransportProperties props) {
        this.rt = rt;
        this.baseUrl = props.getDrgl().getBaseUrl();
    }

    /** True when the id/date are well-formed enough to forward to drgl. */
    public boolean valid(String id, String date) {
        return id != null && date != null && ID_RE.matcher(id).matches() && DATE_RE.matcher(date).matches();
    }

    /** Ordered [lat,lon] vertices of the whole journey shape (start → end), or empty. */
    public List<double[]> shape(String id, String date) {
        String key = id + ":" + date;
        long now = System.currentTimeMillis();
        Cached c = cache.get(key);
        if (c != null && now < c.expiry()) return c.pts();

        List<double[]> pts = fetch(id, date);
        // Cache the outcome -- a hit for CACHE_TTL_MS, an empty/failed fetch for the short
        // NEGATIVE_TTL_MS -- so a repeated bogus id can't re-hit drgl every request. Bound the map.
        if (cache.size() >= MAX_CACHE_ENTRIES) cache.clear();
        cache.put(key, new Cached(pts, now + (pts.isEmpty() ? NEGATIVE_TTL_MS : CACHE_TTL_MS)));
        return pts;
    }

    private List<double[]> fetch(String id, String date) {
        // Build via path segments so the ':' in the id is percent-encoded rather than parsed as
        // a scheme/authority delimiter — the old raw-string URL is exactly what silently failed.
        URI uri = UriComponentsBuilder.fromUriString(baseUrl)
                .pathSegment("journey", id, date, "polyline")
                .build().encode().toUri();
        try {
            String body = rt.getForObject(uri, String.class);
            if (body == null) return List.of();
            JsonNode lines = mapper.readTree(body).path("polyLines");
            List<double[]> out = new ArrayList<>();
            if (lines.isArray()) {
                for (JsonNode line : lines) decodeInto(line.asText(), out);
            }
            return out;
        } catch (Exception e) {
            log.warn("Could not fetch shape for {} {}: {}", id, date, e.getMessage());
            return List.of();
        }
    }

    /** Google "Encoded Polyline Algorithm Format" → appended [lat,lon] pairs. */
    private static void decodeInto(String enc, List<double[]> out) {
        int index = 0, len = enc.length(), lat = 0, lng = 0;
        while (index < len) {
            int b, shift = 0, result = 0;
            do { b = enc.charAt(index++) - 63; result |= (b & 0x1f) << shift; shift += 5; } while (b >= 0x20);
            lat += (result & 1) != 0 ? ~(result >> 1) : (result >> 1);
            shift = 0; result = 0;
            do { b = enc.charAt(index++) - 63; result |= (b & 0x1f) << shift; shift += 5; } while (b >= 0x20);
            lng += (result & 1) != 0 ? ~(result >> 1) : (result >> 1);
            out.add(new double[]{ lat / 1e5, lng / 1e5 });
        }
    }
}
