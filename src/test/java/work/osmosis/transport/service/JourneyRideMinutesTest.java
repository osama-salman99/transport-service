package work.osmosis.transport.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import work.osmosis.transport.service.JourneyRouteService.Call;

/**
 * The ride length shown on each departure comes from the timetable times on drgl's journey page:
 * leave the boarding stop, arrive at the stop you get off. Read against a page in drgl's own markup
 * (a late tram, with made-up stops) so a change in how the page is read shows up here first.
 */
class JourneyRideMinutesTest {

    private static final String STATION = "NL:S:9016";
    private static final String SQUARE = "NL:S:9018";
    private static final String MARKET = "NL:S:9019";
    private static final String TERMINUS = "NL:S:9023";

    private static List<Call> tram() throws Exception {
        try (InputStream in = JourneyRideMinutesTest.class.getResourceAsStream("/drgl-journey.html")) {
            String html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return JourneyRouteService.parseCalls(Jsoup.parse(html));
        }
    }

    @Test
    void readsEveryStopWithItsTimetableTimes() throws Exception {
        List<Call> calls = tram();
        assertEquals(24, calls.size());
        // "23:52 +1" is the timetable time plus a live delay; only the timetable time is kept.
        assertEquals(new Call(MARKET, 23 * 60 + 52, 23 * 60 + 53), calls.get(19));
        // Most stops list only an arrival.
        assertEquals(new Call(STATION, 23 * 60 + 48, -1), calls.get(16));
    }

    @Test
    void rideIsFromLeavingTheBoardingStopToArrivingAtTheTarget() throws Exception {
        List<Call> calls = tram();
        assertEquals(4, JourneyRouteService.rideMinutes(calls, STATION, MARKET));
        assertEquals(3, JourneyRouteService.rideMinutes(calls, STATION, SQUARE));
        // The market lists a departure (23:53) separately from its arrival; the ride starts at departure.
        assertEquals(6, JourneyRouteService.rideMinutes(calls, MARKET, TERMINUS));
    }

    @Test
    void unknownOrBackwardsRideIsNull() throws Exception {
        List<Call> calls = tram();
        assertNull(JourneyRouteService.rideMinutes(calls, MARKET, STATION));
        assertNull(JourneyRouteService.rideMinutes(calls, "NL:S:nope", MARKET));
        assertNull(JourneyRouteService.rideMinutes(List.of(), STATION, MARKET));
    }

    @Test
    void rideAcrossMidnightWraps() {
        List<Call> calls = List.of(new Call("A", -1, 23 * 60 + 58), new Call("B", 4, -1));
        assertEquals(6, JourneyRouteService.rideMinutes(calls, "A", "B"));
    }

    @Test
    void missingTimeIsNull() {
        List<Call> calls = List.of(new Call("A", -1, -1), new Call("B", 4, -1));
        assertNull(JourneyRouteService.rideMinutes(calls, "A", "B"));
    }
}
