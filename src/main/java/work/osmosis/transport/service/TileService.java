package work.osmosis.transport.service;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/**
 * The street map's tiles, fetched from OpenStreetMap and kept on disk, as its tile usage policy asks: a
 * User-Agent naming the app, a few downloads at once, and every tile kept for the time OpenStreetMap
 * sends, 7 days at least. OpenStreetMap sees only this server, never the visitor.
 *
 * <p>Each tile is one file, and the file's modification time is when the tile goes out of date. After that
 * the old picture is still served while a new one is fetched, so an outage there does not empty the map.
 */
@Service
public class TileService {

    private static final Logger log = LoggerFactory.getLogger(TileService.class);

    private static final URI OPENSTREETMAP = URI.create("https://tile.openstreetmap.org/");
    private static final String USER_AGENT = "transport-board/1.0";

    /** The deepest zoom the map asks for (and the deepest OpenStreetMap draws). */
    static final int MAX_ZOOM = 19;
    static final int MAX_TILE_BYTES = 200 * 1024;
    private static final long MAX_TOTAL_BYTES = 100L * 1024 * 1024;
    /** What a file takes on disk is a multiple of this. */
    private static final long DISK_BLOCK = 4096;

    private static final int DOWNLOADS_AT_ONCE = 4;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(8);
    private static final Duration QUEUE_TIMEOUT = Duration.ofSeconds(10);

    private static final Duration KEEP_AT_LEAST = Duration.ofDays(7);
    private static final Duration KEEP_AT_MOST = Duration.ofDays(365);
    /** After a failed download, how long old tiles are served without trying to renew them. */
    private static final Duration RETRY_AFTER = Duration.ofMinutes(10);

