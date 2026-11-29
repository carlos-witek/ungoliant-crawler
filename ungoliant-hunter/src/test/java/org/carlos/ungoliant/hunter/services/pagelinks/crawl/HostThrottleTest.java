package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class HostThrottleTest {

    @Test
    void limitsConcurrentCallsPerHost() throws Exception {
        final var throttle = new HostThrottle(2, Duration.ZERO);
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
    void spacesRequestStartsToTheSameHost() throws Exception {
        final var throttle = new HostThrottle(10, Duration.ofMillis(100));
        final List<Long> starts = new ArrayList<>();

        runConcurrently(3, () -> throttle.call("example.com", () -> {
            synchronized (starts) {
                starts.add(System.nanoTime());
            }
            return null;
        }));

        starts.sort(null);
        assertThat(Duration.ofNanos(starts.get(2) - starts.get(0))).isGreaterThanOrEqualTo(Duration.ofMillis(190));
    }

    @Test
    void differentHostsDoNotWaitForEachOther() throws Exception {
        final var throttle = new HostThrottle(1, Duration.ofSeconds(5));
        final long started = System.nanoTime();

        throttle.call("a.example", () -> null);
        throttle.call("b.example", () -> null);

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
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
