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
import java.util.concurrent.CompletableFuture;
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

    private static final int MAX_CACHE_ENTRIES = 1000;

    /**
     * How long a genuinely empty route is remembered before we try drgl again. A journey
     * page that loads (HTTP 200) but yields no stops is either a drgl markup change or a
     * momentarily blank page; without this every 15s client poll would re-scrape every such
     * journey from drgl (a fetch-storm the moment the markup drifts). A real fetch *error*
     * is still never cached — see stopSequence — so a transient network blip retries at once.
     * Reverse this by returning {@code List.of()} for empty results (never cache empties).
     */
    private static final long NEGATIVE_TTL_MS = 45_000;

    /** How the journey's own stop sequence answers "does this bus take me towards X?". */
    public enum Direction {
        /** The journey calls at the boarding stop and then, later, at the target. */
        TO_STATION,
        /** A successful fetch that definitively does NOT reach the target after the stop. */
        AWAY,
        /** The route could not be determined (fetch failed) — direction is unknown. */
        UNKNOWN
    }

    private final TransportProperties props;
    // Keyed by (journeyDate, journeyId) — see stopSequence for why the date is part of the key.
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();
    // In-flight fetches, keyed the same, so concurrent callers share one upstream request
    // instead of each hammering drgl for the same journey (warmCaches + a board load overlap).
    private final Map<String, CompletableFuture<List<String>>> inflight = new ConcurrentHashMap<>();

    public JourneyRouteService(TransportProperties props) {
        this.props = props;
    }

    private record CacheEntry(List<String> seq, long expiresAt) {}

    /** Ordered stop codes for a journey, or an empty list if it could not be fetched. */
    public List<String> stopSequence(String journeyId, String journeyDate) {
        String key = journeyDate + '\t' + journeyId;
        CacheEntry cached = cache.get(key);
        if (cached != null && System.currentTimeMillis() < cached.expiresAt()) return cached.seq();

        // Single-flight: the first caller creates the future and does the fetch; any concurrent
        // caller for the same journey awaits it rather than firing its own request. Deliberately
        // not computeIfAbsent on the cache itself, because a failed fetch must not be cached (a
        // single blip would otherwise hide that bus for the rest of the day).
        CompletableFuture<List<String>> future = new CompletableFuture<>();
        CompletableFuture<List<String>> existing = inflight.putIfAbsent(key, future);
        if (existing != null) return existing.join();

        try {
            // Re-check under the in-flight guard: another thread may have just populated it.
            CacheEntry recheck = cache.get(key);
            if (recheck != null && System.currentTimeMillis() < recheck.expiresAt()) {
                future.complete(recheck.seq());
                return recheck.seq();
            }

            FetchResult r = fetch(journeyId, journeyDate);
            List<String> seq;
            if (!r.ok()) {
                // A real fetch error — never cached, retried on the next call.
                seq = List.of();
            } else {
                // The key includes the date so the two dates in play across midnight coexist.
                // The old design kept a single cacheDate and cleared the WHOLE cache on any
                // date change; around 23:50-00:15 the drgl panels hold both today- and
                // tomorrow-dated journeys, so every refresh alternated dates and wiped the
                // cache twice per 15s poll. Bound growth with a coarse cap (a day is well
                // under it; this clears at most once every several days).
                if (cache.size() >= MAX_CACHE_ENTRIES) cache.clear();
                seq = r.seq();
                // A real route never changes → keep for the day (cap-cleared). A genuine
                // empty (200, no stops) is only held for NEGATIVE_TTL_MS to avoid a storm.
                long expiresAt = seq.isEmpty()
                        ? System.currentTimeMillis() + NEGATIVE_TTL_MS
                        : Long.MAX_VALUE;
                cache.put(key, new CacheEntry(seq, expiresAt));
            }
            future.complete(seq);
            return seq;
        } finally {
            // Complete the future however we leave -- a normal return already did; a
            // RuntimeException *or* an Error (e.g. an OOM mid-fetch) would otherwise leave it
            // forever unresolved, hanging every concurrent caller parked in existing.join().
            // Empty result matches graceful degradation; the throwable still propagates here.
            if (!future.isDone()) future.complete(List.of());
            inflight.remove(key, future);
        }
    }

    /**
     * Which way a journey runs relative to the target, from its own stop sequence.
     *
     * <p>Crucially distinguishes a definitive negative (a route we fetched that simply does
     * not reach {@code to} after {@code from}) from an <em>unknown</em> direction caused by a
     * failed route fetch. The caller must NOT treat unknown as AWAY: on a drgl blip a bus
     * genuinely heading to the station would otherwise vanish from the TO board and reappear
     * on the AWAY board. Unknown buses are dropped instead.
     */
    public Direction directionAlong(String journeyId, String journeyDate, String from, String to) {
        return classify(stopSequence(journeyId, journeyDate), from, to);
    }

    /** Pure classification of a stop sequence — see {@link #directionAlong}. */
    static Direction classify(List<String> seq, String from, String to) {
        if (seq.isEmpty()) return Direction.UNKNOWN;
        int i = seq.indexOf(from);
        if (i >= 0 && seq.subList(i + 1, seq.size()).contains(to)) return Direction.TO_STATION;
        return Direction.AWAY;
    }

    /** True when the journey calls at {@code from} and then later at {@code to}. */
    public boolean travelsBetween(String journeyId, String journeyDate, String from, String to) {
        return directionAlong(journeyId, journeyDate, from, to) == Direction.TO_STATION;
    }

    // Package-private (not private) so the single-flight regression test can override fetch()
    // to throw, exercising the "future completed on any Throwable" path in stopSequence().
    record FetchResult(List<String> seq, boolean ok) {}

    protected FetchResult fetch(String journeyId, String journeyDate) {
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
            // ok=true even when empty: the page loaded, so this is a genuine empty (markup
            // change or a blank page), safe to negative-cache — not a fetch error.
            return new FetchResult(codes, true);
        } catch (Exception e) {
            log.warn("Could not fetch route for journey {}: {}", journeyId, e.getMessage());
            return new FetchResult(List.of(), false);
        }
    }
}
