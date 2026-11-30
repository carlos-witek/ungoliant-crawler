package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.carlos.ungoliant.hunter.services.pagelinks.crawl.CrawlPolicy.Decision.ACCEPTED;
import static org.carlos.ungoliant.hunter.services.pagelinks.crawl.CrawlPolicy.Decision.ALREADY_SEEN;
import static org.carlos.ungoliant.hunter.services.pagelinks.crawl.CrawlPolicy.Decision.OFF_DOMAIN;
import static org.carlos.ungoliant.hunter.services.pagelinks.crawl.CrawlPolicy.Decision.PAGE_LIMIT_REACHED;
import static org.carlos.ungoliant.hunter.services.pagelinks.crawl.CrawlPolicy.Decision.TOO_DEEP;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import org.carlos.ungoliant.hunter.aws.CrawlStateDDB;
import org.junit.jupiter.api.Test;

class CrawlPolicyTest {

    private static final URI SEED = URI.create("https://example.com/");

    private final CrawlStateDDB state = mock(CrawlStateDDB.class);

    @Test
    void acceptsAUrlItCanClaim() {
        when(state.claim(SEED, "m1", 100)).thenReturn(CrawlStateDDB.Claim.CLAIMED);

        assertThat(new CrawlPolicy(1, 100, false, state).admit(SEED, 0, "m1")).isEqualTo(ACCEPTED);
    }

    @Test
    void rejectsAUrlClaimedByAnotherMessage() {
        when(state.claim(SEED, "m2", 100)).thenReturn(CrawlStateDDB.Claim.ALREADY_SEEN);

        assertThat(new CrawlPolicy(1, 100, false, state).admit(SEED, 1, "m2")).isEqualTo(ALREADY_SEEN);
    }

    @Test
    void stopsAtMaxPages() {
        when(state.claim(SEED, "m1", 2)).thenReturn(CrawlStateDDB.Claim.PAGE_LIMIT_REACHED);

        assertThat(new CrawlPolicy(5, 2, false, state).admit(SEED, 0, "m1")).isEqualTo(PAGE_LIMIT_REACHED);
    }

    @Test
    void rejectsLinksBeyondMaxDepthWithoutClaimingThem() {
        assertThat(new CrawlPolicy(1, 100, false, state).admit(SEED, 2, "m1")).isEqualTo(TOO_DEEP);

        verify(state, never()).claim(any(), any(), anyInt());
    }

    @Test
    void recordsTheHostOfASeed() {
        when(state.claim(SEED, "m1", 100)).thenReturn(CrawlStateDDB.Claim.CLAIMED);

        new CrawlPolicy(1, 100, false, state).admit(SEED, 0, "m1");

        verify(state).addSeedHost("example.com");
    }

    @Test
    void sameDomainOnlyKeepsToSeedHostsKnownToAnyInstance() {
        final URI about = URI.create("https://example.com/about");
        when(state.isSeedHost("example.com")).thenReturn(true);
        when(state.claim(about, "m1", 100)).thenReturn(CrawlStateDDB.Claim.CLAIMED);
        final var policy = new CrawlPolicy(5, 100, true, state);

        assertThat(policy.admit(about, 1, "m1")).isEqualTo(ACCEPTED);
        assertThat(policy.admit(URI.create("https://other.org/"), 1, "m2")).isEqualTo(OFF_DOMAIN);
        verify(state, never()).addSeedHost(any());
    }

    @Test
    void followsOtherDomainsByDefault() {
        final URI other = URI.create("https://other.org/");
        when(state.claim(other, "m1", 100)).thenReturn(CrawlStateDDB.Claim.CLAIMED);

        assertThat(new CrawlPolicy(5, 100, false, state).admit(other, 1, "m1")).isEqualTo(ACCEPTED);

        verify(state, never()).isSeedHost(any());
    }
}
