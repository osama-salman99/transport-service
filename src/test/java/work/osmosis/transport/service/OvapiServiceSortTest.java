package work.osmosis.transport.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import work.osmosis.transport.model.Departure;

class OvapiServiceSortTest {

    /** A Departure with only the fields the sort + display care about set. */
    private static Departure dep(String id, int minutesUntil, long expectedEpochMs) {
        return new Departure(
                "STOP", "Stop", "10:00", "10:00", 0, "21", id, "", "OP",
                minutesUntil, expectedEpochMs, "j-" + id, "2026-07-29", null);
    }

    /**
     * Two buses that fall in the same minutesUntil bucket (both truncate to 1) but leave at
     * different instants must be ordered by the exact instant — the one that leaves sooner first,
     * matching the floored-to-wall-minute countdown each row displays. Sorting by minutesUntil left
     * their order to the arbitrary scrape sequence, which could show "2 min" above "1 min".
     */
    @Test
    void ordersByExactInstantNotTruncatedMinute() {
        // now = 10:00:30. A leaves 10:01:50 (80s -> minutesUntil 1, displays "1").
        //                  B leaves 10:02:10 (100s -> minutesUntil 1, displays "2").
        long base = 1_785_000_030_000L; // arbitrary "now"
        Departure a = dep("A", 1, base + 80_000);
        Departure b = dep("B", 1, base + 100_000);

        // Start in the "wrong" (later-first) order to prove the comparator reorders it.
        List<Departure> list = new ArrayList<>(List.of(b, a));
        list.sort(OvapiService.BY_DEPARTURE_TIME);

        assertEquals(List.of("A", "B"), list.stream().map(Departure::destination).toList());
    }
}
