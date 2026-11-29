package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.carlos.ungoliant.hunter.HunterApplication;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Politeness per host: at most {@code maxConcurrent} calls to one host at a
 * time, and request starts to the same host spaced at least {@code minInterval}
 * apart. Callers block (cheaply, on virtual threads) until allowed to proceed.
 */
@Component
@Profile("!" + HunterApplication.SEED_PROFILE)
public class HostThrottle {

    private final int maxConcurrent;
    private final long minIntervalNanos;
    private final ConcurrentMap<String, HostSlot> hosts = new ConcurrentHashMap<>();

    public HostThrottle(
        @Value("${hunter.max-concurrent-per-host}") final int maxConcurrent,
        @Value("${hunter.min-interval-per-host}") final Duration minInterval
    ) {
        this.maxConcurrent = maxConcurrent;
        this.minIntervalNanos = minInterval.toNanos();
    }

    public <T> T call(final String host, final Callable<T> work) throws Exception {
        final HostSlot slot = hosts.computeIfAbsent(host, h -> new HostSlot(new Semaphore(maxConcurrent, true)));
        slot.permits.acquire();
        try {
            slot.waitForTurn(minIntervalNanos);
            return work.call();
        } finally {
            slot.permits.release();
        }
    }

    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    private static final class HostSlot {

        private final Semaphore permits;
        private long nextStartNanos = System.nanoTime();

        /** Reserves the next start slot for this host and sleeps until it arrives. */
        private void waitForTurn(final long intervalNanos) throws InterruptedException {
            final long waitNanos;
            synchronized (this) {
                final long now = System.nanoTime();
                final long start = Math.max(now, nextStartNanos);
                nextStartNanos = start + intervalNanos;
                waitNanos = start - now;
            }
            if (waitNanos > 0) {
                TimeUnit.NANOSECONDS.sleep(waitNanos);
            }
        }
    }
}
