package org.carlos.ungoliant.digester.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * ungoliant-digester settings. Defaults live in {@code application.yml}.
 *
 * @param maxConcurrentPages the number of workers, i.e. pages processed at once
 */
@ConfigurationProperties("digester")
public record DigesterProperties(
    int maxConcurrentPages,
    Queues queues
) {

    public record Queues(
        Pages pages,
        String pageLinks,
        String failedParses
    ) {}

    public record Pages(
        String name,
        int waitSeconds
    ) {}
}
