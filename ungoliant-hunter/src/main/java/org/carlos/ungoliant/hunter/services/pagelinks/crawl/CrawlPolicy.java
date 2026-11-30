package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.carlos.ungoliant.hunter.HunterApplication;
import org.carlos.ungoliant.hunter.aws.CrawlStateDDB;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Decides whether a URL may be fetched, enforcing the crawl limits: no URL
 * twice, a maximum depth, a maximum number of pages and (optionally) staying on
 * the seeds' hosts. Seeds (depth 0) define the allowed hosts. What has been
 * visited is kept in {@link CrawlStateDDB}, so the limits hold across all
 * instances and restarts.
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
    private final CrawlStateDDB state;

    /**
     * @param claimant identifies the message asking, so that the same message,
     *                 delivered again, is accepted again
     */
    public Decision admit(final URI url, final int depth, final String claimant) {
        if (depth == 0) {
            state.addSeedHost(url.getHost());
        }
        if (depth > maxDepth) {
            return Decision.TOO_DEEP;
        }
        if (sameDomainOnly && !state.isSeedHost(url.getHost())) {
            return Decision.OFF_DOMAIN;
        }
        return switch (state.claim(url, claimant, maxPages)) {
            case CLAIMED -> Decision.ACCEPTED;
            case ALREADY_SEEN -> Decision.ALREADY_SEEN;
            case PAGE_LIMIT_REACHED -> Decision.PAGE_LIMIT_REACHED;
        };
    }
}
