package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.carlos.ungoliant.hunter.aws.CrawlStateDDB;
import org.carlos.ungoliant.hunter.aws.FailureReport;
import org.carlos.ungoliant.hunter.aws.FailureReportQueue;
import org.carlos.ungoliant.hunter.aws.Page;
import org.carlos.ungoliant.hunter.aws.PageQueue;
import org.carlos.ungoliant.hunter.aws.PageStore;
import org.carlos.ungoliant.hunter.services.FailureReporter;
import org.carlos.ungoliant.hunter.support.TestHttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class CrawlerTest {

    private static final Instant NOW = Instant.parse("2026-11-27T12:00:00Z");

    private final TestHttpServer server = new TestHttpServer();
    private final HttpClient client = HttpClient.newHttpClient();
    private final PageStore store = mock(PageStore.class);
    private final PageQueue pageQueue = mock(PageQueue.class);
    private final FailureReportQueue failureQueue = mock(FailureReportQueue.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private final CrawlStateDDB state = mock(CrawlStateDDB.class);

    private final Crawler crawler = new Crawler(
        new CrawlPolicy(1, 100, false, state),
        new HostThrottle(2, Duration.ZERO, state),
        new PageFetcher(client, Duration.ofSeconds(2), "test-agent"),
        store,
        pageQueue,
        new FailureReporter(store, failureQueue, clock),
        clock
    );

    /** Each URL can be claimed once, and no host has to be waited for. */
    @BeforeEach
    void freshCrawlState() {
        final Set<Object> claimed = new HashSet<>();
        when(state.claim(any(), any(), anyInt()))
            .thenAnswer(
                call -> claimed
                    .add(call.getArgument(0)) ? CrawlStateDDB.Claim.CLAIMED : CrawlStateDDB.Claim.ALREADY_SEEN
            );
        when(state.reserveStart(any(), any())).thenReturn(Duration.ZERO);
    }

    @AfterEach
    void tearDown() {
        server.close();
        client.close();
    }

    @Test
    void storesMarkupInS3AndAnnouncesItOnThePagesQueue() throws Exception {
        server.respond("/ok", 200, "text/html", "<html>hello</html>");
        final URI url = server.url("/ok");

        crawler.crawl(url, 0, "m1");

        final String key = Crawler.pageKey(url.toString());
        assertThat(stored(key, "text/html")).isEqualTo("<html>hello</html>");
        verify(pageQueue).send(new Page(url.toString(), 0, key, 200, "text/html", NOW));
    }

    @Test
    void oneBadFetchDoesNotAffectTheOthers() throws Exception {
        server.respond("/ok", 200, "text/html", "<html>ok</html>").respond("/missing", 404, "text/html", "gone");

        crawler.crawl(server.url("/ok"), 0, "m1");
        crawler.crawl(server.url("/missing"), 0, "m1");
        crawler.crawl(URI.create("http://127.0.0.1:1/refused"), 0, "m1");

        final ArgumentCaptor<Page> pages = ArgumentCaptor.forClass(Page.class);
        verify(pageQueue).send(pages.capture());
        assertThat(pages.getValue().url()).isEqualTo(server.url("/ok").toString());
        assertThat(sentFailureReports())
            .extracting(FailureReport::url)
            .containsExactlyInAnyOrder(server.url("/missing").toString(), "http://127.0.0.1:1/refused");
    }

    @Test
    void failuresAreDumpedToS3AndReported() throws Exception {
        server.respond("/missing", 404, "text/html", "gone");
        final String url = server.url("/missing").toString();

        crawler.crawl(URI.create(url), 0, "m1");

        final String key = FailureReporter.reportKey(url, NOW);
        assertThat(sentFailureReports())
            .containsExactly(new FailureReport(url, "ungoliant-hunter", "fetch", "HTTP 404", key, NOW));
        assertThat(stored(key, "text/plain; charset=utf-8")).contains("url:     " + url, "FetchException: HTTP 404");
        verifyNoInteractions(pageQueue);
    }

    @Test
    void nonHtmlIsSkippedQuietly() throws Exception {
        server.respond("/file.pdf", 200, "application/pdf", "%PDF");

        crawler.crawl(server.url("/file.pdf"), 0, "m1");

        verifyNoInteractions(store, pageQueue, failureQueue);
    }

    @Test
    void urlsRejectedByThePolicyAreNotFetched() throws Exception {
        server.respond("/ok", 200, "text/html", "<html></html>");

        assertThat(crawler.crawl(server.url("/ok"), 0, "m1")).isEqualTo(CrawlPolicy.Decision.ACCEPTED);
        assertThat(crawler.crawl(server.url("/ok"), 1, "m1")).isEqualTo(CrawlPolicy.Decision.ALREADY_SEEN);
        assertThat(crawler.crawl(server.url("/deep"), 2, "m1")).isEqualTo(CrawlPolicy.Decision.TOO_DEEP);

        verify(pageQueue, times(1)).send(any());
    }

    @Test
    void reportingStillWorksWhenStorageIsDown() throws Exception {
        doThrow(new IllegalStateException("S3 unavailable")).when(store).put(any(), any(), any());
        server.respond("/ok", 200, "text/html", "<html></html>");

        crawler.crawl(server.url("/ok"), 0, "m1");

        assertThat(sentFailureReports()).singleElement().satisfies(report -> {
            assertThat(report.reason()).isEqualTo("S3 unavailable");
            assertThat(report.s3Key()).isNull();
        });
        verifyNoInteractions(pageQueue);
    }

    @Test
    void anUnavailableCrawlStateIsNotReportedAsAFailedFetch() {
        when(state.reserveStart(any(), any())).thenThrow(new CrawlStateDDB.UnavailableException("down"));

        assertThatThrownBy(() -> crawler.crawl(server.url("/ok"), 0, "m1"))
            .isInstanceOf(CrawlStateDDB.UnavailableException.class);

        verifyNoInteractions(store, pageQueue, failureQueue);
    }

    /** The content written to the store under {@code key}. */
    private String stored(final String key, final String contentType) {
        final ArgumentCaptor<byte[]> content = ArgumentCaptor.forClass(byte[].class);
        verify(store).put(eq(key), eq(contentType), content.capture());
        return new String(content.getValue(), StandardCharsets.UTF_8);
    }

    private List<FailureReport> sentFailureReports() {
        final ArgumentCaptor<FailureReport> reports = ArgumentCaptor.forClass(FailureReport.class);
        verify(failureQueue, atLeast(0)).send(reports.capture());
        return reports.getAllValues();
    }
}
