package work.osmosis.transport.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Trip ids in the live feed must line up with drgl's journey ids, or no row is ever live. */
class GtfsRtServiceTest {

    @Test
    void stripsTheServiceDate() {
        assertEquals("OP:5:1234", GtfsRtService.stripDatePrefix("2030-01-01:OP:5:1234"));
        assertEquals("OP:5:1234", GtfsRtService.stripDatePrefix("OP:5:1234"));
    }

    @Test
    void lineNumberIsTheMiddleField() {
        assertEquals("5", GtfsRtService.extractLineNumber("OP:5:1234"));
        assertEquals("123", GtfsRtService.extractLineNumber("OP:123:98765"));
    }

    @Test
    void modeComesFromDrglsLabel() {
        assertEquals("TRAM", OvapiService.modeOf("Tram • OP "));
        assertEquals("BUS", OvapiService.modeOf("Bus • OP "));
        assertEquals("BUS", OvapiService.modeOf(""));
    }
}
