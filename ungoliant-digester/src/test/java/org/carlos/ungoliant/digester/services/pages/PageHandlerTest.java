package org.carlos.ungoliant.digester.services.pages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.carlos.ungoliant.digester.aws.FailureReport;
import org.carlos.ungoliant.digester.aws.FailureReportQueue;
import org.carlos.ungoliant.digester.aws.Page;
import org.carlos.ungoliant.digester.aws.PageLink;
import org.carlos.ungoliant.digester.aws.PageLinkQueue;
import org.carlos.ungoliant.digester.aws.PageStore;
import org.carlos.ungoliant.digester.services.FailureReporter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

class PageHandlerTest {

    private static final Instant NOW = Instant.parse("2026-11-27T12:00:00Z");

    private final PageStore store = mock(PageStore.class);
    private final PageLinkQueue linkQueue = mock(PageLinkQueue.class);
    private final FailureReportQueue failureQueue = mock(FailureReportQueue.class);
    private final PageHandler handler = new PageHandler(
        store,
        new LinkExtractor(),
        linkQueue,
        new FailureReporter(store, failureQueue, Clock.fixed(NOW, ZoneOffset.UTC))
    );

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    @Test
    void sendsEachLinkBackAsItsOwnMessage() {
        storePage("pages/a.html", """
                <a href="/one">1</a>
                <a href="https://other.org/x">x</a>
                <a href="/two">2</a>""");

        handler.accept(page("https://example.com/", 0, "pages/a.html"));

        verify(linkQueue)
            .sendAll(
                List
                    .of(
                        new PageLink("https://example.com/one", 0),
                        new PageLink("https://other.org/x", 0),
                        new PageLink("https://example.com/two", 0)
                    )
            );
        verifyNoInteractions(failureQueue);
    }

    @Test
    void pageWithoutLinksSendsNothing() {
        storePage("pages/empty.html", "<p>nothing</p>");

        handler.accept(page("https://example.com/", 0, "pages/empty.html"));

        verify(linkQueue).sendAll(List.of());
        verifyNoInteractions(failureQueue);
    }

    @Test
    void missingMarkupIsReportedAsAParseFailure() {
        when(store.get("pages/missing.html"))
            .thenThrow(NoSuchKeyException.builder().message("No such key: pages/missing.html").build());

        handler.accept(page("https://example.com/gone", 1, "pages/missing.html"));

        final FailureReport report = sentFailureReport();
        assertThat(report.url()).isEqualTo("https://example.com/gone");
        assertThat(report.service()).isEqualTo("ungoliant-digester");
        assertThat(report.stage()).isEqualTo("parse");
        assertThat(report.reason()).contains("pages/missing.html");
        assertThat(storedDump(report.s3Key())).contains("NoSuchKeyException");
        verifyNoInteractions(linkQueue);
    }

    @Test
    void unreadableMessageIsReportedAndTheNextPageStillWorks() {
        storePage("pages/a.html", "<a href='/one'>1</a>");

        handler.reportUnreadable(new IllegalStateException("not json"));
        handler.accept(page("https://example.com/", 0, "pages/a.html"));

        assertThat(sentFailureReport().url()).isEqualTo(PageHandler.UNKNOWN_URL);
        verify(linkQueue, times(1)).sendAll(any());
    }

    @Test
    void linksThatCouldNotBeSentAreReported() {
        storePage("pages/a.html", "<a href='/one'>1</a>");
        doThrow(new IllegalStateException("1 of 1 links could not be sent: SQS unavailable"))
            .when(linkQueue)
            .sendAll(any());

        handler.accept(page("https://example.com/", 0, "pages/a.html"));

        final FailureReport report = sentFailureReport();
        assertThat(report.url()).isEqualTo("https://example.com/");
        assertThat(report.reason()).isEqualTo("1 of 1 links could not be sent: SQS unavailable");
    }

    @Test
    void pageAbandonedAtShutdownIsNotReported() {
        when(store.get("pages/a.html")).thenThrow(AbortedException.builder().build());

        handler.accept(page("https://example.com/", 0, "pages/a.html"));

        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        verifyNoInteractions(linkQueue, failureQueue);
    }

    private void storePage(final String key, final String html) {
        when(store.get(key)).thenReturn(html.getBytes(StandardCharsets.UTF_8));
    }

    /** The single failure report sent to ungoliant-sentinel. */
    private FailureReport sentFailureReport() {
        final ArgumentCaptor<FailureReport> report = ArgumentCaptor.forClass(FailureReport.class);
        verify(failureQueue).send(report.capture());
        return report.getValue();
    }

    /** The error dump the failure reporter wrote to the store under {@code key}. */
    private String storedDump(final String key) {
        final ArgumentCaptor<byte[]> content = ArgumentCaptor.forClass(byte[].class);
        verify(store).put(eq(key), anyString(), content.capture());
        return new String(content.getValue(), StandardCharsets.UTF_8);
    }

    private static Page page(final String url, final int depth, final String key) {
        return new Page(url, depth, key, 200, "text/html", Instant.parse("2026-11-27T11:59:00Z"));
    }
}
