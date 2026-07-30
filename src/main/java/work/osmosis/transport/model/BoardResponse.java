package work.osmosis.transport.model;

import java.util.List;

/**
 * @param stale true when the drgl feed itself is unreachable (no panel fetch has reached drgl
 *     for {@code FEED_DOWN_MS}) — a genuine outage, not a quiet evening. Lets the board show a
 *     distinct "Storing" banner on an empty list instead of the ordinary "Geen bussen". It is
 *     deliberately NOT the "no departures for a while" signal ({@code isScrapeStale}), which
 *     also trips on a dead-quiet night and would cry wolf.
 */
public record BoardResponse(
        List<Stop> stops, String direction, List<Departure> departures, boolean stale) {}
