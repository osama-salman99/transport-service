package work.osmosis.transport.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static work.osmosis.transport.service.JourneyRouteService.Match;
import static work.osmosis.transport.service.JourneyRouteService.match;

/**
 * The matcher is the whole point of the board: a vehicle belongs on a trip only if its own
 * stop sequence calls at the boarding stop and then, later, at one of the targets. The
 * load-bearing case is that a FAILED route fetch (empty sequence) is unknown, not "doesn't go
 * there" — so a vehicle we can't place is dropped rather than misfiled.
 */
class JourneyRouteServiceTest {

    private static final String FROM = "NL:S:1";   // boarding stop
    private static final String OOST = "NL:S:9";   // preferred target
    private static final String MARKT = "NL:S:8";     // second-choice target
    private static final List<String> TARGETS = List.of(OOST, MARKT);

    @Test
    void emptySequenceIsUnknown() {
        Match m = match(List.of(), FROM, TARGETS);
        assertFalse(m.known());
        assertFalse(m.takesYouThere());
    }

    @Test
    void targetAfterBoardingTakesYouThere() {
        Match m = match(List.of("NL:S:0", FROM, "NL:S:5", OOST), FROM, TARGETS);
        assertTrue(m.takesYouThere());
        assertEquals(OOST, m.alight());
    }

    @Test
    void targetBeforeBoardingDoesNot() {
        // Already passed the target: boarding here takes you the other way.
        Match m = match(List.of(OOST, "NL:S:5", FROM, "NL:S:12"), FROM, TARGETS);
        assertTrue(m.known());
        assertFalse(m.takesYouThere());
    }

    @Test
    void boardingStopNotOnRouteDoesNot() {
        assertFalse(match(List.of("NL:S:5", OOST), FROM, TARGETS).takesYouThere());
    }

    @Test
    void preferredTargetWinsEvenWhenReachedSecond() {
        // A tram from the station calls at the second-choice stop before the preferred one, which is listed
        // first, so it is the stop named as where you get off.
        Match m = match(List.of(FROM, MARKT, OOST), FROM, TARGETS);
        assertEquals(OOST, m.alight());
    }

    @Test
    void fallsBackToTheOnlyTargetReached() {
        // A tram that turns off before the preferred stop: the second choice is the one it reaches.
        Match m = match(List.of(FROM, MARKT, "NL:S:20"), FROM, TARGETS);
        assertEquals(MARKT, m.alight());
    }
}
