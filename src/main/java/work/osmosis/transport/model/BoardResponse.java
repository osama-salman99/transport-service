package work.osmosis.transport.model;

import java.util.List;

/**
 * @param trip  the trip this board answers, or null when the id was unknown
 * @param stale true when the drgl feed itself is unreachable (no panel fetch has reached drgl
 *     for {@code FEED_DOWN_MS}) — a genuine outage, not a quiet evening. Lets the board show a
 *     distinct "Storing" banner on an empty list instead of the ordinary empty message. It is
 *     deliberately NOT the "no departures for a while" signal ({@code isScrapeStale}), which
 *     also trips on a dead-quiet night and would cry wolf.
 */
public record BoardResponse(
        Trip trip, List<Stop> stops, List<Departure> departures, boolean stale) {}
