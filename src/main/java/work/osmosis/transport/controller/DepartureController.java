package work.osmosis.transport.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.transport.model.DeparturesResponse;
import work.osmosis.transport.service.OvapiService;

@RestController
public class DepartureController {

    private final OvapiService ovapiService;

    public DepartureController(OvapiService ovapiService) {
        this.ovapiService = ovapiService;
    }

    @GetMapping("/api/departures")
    public DeparturesResponse getDepartures() {
        return ovapiService.getDepartures();
    }
}
