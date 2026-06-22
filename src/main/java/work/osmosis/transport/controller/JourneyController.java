package work.osmosis.transport.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestTemplate;
import work.osmosis.transport.model.VehicleInfo;
import work.osmosis.transport.service.GtfsRtService;

import java.util.List;

@RestController
public class JourneyController {

    private static final Logger log = LoggerFactory.getLogger(JourneyController.class);

    private final RestTemplate restTemplate;
    private final GtfsRtService gtfsRtService;
    private final String baseUrl;

    public JourneyController(RestTemplate restTemplate,
                              GtfsRtService gtfsRtService,
                              @Value("${transport.drgl.base-url}") String baseUrl) {
        this.restTemplate = restTemplate;
        this.gtfsRtService = gtfsRtService;
        this.baseUrl = baseUrl;
    }

    @GetMapping("/api/vehicles")
    public List<VehicleInfo> getVehicles() {
        return gtfsRtService.getOpVehicles();
    }

    @GetMapping(value = "/api/journey/position", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> position(@RequestParam String id, @RequestParam String date) {
        return proxy("/journey/" + id + "/" + date + "/position");
    }

    @GetMapping(value = "/api/journey/polyline", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> polyline(@RequestParam String id, @RequestParam String date) {
        return proxy("/journey/" + id + "/" + date + "/polyline");
    }

    private ResponseEntity<String> proxy(String path) {
        String url = baseUrl + path;
        try {
            ResponseEntity<String> upstream = restTemplate.getForEntity(url, String.class);
            return ResponseEntity.status(upstream.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(upstream.getBody());
        } catch (Exception e) {
            log.warn("Upstream request failed for {}: {}", path, e.getMessage());
            return ResponseEntity.notFound().build();
        }
    }
}
