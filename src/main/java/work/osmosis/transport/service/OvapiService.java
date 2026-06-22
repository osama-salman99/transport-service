package work.osmosis.transport.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import work.osmosis.transport.model.Departure;
import work.osmosis.transport.model.DeparturesResponse;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class OvapiService {

    private static final Logger log = LoggerFactory.getLogger(OvapiService.class);
    private static final ZoneId AMSTERDAM = ZoneId.of("Europe/Amsterdam");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static final Pattern JOURNEY_PATTERN = Pattern.compile("/journey/([^/]+)/([0-9]{8})/");
    private static final int FETCH_TIMEOUT_MS = 10_000;

    private final String baseUrl;
    private final String stopLangeGracht;
    private final String stopHofVanHeuvel;
    private final int maxResults;

    public OvapiService(
            @Value("${transport.drgl.base-url}") String baseUrl,
            @Value("${transport.drgl.stop-lange-gracht}") String stopLangeGracht,
            @Value("${transport.drgl.stop-hof-van-heuvel}") String stopHofVanHeuvel,
            @Value("${transport.drgl.max-results}") int maxResults) {
        this.baseUrl = baseUrl;
        this.stopLangeGracht = stopLangeGracht;
        this.stopHofVanHeuvel = stopHofVanHeuvel;
        this.maxResults = maxResults;
    }

    public DeparturesResponse getDepartures() {
        ZonedDateTime now = ZonedDateTime.now(AMSTERDAM);

        Map<String, JourneyAtStop> atLG = fetchDepartures(stopLangeGracht, now);
        Map<String, JourneyAtStop> atHvH = fetchDepartures(stopHofVanHeuvel, now);

        List<Departure> fromLG = new ArrayList<>();
        List<Departure> fromHvH = new ArrayList<>();

        for (String journeyId : atLG.keySet()) {
            if (!atHvH.containsKey(journeyId)) continue;

            JourneyAtStop atLGDep = atLG.get(journeyId);
            JourneyAtStop atHvHDep = atHvH.get(journeyId);

            if (atLGDep.expectedTime().isBefore(atHvHDep.expectedTime())) {
                fromLG.add(toDeparture(atLGDep, now));
            } else {
                fromHvH.add(toDeparture(atHvHDep, now));
            }
        }

        fromLG.sort(Comparator.comparing(Departure::minutesUntil));
        fromHvH.sort(Comparator.comparing(Departure::minutesUntil));

        return new DeparturesResponse(
                fromLG.stream().limit(maxResults).collect(Collectors.toList()),
                fromHvH.stream().limit(maxResults).collect(Collectors.toList())
        );
    }

    private Map<String, JourneyAtStop> fetchDepartures(String stopCode, ZonedDateTime now) {
        String url = baseUrl + "/stop/" + stopCode + "/departurespanel";
        Map<String, JourneyAtStop> result = new LinkedHashMap<>();

        try {
            Document doc = Jsoup.connect(url)
                    .userAgent("transport.example.test/1.0")
                    .timeout(FETCH_TIMEOUT_MS)
                    .get();

            for (Element item : doc.select("a.list-group-item[href*='/journey/']")) {
                JourneyRef ref = extractJourneyRef(item.attr("href"));
                if (ref == null) continue;

                String timeText = item.select(".ott-departure-time").text().trim();
                String line = item.select(".ott-linecode").text().trim();
                String dest = item.select(".ott-destination").text().trim();

                if (timeText.isEmpty()) continue;

                int delayMinutes = parseDelay(timeText);
                ZonedDateTime expectedTime = parseTime(timeText, now);
                if (expectedTime == null || expectedTime.isBefore(now)) continue;

                ZonedDateTime scheduledTime = expectedTime.minusMinutes(delayMinutes);

                result.putIfAbsent(ref.id(),
                        new JourneyAtStop(ref.id(), ref.date(), scheduledTime, expectedTime, line, dest));
            }
        } catch (Exception e) {
            log.error("Failed to fetch departures for stop {}: {}", stopCode, e.getMessage());
        }

        return result;
    }

    private record JourneyRef(String id, String date) {}

    private JourneyRef extractJourneyRef(String href) {
        Matcher m = JOURNEY_PATTERN.matcher(href);
        return m.find() ? new JourneyRef(m.group(1), m.group(2)) : null;
    }

    private ZonedDateTime parseTime(String text, ZonedDateTime now) {
        // text: "10:56 +27"  or  "11:25"  or  "11:25 "
        String timePart = text.split("\\s+")[0];
        try {
            LocalTime localTime = LocalTime.parse(timePart, TIME_FMT);
            LocalDate today = now.toLocalDate();
            ZonedDateTime dt = ZonedDateTime.of(today, localTime, AMSTERDAM);
            // Roll over to next day if the time appears to be past by more than 12h
            if (dt.plusHours(12).isBefore(now)) {
                dt = dt.plusDays(1);
            }
            return dt;
        } catch (DateTimeParseException e) {
            log.warn("Could not parse departure time: {}", text);
            return null;
        }
    }

    private int parseDelay(String text) {
        // "+27" after the time means 27 minutes late
        String[] parts = text.trim().split("\\s+");
        if (parts.length >= 2 && parts[1].startsWith("+")) {
            try {
                return Integer.parseInt(parts[1].substring(1));
            } catch (NumberFormatException ignored) {}
        }
        return 0;
    }

    private Departure toDeparture(JourneyAtStop j, ZonedDateTime now) {
        int minutesUntil = (int) java.time.Duration.between(now, j.expectedTime()).toMinutes();
        return new Departure(
                j.scheduledTime().format(TIME_FMT),
                j.expectedTime().format(TIME_FMT),
                j.delayMinutes(),
                j.lineNumber(),
                j.destination(),
                minutesUntil,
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
            String destination
    ) {
        int delayMinutes() {
            return (int) java.time.Duration.between(scheduledTime, expectedTime).toMinutes();
        }
    }
}
