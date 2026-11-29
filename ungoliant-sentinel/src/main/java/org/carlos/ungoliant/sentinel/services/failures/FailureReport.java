package org.carlos.ungoliant.sentinel.services.failures;

import java.time.Instant;

/**
 * Posted to a failure queue for ungoliant-sentinel; the full error dump is
 * stored at {@code s3Key} (null if that failed too).
 */
public record FailureReport(
    String url,
    String service,
    String stage,
    String reason,
    String s3Key,
    Instant occurredAt
) {}
