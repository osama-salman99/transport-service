package work.osmosis.transport.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.transport.config.TransportProperties;
import work.osmosis.transport.model.DeparturesResponse;
import work.osmosis.transport.model.Stop;
import work.osmosis.transport.service.OvapiService;

import java.util.List;

@RestController
public class DepartureController {

    private final OvapiService ovapiService;
    private final TransportProperties props;

    public DepartureController(OvapiService ovapiService, TransportProperties props) {
        this.ovapiService = ovapiService;
        this.props = props;
    }

    /** The selectable stops, ordered Heuvelstad Station -> Bergveld. */
    @GetMapping("/api/stops")
    public List<Stop> getStops() {
        return props.getStops();
    }

    @GetMapping("/api/departures")
    public DeparturesResponse getDepartures(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return ovapiService.getDepartures(
                from != null ? from : props.getDefaultFrom(),
                to != null ? to : props.getDefaultTo()
        );
    }
}
