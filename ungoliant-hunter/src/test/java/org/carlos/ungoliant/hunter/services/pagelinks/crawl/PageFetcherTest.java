package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.carlos.ungoliant.hunter.support.TestHttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PageFetcherTest {

    private final TestHttpServer server = new TestHttpServer();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final PageFetcher fetcher = new PageFetcher(client, Duration.ofMillis(500), "test-agent");

    @AfterEach
    void tearDown() {
        server.close();
        client.close();
    }

    @Test
    void returnsHtmlPage() throws Exception {
        server.respond("/page", 200, "text/html; charset=utf-8", "<a href='/x'>x</a>");

        final var outcome = fetcher.fetch(server.url("/page"));

        assertThat(outcome).isInstanceOfSatisfying(FetchOutcome.Page.class, page -> {
            assertThat(page.status()).isEqualTo(200);
            assertThat(page.contentType()).isEqualTo("text/html; charset=utf-8");
            assertThat(new String(page.body(), StandardCharsets.UTF_8)).isEqualTo("<a href='/x'>x</a>");
        });
    }

    @Test
    void skipsNonHtmlWithoutReadingIt() throws Exception {
        server.respond("/file.pdf", 200, "application/pdf", "%PDF-1.7");

        assertThat(fetcher.fetch(server.url("/file.pdf")))
            .isInstanceOfSatisfying(
                FetchOutcome.Skipped.class,
                skipped -> assertThat(skipped.reason()).contains("application/pdf")
            );
    }

    @Test
    void failsOnHttpErrorStatus() {
        server.respond("/missing", 404, "text/html", "not found");

        assertThatThrownBy(() -> fetcher.fetch(server.url("/missing")))
            .isInstanceOf(FetchException.class)
            .hasMessage("HTTP 404");
    }

    @Test
    void failsWhenServerIsTooSlow() {
        server.respond("/slow", 200, "text/html", "late", Duration.ofSeconds(2));

        assertThatThrownBy(() -> fetcher.fetch(server.url("/slow"))).isInstanceOf(HttpTimeoutException.class);
    }

    @Test
    void failsWhenNothingIsListening() {
        // Port 1 is privileged and unused, so the connection is refused straight away.
        assertThatThrownBy(() -> fetcher.fetch(URI.create("http://127.0.0.1:1/"))).isInstanceOf(IOException.class);
    }
}
