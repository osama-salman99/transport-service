package work.osmosis.transport.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static work.osmosis.transport.service.JourneyRouteService.Direction;
import static work.osmosis.transport.service.JourneyRouteService.classify;

/**
 * The direction classifier is the whole point of the board: a bus is "towards the station"
 * only if its own stop sequence calls at the boarding stop and then, later, at the station.
 * The load-bearing case is that a FAILED route fetch (empty sequence) is UNKNOWN, not AWAY —
 * so an unclassifiable bus is dropped rather than misfiled onto the AWAY board.
 */
class JourneyRouteServiceTest {

    private static final String FROM = "NL:S:1"; // boarding stop
    private static final String STATION = "NL:S:9"; // the target

    @Test
    void emptySequenceIsUnknown_notAway() {
        // A route fetch that failed yields an empty sequence. It must NOT look like "away".
        assertEquals(Direction.UNKNOWN, classify(List.of(), FROM, STATION));
    }

    @Test
    void callsAtStationAfterBoardingIsTowardsStation() {
        assertEquals(Direction.TO_STATION,
                classify(List.of("NL:S:0", FROM, "NL:S:5", STATION), FROM, STATION));
    }

    @Test
    void stationBeforeBoardingIsAway() {
        // The bus passed the station already; boarding here takes you away from it.
        assertEquals(Direction.AWAY,
                classify(List.of(STATION, "NL:S:5", FROM, "NL:S:12"), FROM, STATION));
    }

    @Test
    void routeThatNeverReachesStationIsAway() {
        // A genuine negative from a successful fetch: the 24 up the Buitenweg never calls the
        // station after this stop. Definitively away — distinct from UNKNOWN.
        assertEquals(Direction.AWAY,
                classify(List.of(FROM, "NL:S:5", "NL:S:6"), FROM, STATION));
    }

    @Test
    void boardingStopNotOnRouteIsAway() {
        // Fetched fine, but this journey does not call at the boarding stop at all → not towards.
        assertEquals(Direction.AWAY,
                classify(List.of("NL:S:5", STATION), FROM, STATION));
    }

    @Test
    void stationIsTheLastStop() {
        assertEquals(Direction.TO_STATION,
                classify(List.of(FROM, "NL:S:5", STATION), FROM, STATION));
    }
}
