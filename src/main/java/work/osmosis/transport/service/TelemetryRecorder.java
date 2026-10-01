package work.osmosis.transport.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import work.osmosis.transport.model.VehicleInfo;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPOutputStream;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

/**
 * Records the raw material for a future ETA model: the live position of every tracked bus, and
 * the schedule + delay showing on each stop's panel, both sampled over time. From these two
 * append-only streams an offline job can reconstruct, for any (journey, stop), the actual arrival
 * time and the features leading up to it — with no historical archive to license.
 *
 * <p>Written as daily JSONL under {@code transport.recording.dir} (a dir that survives deploys),
 * old days gzipped and pruned. Everything here is best-effort: a failed sample must never disturb
 * the board, which is the product.
 */
@Service
public class TelemetryRecorder {

    private static final Logger log = LoggerFactory.getLogger(TelemetryRecorder.class);
    private static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneId.of("Europe/Amsterdam"));

    private final GtfsRtService gtfs;
    // Fetch-time of the last vehicle snapshot we recorded — so recordPositions skips a snapshot
    // that hasn't changed since (served stale during a GTFS-RT backoff).
    private long lastPosFetchAt = -1;
    private final OvapiService ovapi;
    private final ObjectMapper mapper = new ObjectMapper();

    private final boolean enabled;
    private final Path dir;
    private final int retentionDays;

    public TelemetryRecorder(GtfsRtService gtfs, OvapiService ovapi,
                             @Value("${transport.recording.enabled:true}") boolean enabled,
                             @Value("${transport.recording.dir:data}") String dir,
                             @Value("${transport.recording.retention-days:60}") int retentionDays) {
        this.gtfs = gtfs;
        this.ovapi = ovapi;
        this.enabled = enabled;
        this.dir = Path.of(dir);
        this.retentionDays = retentionDays;
    }

    private record PosRow(long t, String trip, String line, double lat, double lon, float brg, float spd) {}
    private record BoardRow(long t, String stop, String trip, String jdate, String line,
                            String dest, String sched, String exp, int delay) {}

    /** Live positions: the model input — where each bus actually is, moment to moment. */
    @Scheduled(initialDelay = 10_000, fixedDelayString = "${transport.recording.position-interval-ms:15000}")
    public void recordPositions() {
        if (!enabled) return;
        List<VehicleInfo> vehicles = gtfs.getTrackedVehicles();
        if (vehicles.isEmpty()) return;
        // Skip an unchanged snapshot: during a 429 backoff getTrackedVehicles serves the last-good
        // snapshot for up to 45s, and appending it again under a fresh timestamp fabricates
        // "movement" (a sub-agent measured ~76% byte-identical consecutive rows in the live
        // recording). Only record when the underlying fetch actually advanced.
        long fetchAt = gtfs.lastFetchAt();
        if (fetchAt == lastPosFetchAt) return;
        lastPosFetchAt = fetchAt;
        long t = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        for (VehicleInfo v : vehicles) {
            appendJson(sb, new PosRow(t, v.tripId(), v.lineNumber(),
                    v.latitude(), v.longitude(), v.bearing(), v.speed()));
        }
        append("positions", sb);
    }

    /** Schedule + live delay per journey per stop: the baseline, and the arrival ground truth. */
    @Scheduled(initialDelay = 20_000, fixedDelayString = "${transport.recording.board-interval-ms:60000}")
    public void recordBoard() {
        if (!enabled) return;
        List<OvapiService.PanelSnapshot> panels = ovapi.snapshotPanels();
        if (panels.isEmpty()) return;
        long t = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        for (OvapiService.PanelSnapshot p : panels) {
            appendJson(sb, new BoardRow(t, p.stopCode(), p.journeyId(), p.journeyDate(),
                    p.lineNumber(), p.destination(), p.scheduledTime(), p.expectedTime(), p.delayMinutes()));
        }
        append("board", sb);
    }

    /** Gzip finished days and drop anything past the retention window. */
    @Scheduled(initialDelay = 120_000, fixedDelay = 6 * 3_600_000L)
    public void compact() {
        if (!enabled || !Files.isDirectory(dir)) return;
        String today = DAY.format(Instant.now());
        long cutoff = System.currentTimeMillis() - retentionDays * 86_400_000L;
        try (var files = Files.list(dir)) {
            files.forEach(p -> {
                String n = p.getFileName().toString();
                try {
                    if (n.endsWith(".jsonl") && !n.contains(today)) gzip(p);
                    else if (n.endsWith(".gz") && Files.getLastModifiedTime(p).toMillis() < cutoff) Files.delete(p);
                } catch (IOException e) { log.warn("compact {} failed: {}", n, e.getMessage()); }
            });
        } catch (IOException e) {
            log.warn("recording compaction failed: {}", e.getMessage());
        }
    }

    /**
     * A cheap summary of what's been recorded so far — day coverage, file counts, bytes, and the
     * current day's row counts. Public and un-walled like the rest of the board, so an external
     * check (e.g. a scheduled reminder that can't reach the VPS) can report real progress toward
     * having enough data to train the ETA model. Only the current day's file is line-counted;
     * gzipped days report bytes only.
     */
    public Map<String, Object> stats() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", enabled);
        out.put("dir", dir.toString());

        List<Path> all = List.of();
        if (Files.isDirectory(dir)) {
            try (var s = Files.list(dir)) {
                all = s.toList();
            } catch (IOException e) {
                log.warn("recording stats list failed: {}", e.getMessage());
            }
        }
        out.put("positions", streamStats(all, "positions"));
        out.put("board", streamStats(all, "board"));

        List<String> days = all.stream()
                .map(this::dayOf).filter(Objects::nonNull)
                .distinct().sorted().toList();
        out.put("days", days.size());
        out.put("firstDay", days.isEmpty() ? null : days.get(0));
        out.put("lastDay", days.isEmpty() ? null : days.get(days.size() - 1));
        return out;
    }

    private Map<String, Object> streamStats(List<Path> all, String prefix) {
        List<Path> files = all.stream()
                .filter(p -> p.getFileName().toString().startsWith(prefix + "-"))
                .sorted().toList();
        long bytes = 0;
        for (Path p : files) {
            try { bytes += Files.size(p); } catch (IOException ignored) { /* skip */ }
        }
        Path latest = files.isEmpty() ? null : files.get(files.size() - 1);
        Integer latestRows = null;
        if (latest != null && latest.getFileName().toString().endsWith(".jsonl")) {
            try (var lines = Files.lines(latest)) {
                latestRows = (int) lines.count();
            } catch (IOException ignored) { /* leave null */ }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("files", files.size());
        m.put("bytes", bytes);
        m.put("latestFile", latest == null ? null : latest.getFileName().toString());
        m.put("latestRows", latestRows);
        return m;
    }

    private static final java.util.regex.Pattern DAY_IN_NAME =
            java.util.regex.Pattern.compile("-(\\d{8})\\.");

    private String dayOf(Path p) {
        var m = DAY_IN_NAME.matcher(p.getFileName().toString());
        return m.find() ? m.group(1) : null;
    }

    private void appendJson(StringBuilder sb, Object row) {
        try {
            sb.append(mapper.writeValueAsString(row)).append('\n');
        } catch (Exception e) { /* skip a single bad row */ }
    }

    private synchronized void append(String prefix, StringBuilder content) {
        if (content.length() == 0) return;
        try {
            Files.createDirectories(dir);
            Path f = dir.resolve(prefix + "-" + DAY.format(Instant.now()) + ".jsonl");
            Files.writeString(f, content, CREATE, APPEND);
        } catch (IOException e) {
            log.warn("recording {} failed: {}", prefix, e.getMessage());
        }
    }

    private void gzip(Path src) throws IOException {
        Path gz = src.resolveSibling(src.getFileName() + ".gz");
        Path tmp = src.resolveSibling(src.getFileName() + ".gz.tmp");
        // Gzip to a temp file (default open-options truncate it) then atomically move it into
        // place, so a crash mid-gzip can't leave a half-written .gz — nor, as the old
        // no-TRUNCATE CREATE did, corrupt an existing .gz by overlaying a shorter output onto
        // its older trailing bytes.
        try (var in = Files.newInputStream(src);
             OutputStream out = new GZIPOutputStream(Files.newOutputStream(tmp))) {
            in.transferTo(out);
        }
        try {
            Files.move(tmp, gz, ATOMIC_MOVE, REPLACE_EXISTING);
        } catch (IOException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
        Files.delete(src);
        log.info("recording: gzipped {} -> {}", src.getFileName(), gz.getFileName());
    }
}
