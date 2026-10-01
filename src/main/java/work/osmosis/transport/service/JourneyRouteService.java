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
 * This is what lets us answer "does this tram actually take me from A to B?" — a
 * vehicle is only relevant if it calls at A and then, later, at B. Destination labels
 * cannot answer that: a headsign names the end of the line, not every stop on the way,
 * and some lines run past the stop they are signed for.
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

    /**
     * What a journey's stop sequence says about one trip.
     *
     * @param known  false when the route could not be fetched — the caller must drop the
     *               vehicle rather than guess, or a drgl blip would misfile it
     * @param alight the stop you would get off at, or null when the journey does not reach
     *               any of the targets after the boarding stop
     */
    public record Match(boolean known, String alight) {
        public boolean takesYouThere() { return known && alight != null; }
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

    /**
     * One stop on a journey, with its timetable times as minutes after midnight (-1 when drgl
     * lists none: the first stop has no arrival, the last no departure). Timetable times, not
     * live ones, so a cached route stays right all day.
     */
    record Call(String code, int arrival, int departure) {}

    private record CacheEntry(List<Call> calls, List<String> seq, long expiresAt) {}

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
                seq = r.calls().stream().map(Call::code).toList();
                // A real route never changes → keep for the day (cap-cleared). A genuine
                // empty (200, no stops) is only held for NEGATIVE_TTL_MS to avoid a storm.
                long expiresAt = seq.isEmpty()
                        ? System.currentTimeMillis() + NEGATIVE_TTL_MS
                        : Long.MAX_VALUE;
                cache.put(key, new CacheEntry(r.calls(), seq, expiresAt));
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
     * Timetabled minutes from leaving {@code from} to arriving at {@code alight} on this
     * journey, or null when the route or either time is unknown.
     */
    public Integer rideMinutes(String journeyId, String journeyDate, String from, String alight) {
        if (alight == null) return null;
        stopSequence(journeyId, journeyDate);   // makes sure the route is cached
        CacheEntry e = cache.get(journeyDate + '\t' + journeyId);
        return e == null ? null : rideMinutes(e.calls(), from, alight);
    }

    /** Pure part of {@link #rideMinutes(String, String, String, String)}. */
    static Integer rideMinutes(List<Call> calls, String from, String alight) {
        int i = -1;
        for (int k = 0; k < calls.size(); k++) if (calls.get(k).code().equals(from)) { i = k; break; }
        if (i < 0) return null;
        for (int k = i + 1; k < calls.size(); k++) {
            if (!calls.get(k).code().equals(alight)) continue;
            Call a = calls.get(i), b = calls.get(k);
            int leave = a.departure() >= 0 ? a.departure() : a.arrival();
            int reach = b.arrival() >= 0 ? b.arrival() : b.departure();
            if (leave < 0 || reach < 0) return null;
            return Math.floorMod(reach - leave, 24 * 60);   // a ride across midnight wraps
        }
        return null;
    }

    /** Whether this journey takes you from {@code from} to one of {@code targets}. */
    public Match match(String journeyId, String journeyDate, String from, List<String> targets) {
        return match(stopSequence(journeyId, journeyDate), from, targets);
    }

    /**
     * Pure matching of a stop sequence. An empty sequence means the fetch failed, which is
     * UNKNOWN, never "doesn't go there". The targets are in order of preference, so a tram
     * that reaches several of them is matched to the first one listed — not the first one
     * it happens to reach.
     */
    static Match match(List<String> seq, String from, List<String> targets) {
        if (seq.isEmpty()) return new Match(false, null);
        int i = seq.indexOf(from);
        if (i < 0) return new Match(true, null);
        List<String> after = seq.subList(i + 1, seq.size());
        for (String t : targets) {
            if (after.contains(t)) return new Match(true, t);
        }
        return new Match(true, null);
    }

    // Package-private (not private) so the single-flight regression test can override fetch()
    // to throw, exercising the "future completed on any Throwable" path in stopSequence().
    record FetchResult(List<Call> calls, boolean ok) {}

    private static final Pattern HHMM = Pattern.compile("(\\d{1,2}):(\\d{2})");

    /** "23:52 +1" → 1432: the timetable time; the "+1" (live delay) is left off. */
    static int minuteOfDay(Element span) {
        if (span == null) return -1;
        Matcher m = HHMM.matcher(span.text());
        return m.find() ? Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2)) : -1;
    }

    /** The stops on a drgl journey page, in order, each with its timetable times. */
    static List<Call> parseCalls(Document doc) {
        List<Call> calls = new ArrayList<>();
        for (Element a : doc.select("a[href*='/stop/']")) {
            Matcher m = STOP_HREF.matcher(a.attr("href"));
            if (m.find()) calls.add(new Call(m.group(1),
                    minuteOfDay(a.selectFirst(".ott-call-arrivaltime")),
                    minuteOfDay(a.selectFirst(".ott-call-departuretime"))));
        }
        return calls;
    }

    protected FetchResult fetch(String journeyId, String journeyDate) {
        String url = props.getDrgl().getBaseUrl() + "/journey/" + journeyId + "/" + journeyDate;
        try {
            Document doc = Jsoup.connect(url)
                    .userAgent("transport.example.test/1.0")
                    .timeout(FETCH_TIMEOUT_MS)
                    .get();

            List<Call> calls = parseCalls(doc);
            // ok=true even when empty: the page loaded, so this is a genuine empty (markup
            // change or a blank page), safe to negative-cache — not a fetch error.
            return new FetchResult(calls, true);
        } catch (Exception e) {
            log.warn("Could not fetch route for journey {}: {}", journeyId, e.getMessage());
            return new FetchResult(List.of(), false);
        }
    }
}
