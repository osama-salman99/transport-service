package work.osmosis.transport.controller;

import eu.osmosis.auth.core.RequiresPrivilege;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.transport.model.Stop;
import work.osmosis.transport.model.Trip;
import work.osmosis.transport.service.MapDrawingStore;
import work.osmosis.transport.service.TripStore;

import java.util.Map;

/**
 * Changing the stops and trips, from the settings page. Reading them is {@code /api/stops} and
 * {@code /api/trips}; a refused change answers with the reason, which the page shows.
 */
@RestController
@RequiresPrivilege("transport:edit") // Changing the stops and trips.
public class SettingsController {

    private final TripStore store;
    private final MapDrawingStore drawing;

    public SettingsController(TripStore store, MapDrawingStore drawing) {
        this.store = store;
        this.drawing = drawing;
    }

    /** The token the settings page needs before it may change anything. */
    @GetMapping("/api/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }

    /** Adds a stop, or changes the one with this code. */
    @PutMapping("/api/settings/stops/{code}")
    public Stop saveStop(@PathVariable String code, @RequestBody TripStore.StopInput in) {
        return store.saveStop(code, in);
    }

    @DeleteMapping("/api/settings/stops/{code}")
    public ResponseEntity<Void> deleteStop(@PathVariable String code) {
        store.deleteStop(code);
        return ResponseEntity.noContent().build();
    }

    /** Moves a stop up ({@code by=-1}) or down ({@code by=1}) in the list. */
    @PostMapping("/api/settings/stops/{code}/move")
    public ResponseEntity<Void> moveStop(@PathVariable String code, @RequestParam int by) {
        store.moveStop(code, by);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/settings/trips")
    public Trip addTrip(@RequestBody TripStore.TripInput in) {
        return store.addTrip(in);
    }

    @PutMapping("/api/settings/trips/{id}")
    public Trip updateTrip(@PathVariable String id, @RequestBody TripStore.TripInput in) {
        return store.updateTrip(id, in);
    }

    @DeleteMapping("/api/settings/trips/{id}")
    public ResponseEntity<Void> deleteTrip(@PathVariable String id) {
        store.deleteTrip(id);
        return ResponseEntity.noContent().build();
    }

    /** Moves a trip up ({@code by=-1}) or down ({@code by=1}): the first trips are the home screen's cards. */
    @PostMapping("/api/settings/trips/{id}/move")
    public ResponseEntity<Void> moveTrip(@PathVariable String id, @RequestParam int by) {
        store.moveTrip(id, by);
        return ResponseEntity.noContent().build();
    }

    /** Stores a hand-drawn map for the home screen (its shape: docs/map-drawing.md). */
    @PutMapping(value = "/api/settings/map-drawing", consumes = "application/json")
    public ResponseEntity<Void> saveMapDrawing(@RequestBody String body) {
        drawing.save(body);
        return ResponseEntity.noContent().build();
    }

    /** Removes it: the map is drawn from the stops' positions again. */
    @DeleteMapping("/api/settings/map-drawing")
    public ResponseEntity<Void> deleteMapDrawing() {
        drawing.clear();
        return ResponseEntity.noContent().build();
    }
}
