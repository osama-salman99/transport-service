package work.osmosis.transport.controller;

import eu.osmosis.auth.core.RequiresPrivilege;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.transport.model.BoardResponse;
import work.osmosis.transport.model.Stop;
import work.osmosis.transport.model.Trip;
import work.osmosis.transport.service.LineService;
import work.osmosis.transport.service.MapDrawingStore;
import work.osmosis.transport.service.OvapiService;
import work.osmosis.transport.service.TripStore;

import java.util.List;

@RestController
@RequiresPrivilege("transport:view") // Reading the board, its trips, stops and lines.
public class DepartureController {

    private final OvapiService ovapiService;
    private final TripStore store;
    private final LineService lines;
    private final MapDrawingStore drawing;

    public DepartureController(OvapiService ovapiService, TripStore store, LineService lines, MapDrawingStore drawing) {
        this.ovapiService = ovapiService;
        this.store = store;
        this.lines = lines;
        this.drawing = drawing;
    }

    /** Every stop we know about, for the live map. */
    @GetMapping("/api/stops")
    public List<Stop> getStops() {
        return store.stops();
    }

    /** The trips the board offers, in the order the home screen lists them. */
    @GetMapping("/api/trips")
    public List<Trip> getTrips() {
        return store.trips();
    }

    /** The lines that serve the trips, with the stops each calls at: the home screen draws its map from them. */
    @GetMapping("/api/lines")
    public List<LineService.MapLine> getLines() {
        return lines.lines();
    }

    /** The hand-drawn map, if the owner stored one; {@code null} means draw it from the stops. */
    @GetMapping(value = "/api/map-drawing", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> getMapDrawing() {
        String body = drawing.get();
        return ResponseEntity.ok(body != null ? body : "null");
    }

    /**
     * Departures for one configured trip. Only configured trip ids are accepted, so the
     * endpoint can never be steered into fetching arbitrary stops from drgl. {@code from}
     * narrows the board to one of the trip's own boarding stops (a stop tapped on the map);
     * anything else is ignored.
     */
    @GetMapping("/api/board")
    public BoardResponse getBoard(@RequestParam String trip, @RequestParam(required = false) String from) {
        return ovapiService.getBoard(trip, from);
    }
}
