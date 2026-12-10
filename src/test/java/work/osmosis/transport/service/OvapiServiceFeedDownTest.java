package work.osmosis.transport.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * {@link OvapiService#isFeedDown()} is the signal the board turns into the user-facing "Storing"
 * banner, so it must be true only when drgl is genuinely unreachable — never merely because a
 * quiet night produced no departures. It keys off {@code lastSuccessfulFetchAt} (updated on any
 * HTTP-200 panel fetch), not {@code lastGoodScrapeAt} (updated only on non-empty results).
 */
class OvapiServiceFeedDownTest {

    private static OvapiService newService() {
        // isFeedDown() reads only lastSuccessfulFetchAt; the collaborators aren't touched here.
        return new OvapiService(null, null, null, null);
    }

    @Test
    void freshServiceIsNotFeedDown() {
        assertFalse(newService().isFeedDown(), "a just-started service has a fresh fetch timestamp");
    }

    @Test
    void feedDownOnlyAfterFetchesStopReachingDrgl() {
        OvapiService s = newService();
        ReflectionTestUtils.setField(
                s, "lastSuccessfulFetchAt",
                System.currentTimeMillis() - Duration.ofMinutes(6).toMillis());
        assertTrue(s.isFeedDown(), "no successful fetch for >5min = feed down");

        // A single successful fetch (even an empty quiet-night panel) clears it again.
        ReflectionTestUtils.setField(s, "lastSuccessfulFetchAt", System.currentTimeMillis());
        assertFalse(s.isFeedDown(), "a fresh reach to drgl means the feed is up");
    }
}
