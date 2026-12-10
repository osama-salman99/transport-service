package work.osmosis.transport.model;

import java.util.List;

/**
 * One journey the board offers, e.g. "from home to the station".
 *
 * @param from       stops you may board at, most preferred first
 * @param to         stops you may get off at, most preferred first
 * @param pair       id of the same trip in the opposite direction, or null
 * @param showAlight whether each row should name the stop you get off at — useful when the
 *                   {@code to} stops are far enough apart that it matters which one a vehicle reaches
 */
public record Trip(String id, String name, String pair, boolean showAlight,
                   List<String> from, List<String> to) {}
