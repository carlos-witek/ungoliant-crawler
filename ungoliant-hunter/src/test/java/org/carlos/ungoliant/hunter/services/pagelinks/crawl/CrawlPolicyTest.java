package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.carlos.ungoliant.hunter.services.pagelinks.crawl.CrawlPolicy.Decision.ACCEPTED;
import static org.carlos.ungoliant.hunter.services.pagelinks.crawl.CrawlPolicy.Decision.ALREADY_SEEN;
import static org.carlos.ungoliant.hunter.services.pagelinks.crawl.CrawlPolicy.Decision.OFF_DOMAIN;
import static org.carlos.ungoliant.hunter.services.pagelinks.crawl.CrawlPolicy.Decision.PAGE_LIMIT_REACHED;
import static org.carlos.ungoliant.hunter.services.pagelinks.crawl.CrawlPolicy.Decision.TOO_DEEP;

import java.net.URI;
import org.junit.jupiter.api.Test;

class CrawlPolicyTest {

    private static final URI SEED = URI.create("https://example.com/");

    @Test
    void acceptsEachUrlOnlyOnce() {
        final var policy = new CrawlPolicy(1, 100, false);

        assertThat(policy.admit(SEED, 0)).isEqualTo(ACCEPTED);
        assertThat(policy.admit(SEED, 1)).isEqualTo(ALREADY_SEEN);
    }

    @Test
    void rejectsLinksBeyondMaxDepth() {
        final var policy = new CrawlPolicy(1, 100, false);

        assertThat(policy.admit(URI.create("https://example.com/a"), 1)).isEqualTo(ACCEPTED);
        assertThat(policy.admit(URI.create("https://example.com/b"), 2)).isEqualTo(TOO_DEEP);
    }

    @Test
    void stopsAtMaxPages() {
        final var policy = new CrawlPolicy(5, 2, false);

        assertThat(policy.admit(URI.create("https://example.com/1"), 0)).isEqualTo(ACCEPTED);
        assertThat(policy.admit(URI.create("https://example.com/2"), 0)).isEqualTo(ACCEPTED);
        assertThat(policy.admit(URI.create("https://example.com/3"), 0)).isEqualTo(PAGE_LIMIT_REACHED);
    }

    @Test
    void sameDomainOnlyKeepsToSeedHosts() {
        final var policy = new CrawlPolicy(5, 100, true);
        policy.admit(SEED, 0);

        assertThat(policy.admit(URI.create("https://example.com/about"), 1)).isEqualTo(ACCEPTED);
        assertThat(policy.admit(URI.create("https://other.org/"), 1)).isEqualTo(OFF_DOMAIN);
    }

    @Test
    void followsOtherDomainsByDefault() {
        final var policy = new CrawlPolicy(5, 100, false);
        policy.admit(SEED, 0);

        assertThat(policy.admit(URI.create("https://other.org/"), 1)).isEqualTo(ACCEPTED);
    }
}
