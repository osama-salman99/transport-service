package work.osmosis.transport.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import work.osmosis.transport.config.TransportProperties;

/**
 * The single-flight guard in {@link JourneyRouteService#stopSequence} (and its twin in
 * {@code OvapiService.panel}) hands one shared {@code CompletableFuture} to every concurrent
 * caller for the same journey. The initiator MUST complete that future however its fetch exits —
 * including on a non-{@code RuntimeException} {@code Throwable} (an {@code Error} such as an OOM
 * mid-fetch, which is a live possibility on the memory-tight server). The original code only
 * completed it in a {@code catch (RuntimeException)}, so an {@code Error} removed the in-flight
 * entry (in {@code finally}) without ever completing the future — leaving every joiner parked in
 * {@code existing.join()} forever. This pins the fix.
 */
class JourneyRouteServiceSingleFlightTest {

    @Test
    @Timeout(15)
    void joinerDoesNotHangWhenTheFetchThrowsAnError() throws Exception {
        CountDownLatch inFetch = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        JourneyRouteService svc = new JourneyRouteService(new TransportProperties()) {
            @Override
            protected FetchResult fetch(String journeyId, String journeyDate) {
                inFetch.countDown();               // our future is now registered in `inflight`
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new OutOfMemoryError("simulated OOM mid-fetch");  // an Error, not a RuntimeException
            }
        };

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Initiator: registers the in-flight future, then throws an Error out of the fetch.
            Future<?> initiator = pool.submit(() -> {
                try {
                    svc.stopSequence("J1", "2026-08-01");
                } catch (Throwable expected) {
                    // the Error propagates to *this* caller — that is fine and unchanged
                }
            });
            // Once the fetch has started, the future is in `inflight`, so the joiner below is
            // guaranteed to find it and await it (no timing race).
            if (!inFetch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("initiator never entered fetch()");
            }

            // Joiner: finds the initiator's future and blocks in existing.join().
            Future<List<String>> joiner = pool.submit(() -> svc.stopSequence("J1", "2026-08-01"));

            release.countDown();  // let the initiator throw the Error

            // With the fix the future is completed (empty) whether the joiner reaches join()
            // before or after the throw, so this returns quickly. Without the fix the future is
            // never completed and this get() blocks until the @Timeout fails the test.
            List<String> joinerResult = joiner.get(10, TimeUnit.SECONDS);
            assertEquals(List.of(), joinerResult, "a joiner of a failed fetch gets an empty result, not a hang");

            initiator.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }
}