    private static final Pattern MAX_AGE = Pattern.compile("(?:^|[\\s,])max-age=(\\d{1,9})", Pattern.CASE_INSENSITIVE);
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};

    /** A tile's picture; {@code old} when it is out of date. */
    public record Picture(byte[] png, boolean old) {}

    private record Tile(int z, int x, int y) {}

    private final URI upstream;
    private final Path dir;
    private final long maxTotalBytes;
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(CONNECT_TIMEOUT)
            .build();
    private final Semaphore slots = new Semaphore(DOWNLOADS_AT_ONCE, true);
    private final ConcurrentMap<Tile, CompletableFuture<byte[]>> downloads = new ConcurrentHashMap<>();
    private volatile Instant renewAfter = Instant.MIN;
    /** The size of the folder; -1 until it is first counted. Guarded by this. */
    private long total = -1;

    @Autowired
    public TileService(@Value("${transport.tiles.dir:data/tiles}") String dir) {
        this(OPENSTREETMAP, Path.of(dir), MAX_TOTAL_BYTES);
    }

    /** For tests: another server, and a smaller folder. */
    TileService(URI upstream, Path dir, long maxTotalBytes) {
        this.upstream = upstream;
        this.dir = dir;
        this.maxTotalBytes = maxTotalBytes;
    }

    @PreDestroy
    void close() {
        http.shutdownNow();
    }

    /** Whether the map has such a tile: zoom z is a square of 2^z by 2^z tiles. */
    public static boolean exists(int z, int x, int y) {
        return z >= 0 && z <= MAX_ZOOM && x >= 0 && y >= 0 && x < 1 << z && y < 1 << z;
    }

    /** The tile's picture, from disk or else from OpenStreetMap; {@code null} when neither has it. */
    public Picture get(int z, int x, int y) {
        if (!exists(z, x, y)) return null;
        Tile tile = new Tile(z, x, y);
        Picture kept = read(tile);
        if (kept != null && !kept.old()) return kept;
        if (kept != null) {
            if (Instant.now().isAfter(renewAfter)) download(tile);
            return kept;
        }
        byte[] png = download(tile).join();
        return png == null ? null : new Picture(png, false);
    }

    /** One download per tile at a time: whoever asks meanwhile gets the same one. Ends in null on failure. */
    private CompletableFuture<byte[]> download(Tile tile) {
        CompletableFuture<byte[]> mine = new CompletableFuture<>();
        CompletableFuture<byte[]> running = downloads.putIfAbsent(tile, mine);
        if (running != null) return running;
        Thread.ofVirtual().name("tile").start(() -> {
            byte[] png = null;
            try {
                png = fetchAndKeep(tile);
            } catch (Exception e) {
                // Without the tile's numbers: they say where the visitor is looking.
                log.warn("Could not fetch a map tile: {}", e.toString());
                renewAfter = Instant.now().plus(RETRY_AFTER);
            } finally {
                downloads.remove(tile, mine);
                mine.complete(png);
            }
        });
        return mine;
    }

    private byte[] fetchAndKeep(Tile tile) throws Exception {
        if (!slots.tryAcquire(QUEUE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
            throw new IOException("too many downloads are waiting");
        }
        try {
            // Another download may have brought it between the caller's look on disk and this one starting.
            Picture kept = read(tile);
            if (kept != null && !kept.old()) return kept.png();

            HttpResponse<byte[]> answer = send(tile);
            byte[] png = answer.body();
            String type = answer.headers().firstValue("Content-Type").orElse("");
            if (answer.statusCode() != 200) throw new IOException("status " + answer.statusCode());
            if (!type.split(";")[0].trim().equalsIgnoreCase("image/png") || !startsLikePng(png)) {
                throw new IOException("the answer is not a PNG picture");
            }
            try {
                keep(tile, png, Instant.now().plus(keepFor(answer)));
            } catch (IOException e) {
                log.warn("Could not keep a map tile on disk: {}", e.getClass().getSimpleName());
            }
            return png;
        } finally {
            slots.release();
        }
    }

    private HttpResponse<byte[]> send(Tile t) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(upstream.resolve(t.z() + "/" + t.x() + "/" + t.y() + ".png"))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "image/png")
                .timeout(DOWNLOAD_TIMEOUT)
                .build();
        var answer = http.sendAsync(request,
                HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MAX_TILE_BYTES));
        try {
            // The request's own timeout stops at the headers; this one covers a body that never ends too.
            return answer.get(DOWNLOAD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            answer.cancel(true);
            throw new IOException("no answer in time");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IOException io ? io : new IOException(e.getCause());
        }
    }

    private static Duration keepFor(HttpResponse<?> answer) {
        Matcher m = MAX_AGE.matcher(String.join(",", answer.headers().allValues("Cache-Control")));
        Duration sent = m.find() ? Duration.ofSeconds(Long.parseLong(m.group(1))) : Duration.ZERO;
        if (sent.compareTo(KEEP_AT_LEAST) < 0) return KEEP_AT_LEAST;
        return sent.compareTo(KEEP_AT_MOST) > 0 ? KEEP_AT_MOST : sent;
    }

    private static boolean startsLikePng(byte[] body) {
        return body.length > PNG.length && Arrays.equals(body, 0, PNG.length, PNG, 0, PNG.length);
    }

    // ---- the folder ----

    private Path file(Tile t) {
        return dir.resolve(t.z() + "-" + t.x() + "-" + t.y() + ".png");
    }

    private Picture read(Tile tile) {
        Path file = file(tile);
        try {
            boolean old = Files.getLastModifiedTime(file).toInstant().isBefore(Instant.now());
            return new Picture(Files.readAllBytes(file), old);
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException e) {
            log.warn("Could not read a kept map tile: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private void keep(Tile tile, byte[] png, Instant until) throws IOException {
        Files.createDirectories(dir);
        // Written whole under another name first, so nobody ever reads half a picture.
        Path tmp = Files.createTempFile(dir, "new", ".tmp");
        try {
            Files.write(tmp, png);
            Files.setLastModifiedTime(tmp, FileTime.from(until));
            Files.move(tmp, file(tile), ATOMIC_MOVE, REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
        makeRoom(png.length);
    }

    private record Kept(Path file, long bytes, FileTime until) {}

    /** Counts what was added; past the limit, deletes the tiles that go out of date first, down to 90%. */
    private synchronized void makeRoom(long added) throws IOException {
        if (total >= 0) {
            total += onDisk(added);
            if (total <= maxTotalBytes) return;
        }
        List<Kept> all = new ArrayList<>();
        long sum = 0;
        try (var files = Files.newDirectoryStream(dir)) {
            for (Path f : files) {
                try {
                    Kept k = new Kept(f, onDisk(Files.size(f)), Files.getLastModifiedTime(f));
                    all.add(k);
                    sum += k.bytes();
                } catch (NoSuchFileException e) {
                    // Renamed or deleted meanwhile.
                }
            }
        }
        if (sum > maxTotalBytes) {
            all.sort(Comparator.comparing(Kept::until));
            for (Kept k : all) {
                if (sum <= maxTotalBytes / 10 * 9) break;
                Files.deleteIfExists(k.file());
                sum -= k.bytes();
            }
        }
        total = sum;
    }

    private static long onDisk(long bytes) {
        return (bytes + DISK_BLOCK - 1) / DISK_BLOCK * DISK_BLOCK;
    }
}
