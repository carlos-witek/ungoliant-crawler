package org.carlos.ungoliant.hunter.services;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.carlos.ungoliant.hunter.HunterApplication;
import org.carlos.ungoliant.hunter.aws.FailureReport;
import org.carlos.ungoliant.hunter.aws.FailureReportQueue;
import org.carlos.ungoliant.hunter.aws.PageStore;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Records a failed fetch: the full error dump goes to S3 and a short report to
 * the failure queue. Never throws: if reporting itself fails, the problem is
 * logged and the crawl carries on.
 */
@Slf4j
@RequiredArgsConstructor
@Component
@Profile("!" + HunterApplication.SEED_PROFILE)
public class FailureReporter {

    static final String SERVICE = "ungoliant-hunter";
    static final String STAGE = "fetch";

    private final PageStore store;
    private final FailureReportQueue queue;
    private final Clock clock;

    public void report(final String url, final Throwable error) {
        final Instant now = clock.instant();
        final String reason = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        log.warn("Fetch failed for {}: {}", url, reason);

        String key = reportKey(url, now);
        try {
            store.put(key, "text/plain; charset=utf-8", dump(url, now, error).getBytes(StandardCharsets.UTF_8));
        } catch (final RuntimeException e) {
            log.error("Could not store error dump for {}", url, e);
            key = null;
        }
        try {
            queue.send(new FailureReport(url, SERVICE, STAGE, reason, key, now));
        } catch (final RuntimeException e) {
            log.error("Could not post failure report for {}", url, e);
        }
    }

    /**
     * S3 key of the error dump:
     * {@code errors/ungoliant-hunter/<sha256(url)>-<millis>.txt}.
     */
    public static String reportKey(final String url, final Instant at) {
        return "errors/" + SERVICE + "/" + sha256(url) + "-" + at.toEpochMilli() + ".txt";
    }

    private static String sha256(final String text) {
        try {
            final byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private static String dump(final String url, final Instant at, final Throwable error) {
        final StringWriter trace = new StringWriter();
        error.printStackTrace(new PrintWriter(trace));
        return "url:     " + url + "\n" + "service: " + SERVICE + "\n" + "stage:   " + STAGE + "\n" + "time:    " + at
            + "\n" + "error:   " + error + "\n\n" + trace;
    }
}
