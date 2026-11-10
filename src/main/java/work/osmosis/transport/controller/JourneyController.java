package work.osmosis.transport.controller;

import eu.osmosis.auth.core.RequiresPrivilege;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.transport.model.VehicleInfo;
import work.osmosis.transport.service.GtfsRtService;
import work.osmosis.transport.service.JourneyShapeService;

import java.util.List;
import java.util.Map;

@RestController
@RequiresPrivilege("transport:view") // Reading the live map: vehicle positions and a journey's route.
public class JourneyController {

    private final GtfsRtService gtfsRtService;
    private final JourneyShapeService shapeService;

    public JourneyController(GtfsRtService gtfsRtService, JourneyShapeService shapeService) {
        this.gtfsRtService = gtfsRtService;
        this.shapeService = shapeService;
    }

    @GetMapping("/api/vehicles")
    public List<VehicleInfo> getVehicles() {
        return gtfsRtService.getTrackedVehicles();
    }

    /**
     * Drawn shape (ordered [lat,lon] vertices, start → end) of one bus journey, so the map can
     * overlay the route still ahead of a tapped bus. The id/date are strictly validated before
     * they reach drgl — unlike the old raw pass-through proxy, this cannot be used as an open
     * proxy. Returns {"points": [...]}; empty points when the journey has no known shape.
     */
    @GetMapping("/api/journey/shape")
    public ResponseEntity<Map<String, List<double[]>>> shape(@RequestParam String id,
                                                             @RequestParam String date) {
        if (!shapeService.valid(id, date)) return ResponseEntity.badRequest().build();
        return ResponseEntity.ok(Map.of("points", shapeService.shape(id, date)));
    }
}
