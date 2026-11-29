package org.carlos.ungoliant.digester.services;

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
import org.carlos.ungoliant.digester.aws.FailureReport;
import org.carlos.ungoliant.digester.aws.FailureReportQueue;
import org.carlos.ungoliant.digester.aws.PageStore;
import org.springframework.stereotype.Component;

/**
 * Records a failed parse: the full error dump goes to S3 and a short report to
 * the failure queue. Never throws: if reporting itself fails, the problem is
 * logged and processing carries on.
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class FailureReporter {

    static final String SERVICE = "ungoliant-digester";
    static final String STAGE = "parse";

    private final PageStore store;
    private final FailureReportQueue queue;
    private final Clock clock;

    public void report(final String url, final Throwable error) {
        final Instant now = clock.instant();
        final String reason = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        log.warn("Parse failed for {}: {}", url, reason);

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
     * {@code errors/ungoliant-digester/<sha256(url)>-<millis>.txt}.
     */
    static String reportKey(final String url, final Instant at) {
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
