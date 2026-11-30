package org.carlos.ungoliant.hunter.services.pagelinks;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.net.URI;
import org.carlos.ungoliant.hunter.aws.PageLink;
import org.carlos.ungoliant.hunter.services.pagelinks.crawl.Crawler;
import org.junit.jupiter.api.Test;

class PageLinkHandlerTest {

    private final Crawler crawler = mock(Crawler.class);
    private final PageLinkHandler handler = new PageLinkHandler(crawler);

    @Test
    void crawlsTheLinkOneLevelDeeperThanItsSource() {
        handler.accept(new PageLink("https://b.example/2#frag", 0), "m1");

        verify(crawler).crawl(URI.create("https://b.example/2"), 1, "m1");
    }

    @Test
    void seedsAreFetchedAtDepthZero() {
        handler.accept(PageLink.seed("https://a.example/"), "m1");

        verify(crawler).crawl(URI.create("https://a.example/"), 0, "m1");
    }

    @Test
    void ignoresAnUnusableLink() {
        handler.accept(new PageLink("mailto:someone@a.example", 0), "m1");

        verify(crawler, never()).crawl(any(), anyInt(), any());
    }
}
