package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.carlos.ungoliant.hunter.aws.CrawlStateDDB;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HostThrottleTest {

    private static final Duration INTERVAL = Duration.ofMillis(500);

    private final CrawlStateDDB state = mock(CrawlStateDDB.class);

    @BeforeEach
    void everyStartIsFree() {
        when(state.reserveStart(any(), any())).thenReturn(Duration.ZERO);
    }

    @Test
    void limitsConcurrentCallsPerHost() throws Exception {
        final var throttle = new HostThrottle(2, INTERVAL, state);
        final var inFlight = new AtomicInteger();
        final var maxSeen = new AtomicInteger();

        runConcurrently(8, () -> throttle.call("example.com", () -> {
            maxSeen.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            Thread.sleep(50);
            inFlight.decrementAndGet();
            return null;
        }));

        assertThat(maxSeen.get()).isEqualTo(2);
    }

    @Test
    void waitsForTheStartReservedAcrossInstances() throws Exception {
        when(state.reserveStart("example.com", INTERVAL)).thenReturn(Duration.ofMillis(200));
        final var throttle = new HostThrottle(2, INTERVAL, state);
        final long started = System.nanoTime();

        throttle.call("example.com", () -> null);

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isGreaterThanOrEqualTo(Duration.ofMillis(190));
        verify(state).reserveStart("example.com", INTERVAL);
    }

    @Test
    void aBusyHostDoesNotBlockAnother() throws Exception {
        final var throttle = new HostThrottle(1, INTERVAL, state);
        final var busy = new CountDownLatch(1);
        final var release = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            final Future<?> first = executor.submit(() -> throttle.call("a.example", () -> {
                busy.countDown();
                return release.await(5, TimeUnit.SECONDS);
            }));
            assertThat(busy.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(throttle.call("b.example", () -> "done")).isEqualTo("done");

            release.countDown();
            first.get();
        }
    }

    @Test
    void freesTheSlotWhenNoStartCanBeReserved() throws Exception {
        when(state.reserveStart(any(), any()))
            .thenThrow(new CrawlStateDDB.UnavailableException("down"))
            .thenReturn(Duration.ZERO);
        final var throttle = new HostThrottle(1, INTERVAL, state);

        assertThatThrownBy(() -> throttle.call("example.com", () -> null))
            .isInstanceOf(CrawlStateDDB.UnavailableException.class);

        assertThat(throttle.call("example.com", () -> "done")).isEqualTo("done");
    }

    private static void runConcurrently(final int tasks, final Callable<?> task) throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            final List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < tasks; i++) {
                futures.add(executor.submit(task));
            }
            for (final Future<?> future : futures) {
                future.get();
            }
        }
    }
}
