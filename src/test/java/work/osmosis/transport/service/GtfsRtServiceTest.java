package work.osmosis.transport.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** OP trip ids in the live feed must line up with drgl's journey ids, or no row is ever live. */
class GtfsRtServiceTest {

    @Test
    void stripsTheServiceDate() {
        assertEquals("OP:5:1001", GtfsRtService.stripDatePrefix("2026-10-01:OP:5:1001"));
        assertEquals("OP:5:1001", GtfsRtService.stripDatePrefix("OP:5:1001"));
    }

    @Test
    void lineNumberIsTheMiddleField() {
        assertEquals("5", GtfsRtService.extractLineNumber("OP:5:1001"));
        assertEquals("6", GtfsRtService.extractLineNumber("OP:6:113746"));
    }

    @Test
    void modeComesFromDrglsLabel() {
        assertEquals("TRAM", OvapiService.modeOf("Tram • OP "));
        assertEquals("BUS", OvapiService.modeOf("Bus • OP "));
        assertEquals("BUS", OvapiService.modeOf(""));
    }
}
