package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscribers;
import java.time.Duration;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.carlos.ungoliant.hunter.HunterApplication;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Fetches one URL over HTTP. The body is only downloaded for successful HTML
 * responses; anything else is discarded unread so a link to a large PDF or
 * video costs almost nothing.
 */
@RequiredArgsConstructor
@Component
@Profile("!" + HunterApplication.SEED_PROFILE)
public class PageFetcher {

    private final HttpClient client;
    @Value("${hunter.request-timeout}")
    private final Duration requestTimeout;
    @Value("${hunter.user-agent}")
    private final String userAgent;

    /**
     * @throws FetchException the server answered with a non-2xx status
     * @throws IOException    network failure, timeout, DNS error, ...
     */
    public FetchOutcome fetch(final URI url) throws IOException, InterruptedException, FetchException {
        final HttpRequest request = HttpRequest
            .newBuilder(url)
            .timeout(requestTimeout)
            .header("User-Agent", userAgent)
            .header("Accept", "text/html,application/xhtml+xml")
            .GET()
            .build();

        final HttpResponse<byte[]> response = client
            .send(
                request,
                info -> isSuccess(info.statusCode()) && isHtml(contentType(info.headers())) ? BodySubscribers
                    .ofByteArray() : BodySubscribers.replacing(null)
            );

        final String contentType = contentType(response.headers());
        if (!isSuccess(response.statusCode())) {
            throw new FetchException("HTTP " + response.statusCode());
        }
        if (response.body() == null) {
            return new FetchOutcome.Skipped(
                url,
                "not HTML (" + (contentType.isEmpty() ? "no content type" : contentType) + ")"
            );
        }
        // response.uri() is the final URL after any redirects: ungoliant-digester
        // resolves relative
        // links against it.
        return new FetchOutcome.Page(response.uri(), response.statusCode(), contentType, response.body());
    }

    private static boolean isSuccess(final int status) {
        return status >= 200 && status < 300;
    }

    private static String contentType(final java.net.http.HttpHeaders headers) {
        return headers.firstValue("Content-Type").orElse("");
    }

    private static boolean isHtml(final String contentType) {
        final String type = contentType.toLowerCase(Locale.ROOT);
        return type.startsWith("text/html") || type.startsWith("application/xhtml+xml");
    }
}
