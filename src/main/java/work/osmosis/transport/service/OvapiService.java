package work.osmosis.transport.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import work.osmosis.transport.config.TransportProperties;
import work.osmosis.transport.model.BoardResponse;
import work.osmosis.transport.model.Departure;
import work.osmosis.transport.model.Stop;
import work.osmosis.transport.model.Trip;

import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The departure board for one trip: everything leaving any of the trip's boarding stops
 * that will, later on its own journey, call at one of the trip's target stops.
 *
 * Nothing here is derived from the destination label, which cannot answer the question —
 * a headsign names the end of the line, not every stop on the way. The journey's own stop
 * sequence is the only honest source.
 */
@Service
public class OvapiService {

    private static final Logger log = LoggerFactory.getLogger(OvapiService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static final Pattern JOURNEY_PATTERN = Pattern.compile("/journey/([^/]+)/([0-9]{8})/");
    private static final int FETCH_TIMEOUT_MS = 10_000;

    /** How long a bus stays on the board after the time it was expected to leave. */
    private static final int GRACE_MINUTES = 1;

    /**
     * A panel scrape counts as "stale" once no stop has yielded any departures for this long.
     * Buses run all day, so a gap this large means the drgl markup drifted or drgl is down —
     * either way the board silently empties and looks like a quiet evening. Generous on purpose:
     * a genuinely dead-quiet late night can trip it, and a single blip must never flap it.
     */
    private static final long SCRAPE_STALE_MS = Duration.ofMinutes(20).toMillis();

    /**
     * The drgl feed counts as "down" once no panel fetch has reached drgl (HTTP 200, whatever the
     * row count) for this long. This is the signal to tell the <em>user</em> "outage" — unlike
     * {@link #SCRAPE_STALE_MS}, which trips on any quiet stretch (a genuinely dead-quiet night has
     * zero departures too, so surfacing that as an outage would cry wolf every night). warmCaches
     * re-fetches every 90s, so this is several missed cycles: a real unreachable-drgl, not a blip.
     */
    private static final long FEED_DOWN_MS = Duration.ofMinutes(5).toMillis();

    private final TransportProperties props;
    private final TripStore store;
    private final ZoneId zone;
    private final JourneyRouteService routes;
    private final EtaService eta;
    private final Map<String, CachedPanel> panelCache = new ConcurrentHashMap<>();
    // In-flight panel fetches so concurrent board loads / warmCaches share one drgl request.
    private final Map<String, CompletableFuture<Map<String, JourneyAtStop>>> panelInflight =
            new ConcurrentHashMap<>();

    // Freshness signal: when a real (non-empty) scrape last succeeded. Seeded at startup so we
    // don't warn before the first warm-up runs. Read by DrglHealthIndicator and the monitor.
    private volatile long lastGoodScrapeAt = System.currentTimeMillis();
    private volatile boolean staleWarned = false;

    // When a panel fetch last actually reached drgl (HTTP 200), regardless of how many departures
    // it carried. Distinct from lastGoodScrapeAt: this stays fresh through a quiet night (drgl still
    // answers with an empty panel) and only goes stale when drgl is genuinely unreachable/erroring —
    // the honest "outage" signal to show a user. Seeded at startup.
    private volatile long lastSuccessfulFetchAt = System.currentTimeMillis();

    public OvapiService(TransportProperties props, TripStore store, JourneyRouteService routes, EtaService eta) {
        this.props = props;
        this.store = store;
        this.zone = props == null ? ZoneId.systemDefault() : props.zone();
        this.routes = routes;
        this.eta = eta;
    }

    /** Milliseconds since a stop panel last returned real departures. */
    public long msSinceLastGoodScrape() {
        return System.currentTimeMillis() - lastGoodScrapeAt;
    }

    public boolean isScrapeStale() {
        return msSinceLastGoodScrape() > SCRAPE_STALE_MS;
    }

    /**
     * True when drgl itself looks unreachable — no panel fetch has succeeded (HTTP 200) for
     * {@link #FEED_DOWN_MS}. Unlike {@link #isScrapeStale()} this does <em>not</em> trip on a quiet
     * night (drgl still answers, just with no departures), so it is the signal the board uses to
     * tell the user "outage" rather than "no buses".
     */
    public boolean isFeedDown() {
        return System.currentTimeMillis() - lastSuccessfulFetchAt > FEED_DOWN_MS;
    }

    /**
     * Log once when the drgl scrape goes stale and once when it recovers — edge-triggered so a
     * sustained outage (or the health poll) never floods the log. A warning here is the signal
     * that a scrape break is not just "a quiet evening".
     */
    @Scheduled(initialDelay = 60_000, fixedDelay = 300_000)
    public void monitorScrapeFreshness() {
        boolean stale = isScrapeStale();
        if (stale && !staleWarned) {
            log.warn("drgl scrape STALE: no real departures for {}s (markup change or drgl down?)",
                    msSinceLastGoodScrape() / 1000);
            staleWarned = true;
        } else if (!stale && staleWarned) {
            log.info("drgl scrape recovered");
            staleWarned = false;
        }
    }

    /**
     * Keeps the panel and journey-route caches hot in the background.
     *
     * Working out a direction needs the journey's stop sequence, and on a cold cache
     * that is a page fetch per journey — several seconds for the first request, which
     * the user would spend staring at "Laden…". The journey cache is also cleared when
     * the date rolls over, so without this the first load of every day would be slow.
     * Steady-state cost is just the stop panels: journey routes never change, so each
     * one is fetched at most once a day.
     */
    @Scheduled(initialDelay = 2_000, fixedDelay = 90_000)
    public void warmCaches() {
        ZonedDateTime now = ZonedDateTime.now(zone);
        try {
            List<JourneyAtStop> journeys = store.stops().parallelStream()
                    .flatMap(s -> panel(s.code(), now).values().stream())
                    .toList();
            journeys.parallelStream()
                    .forEach(j -> routes.stopSequence(j.journeyId(), j.journeyDate()));
            log.debug("Warmed {} journeys across {} stops", journeys.size(), store.stops().size());
        } catch (Exception e) {
            log.warn("Cache warm-up failed: {}", e.getMessage());
        }
    }

    /**
     * {@code from}, when it is one of the trip's boarding stops, keeps the board to that stop
     * alone. Without it a tram is listed only at the most preferred stop it calls at, so a stop
     * further down the list would never show a departure of its own.
     */
    public BoardResponse getBoard(String tripId, String from) {
        Trip trip = store.tripById(tripId);
        if (trip == null) return new BoardResponse(null, List.of(), List.of(), false);

        List<String> boarding = from != null && trip.from().contains(from) ? List.of(from) : trip.from();
        List<Stop> stops = boarding.stream()
                .map(store::stopByCode)
                .filter(java.util.Objects::nonNull)
                .toList();

        ZonedDateTime now = ZonedDateTime.now(zone);

        // Everything still due at each boarding stop, most preferred stop first.
        List<Pending> pending = new ArrayList<>();
        for (Stop stop : stops) {
            for (JourneyAtStop j : panel(stop.code(), now).values()) {
                // Keep a vehicle on the board for a minute after it was due: it may still be
                // at the stop, and dropping it the instant its time ticks over is how you
                // end up running for a tram the app has already forgotten.
                if (!now.isBefore(j.expectedTime().plusMinutes(GRACE_MINUTES))) continue;
                pending.add(new Pending(stop, j));
            }
        }

        // Matching needs each journey's stop sequence. They are cached for the day, but a
        // cold cache would otherwise fetch them one at a time.
        pending.parallelStream()
                .forEach(p -> routes.stopSequence(p.journey().journeyId(), p.journey().journeyDate()));

        List<Departure> out = new ArrayList<>();
        Set<String> listed = new HashSet<>();
        for (Pending p : pending) {
            JourneyAtStop j = p.journey();
            // A tram that calls at stops A, B and C in turn is listed once, at the most preferred
            // stop it has yet to leave. `pending` is in preference order,
            // and a stop it has already left was dropped above, so the first hit is the one.
            if (listed.contains(j.journeyId())) continue;
            // An unknown route (fetch failed) is dropped rather than guessed at.
            JourneyRouteService.Match m = routes.match(
                    j.journeyId(), j.journeyDate(), p.stop().code(), trip.to());
            if (!m.takesYouThere()) continue;
            listed.add(j.journeyId());
            Stop alight = store.stopByCode(m.alight());
            out.add(toDeparture(p.stop(), j, alight != null ? alight.name() : "",
                    routes.rideMinutes(j.journeyId(), j.journeyDate(), p.stop().code(), m.alight())));
        }

        out.sort(BY_DEPARTURE_TIME);
        // stale = drgl unreachable (isFeedDown), NOT merely "no departures": an empty board on a
        // quiet night must read as "nothing running", only a real feed outage as "Storing".
        return new BoardResponse(
                trip, stops, out.stream().limit(props.getMaxResults()).toList(), isFeedDown());
    }

    /**
     * Order the board by the exact expected-departure instant, not by a whole-minute count.
     * Each row DISPLAYS a floored-to-wall-minute countdown derived from {@code expectedEpochMs},
     * so two buses whose remaining time truncates to the same minute could otherwise be shown out
     * of order — a "2 min" row above a "1 min" one. Sorting by the instant is strictly
     * chronological and matches what the user reads.
     */
    static final Comparator<Departure> BY_DEPARTURE_TIME =
            Comparator.comparingLong(Departure::expectedEpochMs);

    /** One journey as it currently appears on a stop's panel — for the ETA training recorder. */
    public record PanelSnapshot(String stopCode, String journeyId, String journeyDate,
                                String lineNumber, String destination,
                                String scheduledTime, String expectedTime, int delayMinutes) {}

    /**
     * A flat snapshot of every journey currently on every tracked stop's panel (both directions),
     * read from the warm cache. Feeds the recorder that logs schedule + live delay over time so an
     * ETA model can later be trained against actual arrivals.
     */
    public List<PanelSnapshot> snapshotPanels() {
        ZonedDateTime now = ZonedDateTime.now(zone);
        List<PanelSnapshot> out = new ArrayList<>();
        for (Stop stop : store.stops()) {
            for (JourneyAtStop j : panel(stop.code(), now).values()) {
                out.add(new PanelSnapshot(stop.code(), j.journeyId(), j.journeyDate(),
                        j.lineNumber(), j.destination(),
                        j.scheduledTime().format(TIME_FMT), j.expectedTime().format(TIME_FMT),
                        j.delayMinutes()));
            }
        }
        return out;
    }

    /** One journey due at a stop: which line, which kind of vehicle. For working out the map's lines. */
    public record JourneyAt(String journeyId, String journeyDate, String lineNumber, String mode) {}

    /** The journeys on one stop's panel, from the warm cache when it has them. */
    public List<JourneyAt> journeysAt(String stopCode) {
        return panel(stopCode, ZonedDateTime.now(zone)).values().stream()
                .map(j -> new JourneyAt(j.journeyId(), j.journeyDate(), j.lineNumber(), j.mode()))
                .toList();
    }

    private record Pending(Stop stop, JourneyAtStop journey) {}

    private record CachedPanel(Map<String, JourneyAtStop> journeys, long expiresAt) {}

    private Map<String, JourneyAtStop> panel(String stopCode, ZonedDateTime now) {
        CachedPanel cached = panelCache.get(stopCode);
        if (cached != null && System.currentTimeMillis() < cached.expiresAt()) {
            return cached.journeys();
        }

        // Single-flight: one drgl request per stop even when several board loads (and the
        // background warm-up) miss the cache at once. Concurrent callers await the same fetch.
        CompletableFuture<Map<String, JourneyAtStop>> future = new CompletableFuture<>();
        CompletableFuture<Map<String, JourneyAtStop>> existing =
                panelInflight.putIfAbsent(stopCode, future);
        if (existing != null) return existing.join();

        try {
            CachedPanel recheck = panelCache.get(stopCode);
            if (recheck != null && System.currentTimeMillis() < recheck.expiresAt()) {
                future.complete(recheck.journeys());
                return recheck.journeys();
            }

            Map<String, JourneyAtStop> fresh = fetchPanel(stopCode, now);
            Map<String, JourneyAtStop> result;
            if (fresh.isEmpty() && recheck != null) {
                // Keep serving the previous snapshot if drgl is briefly unreachable. Not
                // re-cached, so the next call retries immediately.
                result = recheck.journeys();
            } else {
                if (!fresh.isEmpty()) lastGoodScrapeAt = System.currentTimeMillis();
                panelCache.put(stopCode,
                        new CachedPanel(fresh, System.currentTimeMillis() + props.getPanelCacheMs()));
                result = fresh;
            }
            future.complete(result);
            return result;
        } finally {
            // Guarantee the future is completed no matter how we leave. A normal return
            // already completed it; a RuntimeException *or* an Error (e.g. an OOM mid-fetch
            // on a memory-tight server -- fetchPanel only swallows Exception, so an Error
            // propagates) would otherwise leave it forever unresolved, hanging every
            // concurrent caller parked in existing.join() above. Complete it empty (matching
            // the graceful-degradation elsewhere) before dropping the inflight entry; the
            // original throwable still propagates to *this* caller out of the finally.
            if (!future.isDone()) future.complete(Map.of());
            panelInflight.remove(stopCode, future);
        }
    }

    private Map<String, JourneyAtStop> fetchPanel(String stopCode, ZonedDateTime now) {
        String url = props.getDrgl().getBaseUrl() + "/stop/" + stopCode + "/departurespanel";
        Map<String, JourneyAtStop> result = new LinkedHashMap<>();

        try {
            Document doc = Jsoup.connect(url)
                    .userAgent(props.getUserAgent())
                    .timeout(FETCH_TIMEOUT_MS)
                    .get();
            // We reached drgl (HTTP 200) — the feed is up even if this panel is empty (quiet hour).
            lastSuccessfulFetchAt = System.currentTimeMillis();

            for (Element item : doc.select("a.list-group-item[href*='/journey/']")) {
                Matcher m = JOURNEY_PATTERN.matcher(item.attr("href"));
                if (!m.find()) continue;

                String timeText = item.select(".ott-departure-time").text().trim();
                if (timeText.isEmpty()) continue;

                ZonedDateTime scheduled = parseTime(timeText, now);
                if (scheduled == null) continue;

                result.putIfAbsent(m.group(1), new JourneyAtStop(
                        m.group(1),
                        m.group(2),
                        scheduled,
                        scheduled.plusMinutes(parseDelay(timeText)),
                        item.select(".ott-linecode").text().trim(),
                        item.select(".ott-destination").text().trim(),
                        item.select(".ott-platform").text().trim(),
                        modeOf(item.select(".ott-productcategory").text())
                ));
            }
        } catch (Exception e) {
            log.error("Failed to fetch departures for stop {}: {}", stopCode, e.getMessage());
        }

        return result;
    }

    /**
     * The clock time drgl prints is the <b>scheduled</b> departure and the trailing signed
     * number is how late the bus is running, so "12:47 +3" is a bus timetabled for 12:47
     * that will actually leave at 12:50 — not a bus leaving at 12:47 that was due at 12:44.
     *
     * <p>Reading it the other way round makes a late bus disappear from the board {@code delay}
     * minutes before it turns up, because anything whose expected time has passed gets dropped:
     * a bus running late vanished while it was still a minute from the stop.
     */
    private ZonedDateTime parseTime(String text, ZonedDateTime now) {
        // "10:56 +27" | "11:25"
        try {
            LocalTime time = LocalTime.parse(text.split("\\s+")[0], TIME_FMT);
            ZonedDateTime dt = ZonedDateTime.of(now.toLocalDate(), time, zone);
            // Just after midnight a 23:5x departure belongs to yesterday, not tomorrow.
            if (dt.minusHours(12).isAfter(now)) dt = dt.minusDays(1);
            else if (dt.plusHours(12).isBefore(now)) dt = dt.plusDays(1);
            return dt;
        } catch (DateTimeParseException e) {
            log.warn("Could not parse departure time: {}", text);
            return null;
        }
    }

    /** "+3" after the time means three minutes late; "-2" means running early. */
    private int parseDelay(String text) {
        String[] parts = text.trim().split("\\s+");
        if (parts.length >= 2) {
            try {
                return Integer.parseInt(parts[1].replace("+", ""));
            } catch (NumberFormatException ignored) { /* treat as on time */ }
        }
        return 0;
    }

    /** drgl labels each departure "Tram • <operator>" or "Bus • <operator>"; trams and buses get their own colour. */
    static String modeOf(String productCategory) {
        String c = productCategory.trim().toLowerCase(java.util.Locale.ROOT);
        if (c.startsWith("tram")) return "TRAM";
        if (c.startsWith("metro")) return "METRO";
        return "BUS";
    }

    private Departure toDeparture(Stop stop, JourneyAtStop j, String alightName, Integer rideMinutes) {
        return new Departure(
                stop.code(),
                stop.name(),
                j.scheduledTime().format(TIME_FMT),
                j.expectedTime().format(TIME_FMT),
                j.delayMinutes(),
                j.lineNumber(),
                j.destination(),
                j.platform(),
                j.mode(),
                alightName,
                j.expectedTime().toInstant().toEpochMilli(),
                j.journeyId(),
                j.journeyDate(),
                // Feed the ETA model the TRUE scheduled instant -- the param it lands in is named
                // scheduledEpochMs, and delay is already a separate feature. Passing expectedTime
                // (scheduled+delay) here silently double-counted the delay and skewed the live
                // feature away from the timetable time the offline trainer records as "sched".
                eta.etaMinutes(j.journeyId(), stop.code(), j.lineNumber(),
                        j.delayMinutes(), j.scheduledTime().toInstant().toEpochMilli()),
                rideMinutes
        );
    }

    private record JourneyAtStop(
            String journeyId,
            String journeyDate,
            ZonedDateTime scheduledTime,
            ZonedDateTime expectedTime,
            String lineNumber,
            String destination,
            String platform,
            String mode
    ) {
        int delayMinutes() {
            return (int) Duration.between(scheduledTime, expectedTime).toMinutes();
        }
    }
}
