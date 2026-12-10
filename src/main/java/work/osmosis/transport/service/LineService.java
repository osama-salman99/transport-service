package work.osmosis.transport.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import work.osmosis.transport.model.Stop;
import work.osmosis.transport.model.Trip;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * The lines that serve the trips, worked out from what actually runs rather than written down:
 * every journey on a boarding stop's panel that takes you where the trip goes belongs to a line
 * the trip uses. For each line it keeps which of the configured stops it calls at, in order,
 * and which way it carries on past the first and the last of them, so the home screen can draw
 * a map of the lines from the stops' own positions. The same list decides which vehicles the
 * live map shows.
 *
 * <p>Kept in the database, so a restart in the night still knows the lines that only run by day.
 * A line not seen for {@link #FORGET_AFTER_MS} is dropped.
 */
@Service
public class LineService {

    private static final Logger log = LoggerFactory.getLogger(LineService.class);
    static final long FORGET_AFTER_MS = 14 * 86_400_000L;
    /** How often a line that is still running has its "last seen" written down. */
    private static final long TOUCH_EVERY_MS = 3_600_000L;
    /** How far past its first or last stop a line's direction is read, in metres along its shape. */
    private static final double LEAD_M = 500;

    /**
     * One line on the map.
     *
     * @param key    operator and line number as the feeds write them, e.g. "OP:5"
     * @param line   the line number people know it by
     * @param mode   TRAM, BUS or METRO
     * @param trip   the first trip (in the settings' order) it serves: what a tap on it opens
     * @param stops  the configured stops it calls at, in the order it calls at them
     * @param head   a point [lat, lon] it comes from before its first stop, or null when it starts there
     * @param tail   a point [lat, lon] it goes on to after its last stop, or null when it ends there
     */
    public record MapLine(String key, String line, String mode, String trip, List<String> stops,
                          double[] head, double[] tail, long lastSeen) {}

    private final JdbcTemplate db;
    private final TripStore store;
    private final OvapiService ovapi;
    private final JourneyRouteService routes;
    private final JourneyShapeService shapes;
    private final Map<String, MapLine> lines = new ConcurrentHashMap<>();
    private volatile boolean loaded;

    public LineService(JdbcTemplate db, TripStore store, OvapiService ovapi,
                       JourneyRouteService routes, JourneyShapeService shapes) {
        this.db = db;
        this.store = store;
        this.ovapi = ovapi;
        this.routes = routes;
        this.shapes = shapes;
    }

    /** The lines, trams first, then the ones calling at the most stops. Only those that fit the current trips. */
    public List<MapLine> lines() {
        load();
        TripStore.Snapshot s = store.snapshot();
        return lines.values().stream()
                .filter(l -> fits(l, s))
                .sorted(Comparator.comparing((MapLine l) -> !"TRAM".equals(l.mode()))
                        .thenComparing(l -> -l.stops().size())
                        .thenComparing(MapLine::key))
                .toList();
    }

    /** The start of every tracked vehicle's trip id, e.g. "OP:5:" (the live feed's ids look like "OP:5:1234"). */
    public Set<String> tripIdPrefixes() {
        return lines().stream().map(l -> l.key() + ":").collect(Collectors.toUnmodifiableSet());
    }

    /** A line drawn for stops or a trip that have since been removed is left out until it is seen again. */
    private static boolean fits(MapLine l, TripStore.Snapshot s) {
        return s.byId().containsKey(l.trip()) && s.byCode().keySet().containsAll(l.stops());
    }

    private void load() {
        if (loaded) return;
        synchronized (this) {
            if (loaded) return;
            db.query("SELECT line_key, line, mode, trip_id, stops, head_lat, head_lon, tail_lat, tail_lon, last_seen FROM seen_line", rs -> {
                MapLine l = new MapLine(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        Arrays.stream(rs.getString(5).split(",")).filter(c -> !c.isBlank()).toList(),
                        point(rs.getObject(6), rs.getObject(7)), point(rs.getObject(8), rs.getObject(9)), rs.getLong(10));
                lines.put(l.key(), l);
            });
            loaded = true;
        }
    }

    private static double[] point(Object lat, Object lon) {
        return lat instanceof Number a && lon instanceof Number b ? new double[]{a.doubleValue(), b.doubleValue()} : null;
    }

    /** Looks at what is running now, after the board's caches have been warmed. */
    @Scheduled(initialDelay = 15_000, fixedDelay = 90_000)
    public void refresh() {
        try {
            learn();
        } catch (Exception e) {
            log.warn("Working out the lines failed: {}", e.getMessage());
        }
    }

    void learn() {
        load();
        TripStore.Snapshot s = store.snapshot();
        long now = System.currentTimeMillis();
        record Seen(OvapiService.JourneyAt journey, String trip, List<String> seq, List<String> stops) {}
        Map<String, Seen> seen = new LinkedHashMap<>();
        for (Trip trip : s.trips()) {
            for (String from : trip.from()) {
                for (OvapiService.JourneyAt j : ovapi.journeysAt(from)) {
                    String key = keyOf(j.journeyId());
                    if (key == null) continue;
                    List<String> seq = routes.stopSequence(j.journeyId(), j.journeyDate());
                    if (!JourneyRouteService.match(seq, from, trip.to()).takesYouThere()) continue;
                    List<String> stops = new ArrayList<>(new LinkedHashSet<>(seq.stream().filter(s.byCode()::containsKey).toList()));
                    Seen had = seen.get(key);
                    // The journey calling at the most of the stops draws the line; the first trip it serves stays its trip.
                    if (had == null || stops.size() > had.stops().size())
                        seen.put(key, new Seen(j, had == null ? trip.id() : had.trip(), seq, stops));
                }
            }
        }
        for (Map.Entry<String, Seen> e : seen.entrySet()) {
            Seen n = e.getValue();
            MapLine old = lines.get(e.getKey());
            boolean better = old == null || !fits(old, s) || n.stops().size() > old.stops().size()
                    || !s.byId().containsKey(old.trip());
            if (better) {
                MapLine l = draw(e.getKey(), n.journey(), n.trip(), n.seq(), n.stops(), s, now);
                if (l != null) save(l);
            } else if (now - old.lastSeen() > TOUCH_EVERY_MS) {
                db.update("UPDATE seen_line SET last_seen = ? WHERE line_key = ?", now, old.key());
                lines.put(old.key(), new MapLine(old.key(), old.line(), old.mode(), old.trip(), old.stops(), old.head(), old.tail(), now));
            }
        }
        for (MapLine l : List.copyOf(lines.values())) {
            if (now - l.lastSeen() > FORGET_AFTER_MS) {
                db.update("DELETE FROM seen_line WHERE line_key = ?", l.key());
                lines.remove(l.key());
            }
        }
    }

    /** The line as one journey runs it; null while the shape it needs could not be fetched. */
    private MapLine draw(String key, OvapiService.JourneyAt j, String trip, List<String> seq, List<String> stops,
                         TripStore.Snapshot s, long now) {
        if (stops.isEmpty()) return null;
        boolean before = seq.indexOf(stops.get(0)) > 0;
        boolean after = seq.lastIndexOf(stops.get(stops.size() - 1)) < seq.size() - 1;
        double[] head = null, tail = null;
        if (before || after) {
            List<double[]> shape = shapes.valid(j.journeyId(), j.journeyDate()) ? shapes.shape(j.journeyId(), j.journeyDate()) : List.of();
            if (shape.size() < 2) return null;
            if (before) head = lead(shape, s.byCode().get(stops.get(0)), -1);
            if (after) tail = lead(shape, s.byCode().get(stops.get(stops.size() - 1)), 1);
        }
        return new MapLine(key, j.lineNumber().isBlank() ? key.substring(key.indexOf(':') + 1) : j.lineNumber(),
                j.mode(), trip, List.copyOf(stops), head, tail, now);
    }

    /** The point {@link #LEAD_M} along the shape from where it passes the stop, backwards (-1) or onwards (1). */
    static double[] lead(List<double[]> shape, Stop stop, int dir) {
        int at = 0;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < shape.size(); i++) {
            double d = metres(shape.get(i), stop.lat(), stop.lon());
            if (d < best) { best = d; at = i; }
        }
        double run = 0;
        for (int i = at; i + dir >= 0 && i + dir < shape.size(); i += dir) {
            run += metres(shape.get(i), shape.get(i + dir)[0], shape.get(i + dir)[1]);
            if (run >= LEAD_M) return shape.get(i + dir).clone();
        }
        double[] end = shape.get(dir < 0 ? 0 : shape.size() - 1);
        return metres(end, stop.lat(), stop.lon()) > 50 ? end.clone() : null;
    }

    private static double metres(double[] p, double lat, double lon) {
        double k = Math.cos(Math.toRadians(lat));
        return Math.hypot((p[1] - lon) * k * 111_320, (p[0] - lat) * 110_540);
    }

    /** "OP:5:1234" → "OP:5": the operator and line of a journey id. */
    static String keyOf(String journeyId) {
        String[] p = journeyId == null ? new String[0] : journeyId.split(":");
        return p.length >= 3 && !p[0].isEmpty() && !p[1].isEmpty() ? p[0] + ":" + p[1] : null;
    }

    private void save(MapLine l) {
        Object[] args = {l.line(), l.mode(), l.trip(), String.join(",", l.stops()),
                l.head() == null ? null : l.head()[0], l.head() == null ? null : l.head()[1],
                l.tail() == null ? null : l.tail()[0], l.tail() == null ? null : l.tail()[1], l.lastSeen(), l.key()};
        int n = db.update("UPDATE seen_line SET line = ?, mode = ?, trip_id = ?, stops = ?, head_lat = ?, head_lon = ?, tail_lat = ?, tail_lon = ?, last_seen = ? WHERE line_key = ?", args);
        if (n == 0) db.update("INSERT INTO seen_line (line, mode, trip_id, stops, head_lat, head_lon, tail_lat, tail_lon, last_seen, line_key) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", args);
        lines.put(l.key(), l);
        log.info("Line {} ({}) serves trip {} at {} stops", l.line(), l.mode(), l.trip(), l.stops().size());
    }
}
