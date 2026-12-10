package work.osmosis.transport.service;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import work.osmosis.transport.model.Stop;
import work.osmosis.transport.model.Trip;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The stops and trips the board offers, kept in the database and edited on the settings page.
 * A new database starts empty. Everything reads from a copy held in memory, which every change
 * replaces, so the board never waits on the database.
 */
@Service
public class TripStore {

    /** A drgl stop code, e.g. "NL:S:90001234". It goes into drgl addresses, so nothing else is let through. */
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9:._-]{1,40}");

    /** What the board reads: every stop and trip, in the order the settings page lists them. */
    public record Snapshot(List<Stop> stops, List<Trip> trips, Map<String, Stop> byCode, Map<String, Trip> byId) {}

    /** A stop as the settings page sends it; the code is in the address. */
    public record StopInput(String name, Double lat, Double lon) {}

    /** A trip as the settings page sends it. {@code pair} is the trip back, or blank for none. */
    public record TripInput(String name, String pair, Boolean showAlight, List<String> from, List<String> to) {}

    private final JdbcTemplate db;
    private volatile Snapshot snap;

    public TripStore(JdbcTemplate db) {
        this.db = db;
    }

    public Snapshot snapshot() {
        Snapshot s = snap;
        return s != null ? s : reload();
    }

    public List<Stop> stops() { return snapshot().stops(); }

    public List<Trip> trips() { return snapshot().trips(); }

    public Stop stopByCode(String code) { return code == null ? null : snapshot().byCode().get(code); }

    public Trip tripById(String id) { return id == null ? null : snapshot().byId().get(id); }

    private synchronized Snapshot reload() {
        List<Stop> stops = db.query("SELECT code, name, lat, lon FROM stop ORDER BY sort_order, code",
                (rs, i) -> new Stop(rs.getString(1), rs.getString(2), rs.getDouble(3), rs.getDouble(4)));
        List<Trip> trips = db.query("SELECT id, name, pair_id, show_alight, from_stops, to_stops FROM trip ORDER BY sort_order, id",
                (rs, i) -> new Trip(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4),
                        split(rs.getString(5)), split(rs.getString(6))));
        Snapshot s = new Snapshot(List.copyOf(stops), List.copyOf(trips),
                index(stops, Stop::code), index(trips, Trip::id));
        snap = s;
        return s;
    }

    private static <T> Map<String, T> index(List<T> list, Function<T, String> key) {
        return list.stream().collect(Collectors.toUnmodifiableMap(key, Function.identity(), (a, b) -> a));
    }

    private static List<String> split(String codes) {
        if (codes == null || codes.isBlank()) return List.of();
        return Arrays.stream(codes.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    // ── stops ──

    /** Adds the stop, or changes it when its code is already there. */
    @Transactional
    public synchronized Stop saveStop(String code, StopInput in) {
        if (code == null || !CODE.matcher(code).matches()) throw bad("Een haltecode bestaat uit letters, cijfers en : . _ - (zoals NL:S:90001234).");
        String name = text(in == null ? null : in.name(), 80, "De halte heeft een naam nodig.");
        if (in.lat() == null || in.lon() == null || !(Math.abs(in.lat()) <= 90) || !(Math.abs(in.lon()) <= 180))
            throw bad("De plek is breedte- en lengtegraad, zoals 52.1, 4.3.");
        int updated = db.update("UPDATE stop SET name = ?, lat = ?, lon = ? WHERE code = ?", name, in.lat(), in.lon(), code);
        if (updated == 0) {
            Integer last = db.queryForObject("SELECT COALESCE(MAX(sort_order), -1) FROM stop", Integer.class);
            db.update("INSERT INTO stop (code, name, lat, lon, sort_order) VALUES (?, ?, ?, ?, ?)",
                    code, name, in.lat(), in.lon(), (last == null ? -1 : last) + 1);
        }
        reload();
        return stopByCode(code);
    }

    /** Removes a stop no trip uses any more. */
    @Transactional
    public synchronized void deleteStop(String code) {
        if (stopByCode(code) == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Die halte bestaat niet.");
        for (Trip t : trips()) {
            if (t.from().contains(code) || t.to().contains(code))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "De rit “" + t.name() + "” gebruikt deze halte nog.");
        }
        db.update("DELETE FROM stop WHERE code = ?", code);
        reload();
    }

    /** Moves a stop one place up ({@code by} -1) or down (1) in the list. */
    @Transactional
    public synchronized void moveStop(String code, int by) {
        List<String> order = new ArrayList<>(stops().stream().map(Stop::code).toList());
        if (!move(order, code, by)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Die halte bestaat niet.");
        for (int i = 0; i < order.size(); i++) db.update("UPDATE stop SET sort_order = ? WHERE code = ?", i, order.get(i));
        reload();
    }

    // ── trips ──

    /** Adds a trip; its id is made from its name. */
    @Transactional
    public synchronized Trip addTrip(TripInput in) {
        String name = text(in == null ? null : in.name(), 60, "De rit heeft een naam nodig.");
        String id = freeId(name);
        Integer last = db.queryForObject("SELECT COALESCE(MAX(sort_order), -1) FROM trip", Integer.class);
        db.update("INSERT INTO trip (id, name, pair_id, show_alight, from_stops, to_stops, sort_order) VALUES (?, ?, NULL, false, '', '', ?)",
                id, name, (last == null ? -1 : last) + 1);
        return write(id, in);
    }

    @Transactional
    public synchronized Trip updateTrip(String id, TripInput in) {
        if (tripById(id) == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Die rit bestaat niet.");
        return write(id, in);
    }

    private Trip write(String id, TripInput in) {
        String name = text(in.name(), 60, "De rit heeft een naam nodig.");
        List<String> from = codes(in.from(), "Kies minstens één halte om in te stappen.");
        List<String> to = codes(in.to(), "Kies minstens één halte om uit te stappen.");
        String pair = in.pair() == null || in.pair().isBlank() ? null : in.pair();
        if (pair != null && (pair.equals(id) || tripById(pair) == null)) throw bad("De terugrit moet een andere, bestaande rit zijn.");
        db.update("UPDATE trip SET name = ?, show_alight = ?, from_stops = ?, to_stops = ? WHERE id = ?",
                name, Boolean.TRUE.equals(in.showAlight()), String.join(",", from), String.join(",", to), id);
        // A pair goes both ways: whatever either trip was paired with before lets go of it.
        db.update("UPDATE trip SET pair_id = NULL WHERE pair_id = ? OR id = ?", id, id);
        if (pair != null) {
            db.update("UPDATE trip SET pair_id = NULL WHERE pair_id = ? OR id = ?", pair, pair);
            db.update("UPDATE trip SET pair_id = ? WHERE id = ?", pair, id);
            db.update("UPDATE trip SET pair_id = ? WHERE id = ?", id, pair);
        }
        reload();
        return tripById(id);
    }

    @Transactional
    public synchronized void deleteTrip(String id) {
        if (tripById(id) == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Die rit bestaat niet.");
        db.update("UPDATE trip SET pair_id = NULL WHERE pair_id = ?", id);
        db.update("DELETE FROM trip WHERE id = ?", id);
        reload();
    }

    @Transactional
    public synchronized void moveTrip(String id, int by) {
        List<String> order = new ArrayList<>(trips().stream().map(Trip::id).toList());
        if (!move(order, id, by)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Die rit bestaat niet.");
        for (int i = 0; i < order.size(); i++) db.update("UPDATE trip SET sort_order = ? WHERE id = ?", i, order.get(i));
        reload();
    }

    // ── helpers ──

    private static boolean move(List<String> order, String key, int by) {
        int i = order.indexOf(key);
        if (i < 0) return false;
        int j = Math.max(0, Math.min(order.size() - 1, i + Integer.signum(by)));
        order.add(j, order.remove(i));
        return true;
    }

    private List<String> codes(List<String> given, String none) {
        List<String> out = new ArrayList<>(new LinkedHashSet<>(given == null ? List.of() : given.stream().filter(Objects::nonNull).toList()));
        if (out.isEmpty()) throw bad(none);
        for (String c : out) if (stopByCode(c) == null) throw bad("Onbekende halte: " + c);
        return out;
    }

    /** "Naar het Station" → "naar-het-station", with a number added when that id is taken. */
    private String freeId(String name) {
        String base = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        if (base.isEmpty()) base = "rit";
        if (base.length() > 32) base = base.substring(0, 32);
        String id = base;
        for (int n = 2; tripById(id) != null; n++) id = base + "-" + n;
        return id;
    }

    private static String text(String s, int max, String missing) {
        String t = s == null ? "" : s.strip();
        if (t.isEmpty()) throw bad(missing);
        if (t.length() > max) throw bad("Een naam is hoogstens " + max + " tekens.");
        return t;
    }

    private static ResponseStatusException bad(String why) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, why);
    }
}
