package work.osmosis.transport.service;

import com.google.protobuf.CodedInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import work.osmosis.transport.config.TransportProperties;
import work.osmosis.transport.model.VehicleInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Parses the OVapi GTFS-RT vehicle positions protobuf feed and returns live
 * positions for the configured lines.
 *
 * GTFS-RT wire layout (simplified to the fields we need):
 *   FeedMessage  { repeated FeedEntity entity = 1 }
 *   FeedEntity   { VehiclePosition vehicle = 4 }
 *   VehiclePosition { TripDescriptor trip = 1; Position position = 3 }
 *   TripDescriptor  { string trip_id = 1 }
 *   Position        { float lat=1; float lon=2; float bearing=3; float speed=5 }
 */
@Service
public class GtfsRtService {

    private static final Logger log = LoggerFactory.getLogger(GtfsRtService.class);
    private static final String FEED_URL = "https://gtfs.ovapi.nl/nl/vehiclePositions.pb";
    private static final long CACHE_TTL_MS = 3_000;
    // ovapi rate-limits GETs on this feed (~3/min); the 15s recorder poll out-runs it, so a large
    // fraction of fetches come back 429. Re-hitting it every CACHE_TTL_MS then just keeps us pinned
    // at the limit -- back off far longer on a 429 so we stop hammering and ovapi's window resets.
    // (What callers get during the backoff is the last-good snapshot either way, so this changes no
    // recorded/displayed data -- it only cuts the futile requests, which lets us recover sooner.)
    private static final long RATE_LIMIT_BACKOFF_MS = 45_000;

    private final RestTemplate restTemplate;
    private final Set<String> trackedPrefixes;

    private volatile List<VehicleInfo> cachedVehicles = List.of();
    private volatile long cacheExpiry = 0;
    // When cachedVehicles was last actually (successfully) fetched — not served-from-cache
    // during a 429 backoff. The telemetry recorder keys on this so it doesn't append the
    // same stale snapshot repeatedly (which would teach the ETA model that buses freeze).
    private volatile long lastFetchAt = 0;

    public GtfsRtService(RestTemplate restTemplate, TransportProperties props) {
        this.restTemplate = restTemplate;
        // Trip ids encode the line as 1000 + line number: line 21 -> "OP:1021:".
        this.trackedPrefixes = props.getTrackedLines().stream()
                .map(line -> "OP:" + (1000 + line) + ":")
                .collect(Collectors.toUnmodifiableSet());
    }

    public List<VehicleInfo> getOpVehicles() {
        long now = System.currentTimeMillis();
        if (now < cacheExpiry) return cachedVehicles;
        try {
            byte[] bytes = restTemplate.getForObject(FEED_URL, byte[].class);
            if (bytes != null) {
                List<VehicleInfo> vehicles = parseFeed(bytes);
                cachedVehicles = vehicles;
                cacheExpiry = now + CACHE_TTL_MS;
                lastFetchAt = now;
                log.debug("GTFS-RT: {} OP vehicles", vehicles.size());
            }
        } catch (Exception e) {
            // Negative-cache the failure too: otherwise cacheExpiry never advances during an
            // upstream outage and every client poll (~15s) re-hits the dead feed with no backoff.
            // A 429 is ovapi rate-limiting us -- back off far longer so we stop tripping it.
            boolean rateLimited = e instanceof org.springframework.web.client.HttpClientErrorException hce
                    && hce.getStatusCode().value() == 429;
            if (rateLimited) {
                // Expected and already handled (we back off and serve last-good), so don't WARN-spam
                // the journal ~30x/hour with ovapi's full HTML 429 body -- it drowns out real warnings.
                log.debug("GTFS-RT rate-limited (429); backing off {}ms", RATE_LIMIT_BACKOFF_MS);
            } else {
                log.warn("GTFS-RT fetch failed: {}", e.getMessage());
            }
            cacheExpiry = now + (rateLimited ? RATE_LIMIT_BACKOFF_MS : CACHE_TTL_MS);
        }
        return cachedVehicles;
    }

    /** Epoch-ms of the last successful OP fetch (not a cache/backoff serve); 0 before the
     *  first one. The telemetry recorder uses it to skip re-recording an unchanged snapshot. */
    public long lastOpFetchAt() {
        return lastFetchAt;
    }

