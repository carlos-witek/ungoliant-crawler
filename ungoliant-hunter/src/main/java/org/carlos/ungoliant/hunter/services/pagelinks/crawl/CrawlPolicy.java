package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import java.net.URI;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.carlos.ungoliant.hunter.HunterApplication;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Decides whether a URL may be fetched, enforcing the crawl limits: no URL
 * twice, a maximum depth, a maximum number of pages and (optionally) staying on
 * the seeds' hosts. Seeds (depth 0) define the allowed hosts. The visited set
 * lives in memory, so it is reset when ungoliant-hunter restarts.
 */
@RequiredArgsConstructor
@Component
@Profile("!" + HunterApplication.SEED_PROFILE)
public class CrawlPolicy {

    public enum Decision {
        ACCEPTED,
        ALREADY_SEEN,
        TOO_DEEP,
        PAGE_LIMIT_REACHED,
        OFF_DOMAIN
    }

    @Value("${hunter.max-depth}")
    private final int maxDepth;
    @Value("${hunter.max-pages}")
    private final int maxPages;
    @Value("${hunter.same-domain-only}")
    private final boolean sameDomainOnly;
    private final Set<URI> visited = new HashSet<>();
    private final Set<String> seedHosts = new HashSet<>();

    public synchronized Decision admit(final URI url, final int depth) {
        if (depth == 0) {
            seedHosts.add(url.getHost());
        }
        if (depth > maxDepth) {
            return Decision.TOO_DEEP;
        }
        if (sameDomainOnly && !seedHosts.contains(url.getHost())) {
            return Decision.OFF_DOMAIN;
        }
        if (visited.contains(url)) {
            return Decision.ALREADY_SEEN;
        }
        if (visited.size() >= maxPages) {
            return Decision.PAGE_LIMIT_REACHED;
        }
        visited.add(url);
        return Decision.ACCEPTED;
    }
}
