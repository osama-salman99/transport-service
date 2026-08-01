package work.osmosis.transport.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.test.util.ReflectionTestUtils;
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
 *
 * <p>Deterministic by construction: rather than race a second thread into {@code existing.join()},
 * it holds the initiator blocked inside the fetch, reaches in and grabs the exact future a joiner
 * would await, then releases the initiator to throw and asserts that future gets completed. With
 * the bug present the future is never completed and {@code future.get(...)} times out.
 */
class JourneyRouteServiceSingleFlightTest {

    @Test
    @Timeout(15)
    void inFlightFutureIsCompletedWhenTheFetchThrowsAnError() throws Exception {
        CountDownLatch inFetch = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        JourneyRouteService svc = new JourneyRouteService(new TransportProperties()) {
            @Override
            protected FetchResult fetch(String journeyId, String journeyDate) {
                inFetch.countDown();                  // our future is now registered in `inflight`
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new OutOfMemoryError("simulated OOM mid-fetch");  // an Error, not a RuntimeException
            }
        };

        Thread initiator = new Thread(() -> {
            try {
                svc.stopSequence("J1", "2026-08-01");
            } catch (Throwable expected) {
                // the Error propagates to *this* caller — that is fine and unchanged
            }
        }, "sf-initiator");
        initiator.start();

        assertTrue(inFetch.await(10, TimeUnit.SECONDS), "initiator should have entered fetch()");

        // While the initiator is blocked in the fetch, its future is still registered — grab the
        // exact instance a concurrent caller would await via existing.join(). Key = date\tid.
        @SuppressWarnings("unchecked")
        Map<String, CompletableFuture<List<String>>> inflight =
                (Map<String, CompletableFuture<List<String>>>) ReflectionTestUtils.getField(svc, "inflight");
        assertNotNull(inflight);
        CompletableFuture<List<String>> shared = inflight.get("2026-08-01\tJ1");
        assertNotNull(shared, "the initiator should have registered an in-flight future");
        assertFalse(shared.isDone(), "the future is not completed while the fetch is still running");

        release.countDown();  // let the initiator throw the Error out of the fetch

        // A joiner would call shared.join(); it must return (empty) rather than block forever.
        // Without the fix the future is never completed and this get() times out -> the bug.
        List<String> joined = shared.get(10, TimeUnit.SECONDS);
        assertEquals(List.of(), joined, "a joiner of a failed fetch gets an empty result, not a hang");

        initiator.join(10_000);
    }
}
