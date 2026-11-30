package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.carlos.ungoliant.hunter.HunterApplication;
import org.carlos.ungoliant.hunter.aws.CrawlStateDDB;
import org.carlos.ungoliant.hunter.aws.Page;
import org.carlos.ungoliant.hunter.aws.PageQueue;
import org.carlos.ungoliant.hunter.aws.PageStore;
import org.carlos.ungoliant.hunter.services.FailureReporter;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.AbortedException;

/**
 * Fetches one URL on the calling thread (a listener worker; the number of
 * workers caps concurrent fetches), limited per host by the
 * {@link HostThrottle}. A fetched page's markup is stored in S3 and announced
 * on the {@code pages} queue (claim-check pattern). Every fetch is isolated:
 * whatever goes wrong is reported for that URL alone and never affects the
 * others.
 */
@Slf4j
@RequiredArgsConstructor
@Component
@Profile("!" + HunterApplication.SEED_PROFILE)
public class Crawler {

    private final CrawlPolicy policy;
    private final HostThrottle throttle;
    private final PageFetcher fetcher;
    private final PageStore store;
    private final PageQueue pageQueue;
    private final FailureReporter failures;
    private final Clock clock;

    /**
     * Fetches {@code url} now, on the calling thread, if the crawl limits allow it;
     * returns once the page has been published, skipped or reported as failed.
     * Returns the policy's decision.
     *
     * @param claimant identifies the message that asked for this URL
     * @throws CrawlStateDDB.UnavailableException the shared crawl state cannot be
     *                                            used, so nothing was reported and
     *                                            the URL should be tried again
     */
    public CrawlPolicy.Decision crawl(final URI url, final int depth, final String claimant) {
        final CrawlPolicy.Decision decision = policy.admit(url, depth, claimant);
        if (decision == CrawlPolicy.Decision.ACCEPTED) {
            fetch(url, depth);
        } else {
            log.debug("Not fetching {} (depth {}): {}", url, depth, decision);
        }
        return decision;
    }

    private void fetch(final URI url, final int depth) {
        try {
            final FetchOutcome outcome = throttle.call(url.getHost(), () -> fetcher.fetch(url));
            switch (outcome) {
                case final FetchOutcome.Page page -> {
                    publish(page, depth);
                    log.info("Fetched {} (depth {}, {} bytes)", url, depth, page.body().length);
                }
                case final FetchOutcome.Skipped skipped -> log.info("Skipped {}: {}", url, skipped.reason());
            }
        } catch (final InterruptedException | AbortedException e) {
            // Only happens at shutdown. Keeping the thread interrupted tells the listener
            // to leave the message on the
            // queue, so the link is fetched again after redelivery instead of being lost or
            // reported as a failure.
            log.warn("Fetch of {} abandoned: ungoliant-hunter is shutting down", url);
            Thread.currentThread().interrupt();
        } catch (final CrawlStateDDB.UnavailableException e) {
            throw e; // not this URL's fault
        } catch (final Exception e) {
            failures.report(url.toString(), e);
        }
    }

    private void publish(final FetchOutcome.Page page, final int depth) {
        final String url = page.url().toString();
        final String key = pageKey(url);
        store.put(key, page.contentType(), page.body());
        pageQueue.send(new Page(url, depth, key, page.status(), page.contentType(), clock.instant()));
    }

    /** S3 key of a page's markup: {@code pages/<sha256(url)>.html}. */
    public static String pageKey(final String url) {
        return "pages/" + sha256(url) + ".html";
    }

    private static String sha256(final String text) {
        try {
            final byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
