package work.osmosis.transport.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import work.osmosis.transport.config.TransportProperties;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The ordered list of stops a journey calls at, from drgl's journey page.
 *
 * This is what lets us answer "does this bus actually take me from A to B?" — a
 * bus is only relevant if it calls at A and then, later, at B. Destination labels
 * cannot answer that: a line 21 signed "Heuvelstad" passes Heuvelstad Station and keeps
 * going to Bergveld, so the label points the opposite way to the travel direction.
 *
 * A journey's stop sequence never changes, so it is cached for the whole day.
 */
@Service
public class JourneyRouteService {

    private static final Logger log = LoggerFactory.getLogger(JourneyRouteService.class);
    private static final Pattern STOP_HREF = Pattern.compile("/stop/(NL:S:\\d+)");
    private static final int FETCH_TIMEOUT_MS = 10_000;

    private final TransportProperties props;
    private final Map<String, List<String>> cache = new ConcurrentHashMap<>();
    private volatile String cacheDate = "";

    public JourneyRouteService(TransportProperties props) {
        this.props = props;
    }

    /** Ordered stop codes for a journey, or an empty list if it could not be fetched. */
    public List<String> stopSequence(String journeyId, String journeyDate) {
        if (!journeyDate.equals(cacheDate)) {
            cache.clear();
            cacheDate = journeyDate;
        }
        List<String> cached = cache.get(journeyId);
        if (cached != null) return cached;

        // Deliberately not computeIfAbsent: a failed fetch must not be cached, or a
        // single blip would hide that bus for the rest of the day. A concurrent
        // double-fetch is harmless.
        List<String> seq = fetch(journeyId, journeyDate);
        if (!seq.isEmpty()) cache.put(journeyId, seq);
        return seq;
    }

    /** True when the journey calls at {@code from} and then later at {@code to}. */
    public boolean travelsBetween(String journeyId, String journeyDate, String from, String to) {
        List<String> seq = stopSequence(journeyId, journeyDate);
        int i = seq.indexOf(from);
        if (i < 0) return false;
        return seq.subList(i + 1, seq.size()).contains(to);
    }

    private List<String> fetch(String journeyId, String journeyDate) {
        String url = props.getDrgl().getBaseUrl() + "/journey/" + journeyId + "/" + journeyDate;
        try {
            Document doc = Jsoup.connect(url)
                    .userAgent("transport.example.test/1.0")
                    .timeout(FETCH_TIMEOUT_MS)
                    .get();

            List<String> codes = new ArrayList<>();
            for (Element a : doc.select("a[href*='/stop/']")) {
                Matcher m = STOP_HREF.matcher(a.attr("href"));
                if (m.find()) codes.add(m.group(1));
            }
            return codes;
        } catch (Exception e) {
            log.warn("Could not fetch route for journey {}: {}", journeyId, e.getMessage());
            return List.of();
        }
    }
}
