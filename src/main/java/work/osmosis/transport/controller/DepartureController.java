package work.osmosis.transport.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.transport.config.TransportProperties;
import work.osmosis.transport.model.BoardResponse;
import work.osmosis.transport.model.Stop;
import work.osmosis.transport.service.OvapiService;

import java.util.List;

@RestController
public class DepartureController {

    // The UI only ever selects from the handful of configured stops, but the endpoint is
    // public-shaped: cap and de-duplicate the parsed codes so a hand-crafted query can't fan
    // out into a pile of drgl fetches or repeat the same stop.
    private static final int MAX_STOPS = 20;

    private final OvapiService ovapiService;
    private final TransportProperties props;

    public DepartureController(OvapiService ovapiService, TransportProperties props) {
        this.ovapiService = ovapiService;
        this.props = props;
    }

    /** Every stop we know about, ordered Heuvelstad Station -> Bergveld. */
    @GetMapping("/api/stops")
    public List<Stop> getStops() {
        return props.getStops();
    }

    /**
     * Departures from one or more stops, in a single direction.
     *
     * @param stops     comma-separated stop codes
     * @param direction TO_STATION (towards Heuvelstad Station), AWAY, or BOTH (either direction)
     */
    @GetMapping("/api/board")
    public BoardResponse getBoard(
            @RequestParam String stops,
            @RequestParam(defaultValue = OvapiService.TO_STATION) String direction) {
        List<String> codes = List.of(stops.split(",")).stream()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .limit(MAX_STOPS)
                .toList();
        return ovapiService.getBoard(codes, direction);
    }
}
