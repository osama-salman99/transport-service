package work.osmosis.transport.service;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * An optional hand-drawn map for the home screen, kept in the database: where each stop sits on a
 * schematic, the stretches each line runs along, where its number goes, and landmarks such as a lake.
 * Without one, the page draws the map from the stops' real positions. Its shape is described in
 * {@code docs/map-drawing.md}; the page reads it as it is, so only its size and outline are checked here.
 */
@Service
public class MapDrawingStore {

    private static final int MAX_BYTES = 64 * 1024;

    private final JdbcTemplate db;
    private final ObjectMapper json = new ObjectMapper();
    private volatile String cached;
    private volatile boolean loaded;

    public MapDrawingStore(JdbcTemplate db) {
        this.db = db;
    }

    /** The drawing as JSON text, or null when there is none. */
    public String get() {
        if (!loaded) {
            List<String> rows = db.queryForList("SELECT body FROM map_drawing WHERE id = 1", String.class);
            cached = rows.isEmpty() ? null : rows.get(0);
            loaded = true;
        }
        return cached;
    }

    /** Stores a new drawing, refusing anything that isn't one. */
    public synchronized void save(String body) {
        if (body == null || body.length() > MAX_BYTES) throw refuse("The drawing is empty or larger than 64 KB.");
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (RuntimeException e) {
            throw refuse("The drawing is not valid JSON.");
        }
        if (root == null || !root.isObject() || !root.path("stations").isArray() || !root.path("routes").isArray()) {
            throw refuse("A drawing needs a list of stations and a list of routes.");
        }
        String clean = json.writeValueAsString(root);
        if (db.update("UPDATE map_drawing SET body = ? WHERE id = 1", clean) == 0) {
            db.update("INSERT INTO map_drawing (id, body) VALUES (1, ?)", clean);
        }
        cached = clean;
        loaded = true;
    }

    /** Back to the map drawn from the stops' positions. */
    public synchronized void clear() {
        db.update("DELETE FROM map_drawing WHERE id = 1");
        cached = null;
        loaded = true;
    }

    private static ResponseStatusException refuse(String why) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, why);
    }
}
