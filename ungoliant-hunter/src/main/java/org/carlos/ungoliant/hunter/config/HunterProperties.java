package org.carlos.ungoliant.hunter.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * ungoliant-hunter settings. Defaults live in {@code application.yml}.
 *
 * @param maxDepth             how many links away from a seed ungoliant-hunter
 *                             will go (0 = seeds only)
 * @param maxPages             cap on pages fetched per run
 * @param sameDomainOnly       only follow links to the hosts of the seed URLs
 * @param maxConcurrentFetches global cap on fetches in flight
 * @param maxConcurrentPerHost cap on fetches in flight to a single host
 * @param minIntervalPerHost   minimum gap between request starts to the same
 *                             host
 */
@ConfigurationProperties("hunter")
public record HunterProperties(
    int maxDepth,
    int maxPages,
    boolean sameDomainOnly,
    int maxConcurrentFetches,
    int maxConcurrentPerHost,
    Duration minIntervalPerHost,
    Duration connectTimeout,
    Duration requestTimeout,
    String userAgent,
    Queues queues
) {
    public record Queues(
        String pages,
        PageLinks pageLinks,
        String failedFetches
    ) {}

    public record PageLinks(
        String name,
        int waitSeconds
    ) {}
}
