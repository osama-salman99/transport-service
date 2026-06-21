package work.osmosis.transport.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import work.osmosis.transport.model.Departure;
import work.osmosis.transport.model.DeparturesResponse;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class OvapiService {

    private static final Logger log = LoggerFactory.getLogger(OvapiService.class);
    private static final ZoneId AMSTERDAM = ZoneId.of("Europe/Amsterdam");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private final RestTemplate restTemplate;
    private final String baseUrl;
    private final String stopLangeGracht;
    private final String stopHofVanHeuvel;
    private final int maxResults;

    public OvapiService(
            RestTemplate restTemplate,
            @Value("${transport.ovapi.base-url}") String baseUrl,
            @Value("${transport.ovapi.stop-lange-gracht}") String stopLangeGracht,
            @Value("${transport.ovapi.stop-hof-van-heuvel}") String stopHofVanHeuvel,
            @Value("${transport.ovapi.max-results}") int maxResults) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
        this.stopLangeGracht = stopLangeGracht;
        this.stopHofVanHeuvel = stopHofVanHeuvel;
        this.maxResults = maxResults;
    }

    public DeparturesResponse getDepartures() {
        ZonedDateTime now = ZonedDateTime.now(AMSTERDAM);

        Map<String, JourneyPass> passesAtLG = fetchPasses(stopLangeGracht, now);
        Map<String, JourneyPass> passesAtHvH = fetchPasses(stopHofVanHeuvel, now);

        List<Departure> fromLG = new ArrayList<>();
        List<Departure> fromHvH = new ArrayList<>();

        for (String journeyId : passesAtLG.keySet()) {
            if (!passesAtHvH.containsKey(journeyId)) continue;

            JourneyPass atLG = passesAtLG.get(journeyId);
            JourneyPass atHvH = passesAtHvH.get(journeyId);

            if (atLG.expectedTime().isBefore(atHvH.expectedTime())) {
                // Bus reaches Lange Gracht first → direction LG → HvH
                fromLG.add(toDeparture(atLG, now));
            } else {
                // Bus reaches Hof van Heuvel first → direction HvH → LG
                fromHvH.add(toDeparture(atHvH, now));
            }
        }

        fromLG.sort(Comparator.comparing(Departure::minutesUntil));
        fromHvH.sort(Comparator.comparing(Departure::minutesUntil));

        return new DeparturesResponse(
                fromLG.stream().limit(maxResults).collect(Collectors.toList()),
                fromHvH.stream().limit(maxResults).collect(Collectors.toList())
        );
    }

    private Map<String, JourneyPass> fetchPasses(String stopCode, ZonedDateTime now) {
        String url = baseUrl + "/stopareacode/" + stopCode + "/departures";
        Map<String, JourneyPass> result = new HashMap<>();

        try {
            JsonNode root = restTemplate.getForObject(url, JsonNode.class);
            if (root == null) return result;

            JsonNode stopAreaNode = root.get(stopCode);
            if (stopAreaNode == null || !stopAreaNode.isObject()) return result;

            stopAreaNode.fields().forEachRemaining(tpcEntry -> {
                JsonNode tpcNode = tpcEntry.getValue();
                JsonNode passes = tpcNode.get("Passes");
                if (passes == null || !passes.isObject()) return;

                passes.fields().forEachRemaining(passEntry -> {
                    String journeyId = passEntry.getKey();
                    JsonNode pass = passEntry.getValue();

                    LocalDateTime target = parseTime(pass.path("TargetDepartureTime").asText(null));
                    LocalDateTime expected = parseTime(pass.path("ExpectedDepartureTime").asText(null));
                    if (expected == null) expected = target;
                    if (target == null) target = expected;
                    if (expected == null) return;

                    ZonedDateTime expectedZdt = expected.atZone(AMSTERDAM);
                    if (expectedZdt.isBefore(now)) return;

                    String line = pass.path("LinePublicNumber").asText("?");
                    String dest = pass.path("DestinationName50").asText("?");

                    // keep the earliest pass per journey (in case the stop area has multiple TPCs)
                    result.merge(journeyId,
                            new JourneyPass(journeyId, target.atZone(AMSTERDAM), expectedZdt, line, dest),
                            (existing, incoming) -> incoming.expectedTime().isBefore(existing.expectedTime()) ? incoming : existing);
                });
            });
        } catch (Exception e) {
            log.error("Failed to fetch OVapi departures for stop {}: {}", stopCode, e.getMessage());
        }

        return result;
    }

    private Departure toDeparture(JourneyPass pass, ZonedDateTime now) {
        int delay = (int) java.time.Duration.between(pass.targetTime(), pass.expectedTime()).toMinutes();
        int minutesUntil = (int) java.time.Duration.between(now, pass.expectedTime()).toMinutes();
        return new Departure(
                pass.targetTime().format(TIME_FMT),
                pass.expectedTime().format(TIME_FMT),
                delay,
                pass.lineNumber(),
                pass.destination(),
                minutesUntil
        );
    }

    private LocalDateTime parseTime(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            // OVapi returns times like "2024-01-15T14:30:00"
            return LocalDateTime.parse(raw.length() > 19 ? raw.substring(0, 19) : raw);
        } catch (DateTimeParseException e) {
            log.warn("Could not parse OVapi time: {}", raw);
            return null;
        }
    }

    private record JourneyPass(
            String journeyId,
            ZonedDateTime targetTime,
            ZonedDateTime expectedTime,
            String lineNumber,
            String destination
    ) {}
}
