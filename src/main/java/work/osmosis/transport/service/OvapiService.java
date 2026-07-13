package work.osmosis.transport.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import work.osmosis.transport.config.TransportProperties;
import work.osmosis.transport.model.Departure;
import work.osmosis.transport.model.DeparturesResponse;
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
 * Departures for a chosen origin -> destination pair.
 *
 * A bus is only listed if its journey calls at the origin and then, later, at the
 * destination. That single rule replaces any per-line allow-list: line 31 shares the
 * corridor from Bergveld down to Weideweg but then branches off to Voorbeeldstad,
 * so it never matches a trip to Hof van Heuvel, while still showing up for the stop
 * pairs it genuinely serves.
 *
 * Destination labels cannot answer this: a line 21 signed "Heuvelstad" passes Heuvelstad
 * Station and carries on to Bergveld, so the label points opposite to the direction
 * of travel.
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

    private final TransportProperties props;
    private final JourneyRouteService routes;
    private final Map<String, CachedPanel> panelCache = new ConcurrentHashMap<>();

    public OvapiService(TransportProperties props, JourneyRouteService routes) {
        this.props = props;
        this.routes = routes;
    }

    public DeparturesResponse getDepartures(String fromCode, String toCode) {
        Stop from = props.stopByCode(fromCode);
        Stop to = props.stopByCode(toCode);
        if (from == null || to == null || from.equals(to)) {
            return new DeparturesResponse(from, to, List.of());
        }

        ZonedDateTime now = ZonedDateTime.now(AMSTERDAM);
        Map<String, JourneyAtStop> atFrom = panel(fromCode, now);
        Map<String, JourneyAtStop> atTo = panel(toCode, now);

        List<Departure> out = new ArrayList<>();
        for (JourneyAtStop dep : atFrom.values()) {
            // Keep a bus listed for a minute after it was due — it may well still be at
            // the stop, and dropping it the moment its time ticks over is how you end up
            // running for a bus the app has already forgotten.
            if (!now.isBefore(dep.expectedTime().plusMinutes(GRACE_MINUTES))) continue;

            JourneyAtStop arr = atTo.get(dep.journeyId());

            // Fast path: the journey is listed at both stops, so the order of its two
            // times settles the direction with no extra request. Otherwise fall back to
            // the journey's stop sequence, which also covers a bus that terminates at the
            // destination (drgl lists no departure there, so it is absent from that panel).
            boolean goesThere = arr != null
                    ? arr.expectedTime().isAfter(dep.expectedTime())
                    : routes.travelsBetween(dep.journeyId(), dep.journeyDate(), fromCode, toCode);
            if (!goesThere) continue;

            String arrivalTime = arr != null ? arr.expectedTime().format(TIME_FMT) : null;
            Integer rideMinutes = arr != null
                    ? (int) Duration.between(dep.expectedTime(), arr.expectedTime()).toMinutes()
                    : null;

            out.add(toDeparture(dep, now, arrivalTime, rideMinutes));
        }

        out.sort(Comparator.comparingInt(Departure::minutesUntil));
        return new DeparturesResponse(from, to, out.stream().limit(props.getMaxResults()).toList());
    }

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
                ZonedDateTime expected = scheduled.plusMinutes(parseDelay(timeText));

                result.putIfAbsent(m.group(1), new JourneyAtStop(
                        m.group(1),
                        m.group(2),
                        scheduled,
                        expected,
                        item.select(".ott-linecode").text().trim(),
                        item.select(".ott-destination").text().trim()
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
     * <p>Reading it the other way round made a late bus disappear from the board {@code delay}
     * minutes before it turned up, because {@link #getDepartures} drops anything whose expected
     * time has passed: a 22 running 3 minutes late vanished while it was still a minute away.
     */
    private ZonedDateTime parseTime(String text, ZonedDateTime now) {
        // "10:56 +27" | "11:25"
        try {
            LocalTime time = LocalTime.parse(text.split("\\s+")[0], TIME_FMT);
            ZonedDateTime dt = ZonedDateTime.of(now.toLocalDate(), time, AMSTERDAM);
            // Just after midnight, a 23:5x departure belongs to yesterday, not tomorrow.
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

    private Departure toDeparture(JourneyAtStop j, ZonedDateTime now, String arrivalTime, Integer rideMinutes) {
        return new Departure(
                j.scheduledTime().format(TIME_FMT),
                j.expectedTime().format(TIME_FMT),
                j.delayMinutes(),
                j.lineNumber(),
                j.destination(),
                (int) Duration.between(now, j.expectedTime()).toMinutes(),
                j.journeyId(),
                j.journeyDate(),
                arrivalTime,
                rideMinutes
        );
    }

    private record JourneyAtStop(
            String journeyId,
            String journeyDate,
            ZonedDateTime scheduledTime,
            ZonedDateTime expectedTime,
            String lineNumber,
            String destination
    ) {
        int delayMinutes() {
            return (int) Duration.between(scheduledTime, expectedTime).toMinutes();
        }
    }
}
