package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import lombok.RequiredArgsConstructor;
import org.carlos.ungoliant.hunter.HunterApplication;
import org.carlos.ungoliant.hunter.aws.CrawlStateDDB;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Politeness per host. Request starts to the same host are spaced at least
 * {@code minInterval} apart across all instances, using {@link CrawlStateDDB}.
 * Each instance also makes at most {@code maxConcurrent} calls to one host at a
 * time. Callers block until allowed to proceed.
 */
@RequiredArgsConstructor
@Component
@Profile("!" + HunterApplication.SEED_PROFILE)
public class HostThrottle {

    @Value("${hunter.max-concurrent-per-host}")
    private final int maxConcurrent;
    @Value("${hunter.min-interval-per-host}")
    private final Duration minInterval;
    private final CrawlStateDDB state;
    private final ConcurrentMap<String, Semaphore> hosts = new ConcurrentHashMap<>();

    public <T> T call(final String host, final Callable<T> work) throws Exception {
        final Semaphore permits = hosts.computeIfAbsent(host, h -> new Semaphore(maxConcurrent, true));
        permits.acquire();
        try {
            Thread.sleep(state.reserveStart(host, minInterval));
            return work.call();
        } finally {
            permits.release();
        }
    }
}
