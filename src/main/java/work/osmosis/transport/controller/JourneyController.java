package work.osmosis.transport.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.transport.model.VehicleInfo;
import work.osmosis.transport.service.GtfsRtService;

import java.util.List;

@RestController
public class JourneyController {

    private final GtfsRtService gtfsRtService;

    public JourneyController(GtfsRtService gtfsRtService) {
        this.gtfsRtService = gtfsRtService;
    }

    @GetMapping("/api/vehicles")
    public List<VehicleInfo> getVehicles() {
        return gtfsRtService.getOpVehicles();
    }

    // Removed /api/journey/position and /api/journey/polyline: both proxied user-supplied
    // id/date straight into a drgl.nl request path and were never called by the frontend
    // (the map draws from /api/vehicles instead). On a publicly reachable, un-walled board
    // they were a needless open-proxy / path-injection surface.
}