    // ── protobuf parsing ────────────────────────────────────────────────────

    private List<VehicleInfo> parseFeed(byte[] bytes) throws IOException {
        List<VehicleInfo> result = new ArrayList<>();
        CodedInputStream in = CodedInputStream.newInstance(bytes);
        while (!in.isAtEnd()) {
            int tag = in.readTag();
            if (fieldOf(tag) == 2 && wireOf(tag) == 2) { // entity (field 2 in FeedMessage)
                byte[] entityBytes = in.readByteArray();
                parseEntity(entityBytes, result);
            } else {
                in.skipField(tag);
            }
        }
        return result;
    }

    // OVapi-specific structure (non-standard):
    //   FeedEntity.field 1 = entity id string == trip_id (e.g. "2026-06-22:OP:1021:1046")
    //   FeedEntity.field 4 = VehiclePosition
    //     VehiclePosition.field 2 = Position  (standard has this at field 3)
    private void parseEntity(byte[] bytes, List<VehicleInfo> out) throws IOException {
        CodedInputStream in = CodedInputStream.newInstance(bytes);
        String tripId = null;
        float lat = Float.NaN, lon = 0, bearing = 0, speed = 0;

        while (!in.isAtEnd()) {
            int tag = in.readTag();
            int field = fieldOf(tag);
            if (field == 1 && wireOf(tag) == 2) {       // entity id = trip_id
                tripId = in.readString();
            } else if (field == 4 && wireOf(tag) == 2) { // vehicle position
                float[] pos = readPosition(in.readByteArray());
                if (pos != null) { lat = pos[0]; lon = pos[1]; bearing = pos[2]; speed = pos[3]; }
            } else {
                in.skipField(tag);
            }
        }

        if (tripId == null || Float.isNaN(lat)) return;
        String bareId = stripDatePrefix(tripId);
        if (trackedPrefixes.stream().noneMatch(bareId::startsWith)) return;
        out.add(new VehicleInfo(bareId, extractLineNumber(bareId), lat, lon, bearing, speed));
    }

    // OVapi puts Position at field 2 of VehiclePosition (standard GTFS-RT uses field 3)
    private float[] readPosition(byte[] bytes) throws IOException {
        CodedInputStream in = CodedInputStream.newInstance(bytes);
        float lat = Float.NaN, lon = 0, bearing = 0, speed = 0;
        while (!in.isAtEnd()) {
            int tag = in.readTag();
            int field = fieldOf(tag);
            if (field == 2 && wireOf(tag) == 2) { // Position sub-message
                float[] p = readLatLonBearing(in.readByteArray());
                if (p != null) { lat = p[0]; lon = p[1]; bearing = p[2]; speed = p[3]; }
            } else {
                in.skipField(tag);
            }
        }
        return Float.isNaN(lat) ? null : new float[]{lat, lon, bearing, speed};
    }

    private float[] readLatLonBearing(byte[] bytes) throws IOException {
        CodedInputStream in = CodedInputStream.newInstance(bytes);
        float lat = Float.NaN, lon = 0, bearing = 0, speed = 0;
        while (!in.isAtEnd()) {
            int tag = in.readTag();
            switch (fieldOf(tag)) {
                case 1 -> lat = in.readFloat();
                case 2 -> lon = in.readFloat();
                case 3 -> bearing = in.readFloat();
                case 5 -> speed = in.readFloat();   // Position.speed (m/s); ovapi omits it today so this stays 0
                default -> in.skipField(tag);
            }
        }
        return Float.isNaN(lat) ? null : new float[]{lat, lon, bearing, speed};
    }

    private static int fieldOf(int tag) { return tag >>> 3; }
    private static int wireOf(int tag)  { return tag & 0x7; }

    // "2026-06-22:OP:1021:1045" → "OP:1021:1045"
    private String stripDatePrefix(String tripId) {
        int idx = tripId.indexOf("OP:");
        return idx > 0 ? tripId.substring(idx) : tripId;
    }

    // "OP:1021:1045" → "21"
    private String extractLineNumber(String bareId) {
        String[] parts = bareId.split(":");
        if (parts.length < 2) return bareId;
        try { return String.valueOf(Integer.parseInt(parts[1].substring(1))); }
        catch (NumberFormatException e) { return parts[1]; }
    }
}
