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

import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The departure board for a set of stops, in one direction along the line.
 *
 * "Towards Heuvelstad Station" means exactly what it says: the journey calls at Heuvelstad
 * Station somewhere after the stop you are standing at. Everything else is heading
 * away from it. Nothing here is derived from the destination label, which cannot
 * answer the question — a line 21 signed "Heuvelstad" runs past Heuvelstad Station and on
 * to Bergveld, so the sign on the front points the opposite way to the travel
 * direction. The journey's own stop sequence is the only honest source.
 */
@Service
public class OvapiService {

    private static final Logger log = LoggerFactory.getLogger(OvapiService.class);
    private static final ZoneId AMSTERDAM = ZoneId.of("Europe/Amsterdam");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static final Pattern JOURNEY_PATTERN = Pattern.compile("/journey/([^/]+)/([0-9]{8})/");
    private static final int FETCH_TIMEOUT_MS = 10_000;

    /** How long a bus stays on the board after the time it was expected to leave. */
    private static final int GRACE_MINUTES = 1;

    public static final String TO_STATION = "TO_STATION";
    public static final String AWAY = "AWAY";

    private final TransportProperties props;
    private final JourneyRouteService routes;
    private final Map<String, CachedPanel> panelCache = new ConcurrentHashMap<>();

    public OvapiService(TransportProperties props, JourneyRouteService routes) {
        this.props = props;
        this.routes = routes;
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
        ZonedDateTime now = ZonedDateTime.now(AMSTERDAM);
        try {
            List<JourneyAtStop> journeys = props.getStops().parallelStream()
                    .flatMap(s -> panel(s.code(), now).values().stream())
                    .toList();
            journeys.parallelStream()
                    .forEach(j -> routes.stopSequence(j.journeyId(), j.journeyDate()));
            log.debug("Warmed {} journeys across {} stops", journeys.size(), props.getStops().size());
        } catch (Exception e) {
            log.warn("Cache warm-up failed: {}", e.getMessage());
        }
    }

    public BoardResponse getBoard(List<String> stopCodes, String direction) {
        String dir = AWAY.equals(direction) ? AWAY : TO_STATION;

        List<Stop> stops = stopCodes.stream()
                .map(props::stopByCode)
                .filter(java.util.Objects::nonNull)
                .toList();
        if (stops.isEmpty()) return new BoardResponse(List.of(), dir, List.of());

        ZonedDateTime now = ZonedDateTime.now(AMSTERDAM);

        // Everything still due at each of the chosen stops.
        List<Pending> pending = new ArrayList<>();
        for (Stop stop : stops) {
            for (JourneyAtStop j : panel(stop.code(), now).values()) {
                // Keep a bus on the board for a minute after it was due: it may still be
                // at the stop, and dropping it the instant its time ticks over is how you
                // end up running for a bus the app has already forgotten.
                if (!now.isBefore(j.expectedTime().plusMinutes(GRACE_MINUTES))) continue;
                pending.add(new Pending(stop, j));
            }
        }

        // Deciding the direction needs each journey's stop sequence. They are cached for
        // the day, but a cold cache would otherwise fetch them one at a time.
        pending.parallelStream()
                .forEach(p -> routes.stopSequence(p.journey().journeyId(), p.journey().journeyDate()));

        List<Departure> out = new ArrayList<>();
        for (Pending p : pending) {
            JourneyAtStop j = p.journey();
            boolean toStation = routes.travelsBetween(
                    j.journeyId(), j.journeyDate(), p.stop().code(), props.getStationCode());
            if (!dir.equals(toStation ? TO_STATION : AWAY)) continue;
            out.add(toDeparture(p.stop(), j, now));
        }

        out.sort(Comparator.comparingInt(Departure::minutesUntil));
        return new BoardResponse(stops, dir, out.stream().limit(props.getMaxResults()).toList());
    }

    private record Pending(Stop stop, JourneyAtStop journey) {}

    private record CachedPanel(Map<String, JourneyAtStop> journeys, long expiresAt) {}

    private Map<String, JourneyAtStop> panel(String stopCode, ZonedDateTime now) {
        CachedPanel cached = panelCache.get(stopCode);
        if (cached != null && System.currentTimeMillis() < cached.expiresAt()) {
            return cached.journeys();
        }

        Map<String, JourneyAtStop> fresh = fetchPanel(stopCode, now);
        // Keep serving the previous snapshot if drgl is briefly unreachable.
        if (fresh.isEmpty() && cached != null) return cached.journeys();

        panelCache.put(stopCode,
                new CachedPanel(fresh, System.currentTimeMillis() + props.getPanelCacheMs()));
        return fresh;
    }

    private Map<String, JourneyAtStop> fetchPanel(String stopCode, ZonedDateTime now) {
        String url = props.getDrgl().getBaseUrl() + "/stop/" + stopCode + "/departurespanel";
        Map<String, JourneyAtStop> result = new LinkedHashMap<>();

        try {
            Document doc = Jsoup.connect(url)
                    .userAgent("transport.example.test/1.0")
                    .timeout(FETCH_TIMEOUT_MS)
                    .get();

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
                        item.select(".ott-platform").text().trim()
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
            ZonedDateTime dt = ZonedDateTime.of(now.toLocalDate(), time, AMSTERDAM);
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

    private Departure toDeparture(Stop stop, JourneyAtStop j, ZonedDateTime now) {
        return new Departure(
                stop.code(),
                stop.name(),
                j.scheduledTime().format(TIME_FMT),
                j.expectedTime().format(TIME_FMT),
                j.delayMinutes(),
                j.lineNumber(),
                j.destination(),
                j.platform(),
                props.liveryOf(j.lineNumber()),
                (int) Duration.between(now, j.expectedTime()).toMinutes(),
                j.expectedTime().toInstant().toEpochMilli(),
                j.journeyId(),
                j.journeyDate()
        );
    }

    private record JourneyAtStop(
            String journeyId,
            String journeyDate,
            ZonedDateTime scheduledTime,
            ZonedDateTime expectedTime,
            String lineNumber,
            String destination,
            String platform
    ) {
        int delayMinutes() {
            return (int) Duration.between(scheduledTime, expectedTime).toMinutes();
        }
    }
}
