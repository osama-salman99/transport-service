package work.osmosis.transport.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives animation traces posted by the ?debug frontend from a real device, so the on-device
 * behaviour of the screen transition lands in our logs. There is no iOS engine on this Linux
 * host to reproduce the fault, so the device itself is the probe. Read with:
 *   ssh vps journalctl -u transport-service -f | grep ANIMDBG
 */
@RestController
public class DebugController {

    private static final Logger log = LoggerFactory.getLogger("ANIMDBG");

    @PostMapping("/api/anim-debug")
    public void trace(@RequestBody String body) {
        // Single-user personal app; just cap size and flatten newlines so one trace = one line.
        String flat = body.replaceAll("\\s+", " ").trim();
        if (flat.length() > 6000) flat = flat.substring(0, 6000) + "…(truncated)";
        log.info("{}", flat);
    }
}
