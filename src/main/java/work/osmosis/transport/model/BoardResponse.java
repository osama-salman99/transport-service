package work.osmosis.transport.model;

import java.util.List;

/**
 * @param stale true when the drgl scrape has gone stale (no real departures
 *     across any stop for {@code SCRAPE_STALE_MS}) — an outage, not a quiet evening. Lets the
 *     board show a distinct "Storing" banner on an empty list instead of the ordinary
 *     "Geen bussen", which otherwise looks identical to a genuinely empty late-night board.
 */
public record BoardResponse(
        List<Stop> stops, String direction, List<Departure> departures, boolean stale) {}
