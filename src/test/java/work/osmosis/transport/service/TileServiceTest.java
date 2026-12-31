package work.osmosis.transport.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The tiles, against a stand-in for OpenStreetMap's server. */
class TileServiceTest {

    private static final byte[] HEAD = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};

    @TempDir
    Path dir;

    private HttpServer server;
    private TileService tiles;
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private final List<String> agents = new CopyOnWriteArrayList<>();
    private volatile Answer answer = ex -> send(ex, 200, "image/png", png(1, 100));

    private interface Answer {
        void to(HttpExchange ex) throws Exception;
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", ex -> {
            asked.add(ex.getRequestURI().getPath());
            agents.add(ex.getRequestHeaders().getFirst("User-Agent"));
            try (ex) {
                answer.to(ex);
            } catch (Exception e) {
                // The app hung up.
            }
        });
        server.start();
        tiles = service(100 << 20);
    }

    @AfterEach
    void stop() {
        tiles.close();
        server.stop(0);
    }

    private TileService service(long maxTotalBytes) {
        return new TileService(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"), dir, maxTotalBytes);
    }

    private static byte[] png(int fill, int size) {
        byte[] b = new byte[size];
        java.util.Arrays.fill(b, (byte) fill);
        System.arraycopy(HEAD, 0, b, 0, HEAD.length);
        return b;
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, body.length);
        ex.getResponseBody().write(body);
    }

    private Path file(String name) {
        return dir.resolve(name);
    }

    private void keepOld(String name, byte[] png) throws IOException {
        Files.write(file(name), png);
        Files.setLastModifiedTime(file(name), FileTime.from(Instant.now().minusSeconds(60)));
    }

    private Duration keptFor(String name) throws IOException {
        return Duration.between(Instant.now(), Files.getLastModifiedTime(file(name)).toInstant());
    }

    @Test
    void onlyTilesOfTheMapExist() {
        assertThat(TileService.exists(0, 0, 0)).isTrue();
        assertThat(TileService.exists(19, (1 << 19) - 1, (1 << 19) - 1)).isTrue();
        assertThat(TileService.exists(20, 0, 0)).isFalse();
        assertThat(TileService.exists(-1, 0, 0)).isFalse();
        assertThat(TileService.exists(3, 8, 0)).isFalse();
        assertThat(TileService.exists(3, 0, 8)).isFalse();
        assertThat(TileService.exists(3, -1, 0)).isFalse();
        assertThat(tiles.get(3, 8, 0)).isNull();
        assertThat(asked).isEmpty();
    }

    @Test
    void aTileIsDownloadedOnceAndThenComesFromDisk() throws IOException {
        assertThat(tiles.get(5, 3, 4).png()).isEqualTo(png(1, 100));
        TileService.Picture again = tiles.get(5, 3, 4);
        assertThat(again.png()).isEqualTo(png(1, 100));
        assertThat(again.old()).isFalse();
        assertThat(asked).containsExactly("/5/3/4.png");
        assertThat(agents).containsExactly("transport-board/1.0");
        try (var files = Files.list(dir)) {
            assertThat(files).containsExactly(file("5-3-4.png"));
        }
    }

    @Test
    void twoRequestsForOneMissingTileCauseOneDownload() throws Exception {
        CountDownLatch arrived = new CountDownLatch(1), go = new CountDownLatch(1);
        answer = ex -> {
            arrived.countDown();
            go.await(5, TimeUnit.SECONDS);
            send(ex, 200, "image/png", png(1, 100));
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = CompletableFuture.supplyAsync(() -> tiles.get(5, 3, 4), pool);
            assertThat(arrived.await(5, TimeUnit.SECONDS)).isTrue();
            var second = CompletableFuture.supplyAsync(() -> tiles.get(5, 3, 4), pool);
            go.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).png()).isEqualTo(png(1, 100));
            assertThat(second.get(5, TimeUnit.SECONDS).png()).isEqualTo(png(1, 100));
        }
        assertThat(asked).hasSize(1);
    }

    @Test
    void onlyAFewDownloadsRunAtOnce() throws Exception {
        AtomicInteger now = new AtomicInteger(), most = new AtomicInteger();
        CountDownLatch four = new CountDownLatch(4);
        answer = ex -> {
            most.accumulateAndGet(now.incrementAndGet(), Math::max);
            four.countDown();
            four.await(5, TimeUnit.SECONDS);
            now.decrementAndGet();
            send(ex, 200, "image/png", png(1, 100));
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<TileService.Picture>> all = new ArrayList<>();
            for (int x = 0; x < 12; x++) {
                int col = x;
                all.add(CompletableFuture.supplyAsync(() -> tiles.get(5, col, 0), pool));
            }
            for (var one : all) assertThat(one.get(10, TimeUnit.SECONDS)).isNotNull();
        }
        assertThat(asked).hasSize(12);
        assertThat(most).hasValue(4);
    }

    @Test
    void anOldTileIsServedWhenTheServerIsDown() throws IOException {
        keepOld("5-3-4.png", png(7, 100));
        server.stop(0);
        for (int i = 0; i < 2; i++) {
            TileService.Picture picture = tiles.get(5, 3, 4);
            assertThat(picture.png()).isEqualTo(png(7, 100));
            assertThat(picture.old()).isTrue();
        }
        assertThat(tiles.get(5, 3, 5)).as("never seen before").isNull();
        assertThat(tiles.get(5, 3, 4).png()).isEqualTo(png(7, 100));
    }

    @Test
    void anOldTileIsRenewedBehindTheScenes() throws Exception {
        keepOld("5-3-4.png", png(7, 100));
        assertThat(tiles.get(5, 3, 4).png()).isEqualTo(png(7, 100));
        for (long end = System.nanoTime() + 5_000_000_000L; tiles.get(5, 3, 4).old() && System.nanoTime() < end; ) Thread.sleep(10);
        assertThat(tiles.get(5, 3, 4).png()).isEqualTo(png(1, 100));
        assertThat(asked).hasSize(1);
    }

    @Test
    void aTileIsKeptAsLongAsTheServerSaysAndAWeekAtLeast() throws IOException {
        answer = ex -> {
            ex.getResponseHeaders().set("Cache-Control", "public, max-age=2592000");
            send(ex, 200, "image/png", png(1, 100));
        };
        tiles.get(5, 0, 0);
        assertThat(keptFor("5-0-0.png")).isBetween(Duration.ofDays(29), Duration.ofDays(30));
        answer = ex -> {
            ex.getResponseHeaders().set("Cache-Control", "s-maxage=2592000, max-age=60");
            send(ex, 200, "image/png", png(1, 100));
        };
        tiles.get(5, 0, 1);
        assertThat(keptFor("5-0-1.png")).isBetween(Duration.ofDays(6), Duration.ofDays(7));
    }

    @Test
    void aRedirectIsNotFollowed() {
        answer = ex -> {
            if (ex.getRequestURI().getPath().equals("/elsewhere.png")) {
                send(ex, 200, "image/png", png(1, 100));
            } else {
                ex.getResponseHeaders().set("Location", "/elsewhere.png");
                ex.sendResponseHeaders(302, -1);
            }
        };
        assertThat(tiles.get(5, 3, 4)).isNull();
        assertThat(asked).containsExactly("/5/3/4.png");
        assertThat(dir).isEmptyDirectory();
    }

    @Test
    void anythingButAPngIsRefused() {
        answer = ex -> send(ex, 200, "text/html", png(1, 100));
        assertThat(tiles.get(5, 3, 4)).isNull();
        answer = ex -> send(ex, 200, "image/png", "<html>sorry</html>".getBytes());
        assertThat(tiles.get(5, 3, 4)).isNull();
        answer = ex -> send(ex, 404, "image/png", png(1, 100));
        assertThat(tiles.get(5, 3, 4)).isNull();
        assertThat(asked).hasSize(3);
        assertThat(dir).isEmptyDirectory();
    }

    @Test
    void aTooLargeAnswerIsRefused() {
        answer = ex -> send(ex, 200, "image/png", png(1, TileService.MAX_TILE_BYTES + 1));
        assertThat(tiles.get(5, 3, 4)).isNull();
        answer = ex -> send(ex, 200, "image/png", png(1, TileService.MAX_TILE_BYTES));
        assertThat(tiles.get(5, 3, 4).png()).hasSize(TileService.MAX_TILE_BYTES);
    }

    @Test
    void theFolderStaysUnderItsLimitOldestOutFirst() throws IOException {
        tiles.close();
        tiles = service(10 * 4096);
        keepOld("9-0-0.png", png(7, 100));
        for (int x = 0; x < 10; x++) tiles.get(5, x, 0);
        assertThat(file("9-0-0.png")).doesNotExist();
        assertThat(file("5-9-0.png")).exists();
        for (int x = 10; x < 25; x++) tiles.get(5, x, 0);
        assertThat(file("5-0-0.png")).doesNotExist();
        assertThat(file("5-24-0.png")).exists();
        try (var files = Files.list(dir)) {
            assertThat(files.count()).isBetween(8L, 10L);
        }
    }
}
