package work.osmosis.transport.controller;

import eu.osmosis.auth.core.RequiresPrivilege;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.transport.service.EtaService;
import work.osmosis.transport.service.TelemetryRecorder;

import java.util.Map;

/**
 * Read-only introspection for the ETA pipeline: how much training data has been recorded, and
 * which ETA model is currently answering. Public and un-walled like the board, so an external
 * monitor or scheduled reminder that can't reach the VPS can still see real progress.
 */
@RestController
@RequiresPrivilege("transport:view") // Reading the recorder's counters.
public class RecordingController {

    private final TelemetryRecorder recorder;
    private final EtaService eta;

    public RecordingController(TelemetryRecorder recorder, EtaService eta) {
        this.recorder = recorder;
        this.eta = eta;
    }

    /** Day coverage, file counts, bytes, and the current day's row counts for each stream. */
    @GetMapping("/api/recording/stats")
    public Map<String, Object> stats() {
        Map<String, Object> out = new java.util.LinkedHashMap<>(recorder.stats());
        out.put("etaModel", eta.modelName());
        return out;
    }
}
