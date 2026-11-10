package work.osmosis.transport.controller;

import eu.osmosis.auth.core.RequiresPrivilege;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.transport.config.TransportProperties;
import work.osmosis.transport.model.BoardResponse;
import work.osmosis.transport.model.Stop;
import work.osmosis.transport.model.Trip;
import work.osmosis.transport.service.OvapiService;

import java.util.List;

@RestController
@RequiresPrivilege("transport:view") // Reading the board, its trips and stops.
public class DepartureController {

    private final OvapiService ovapiService;
    private final TransportProperties props;

    public DepartureController(OvapiService ovapiService, TransportProperties props) {
        this.ovapiService = ovapiService;
        this.props = props;
    }

    /** Every stop we know about, for the live map. */
    @GetMapping("/api/stops")
    public List<Stop> getStops() {
        return props.getStops();
    }

    /** The trips the board offers, in the order the home screen lists them. */
    @GetMapping("/api/trips")
    public List<Trip> getTrips() {
        return props.getTrips();
    }

    /**
     * Departures for one configured trip. Only configured trip ids are accepted, so the
     * public endpoint can never be steered into fetching arbitrary stops from drgl. {@code from}
     * narrows the board to one of the trip's own boarding stops (a stop tapped on the map);
     * anything else is ignored.
     */
    @GetMapping("/api/board")
    public BoardResponse getBoard(@RequestParam String trip, @RequestParam(required = false) String from) {
        return ovapiService.getBoard(trip, from);
    }
}
