package org.carlos.ungoliant.hunter.aws;

import java.time.Instant;

/**
 * ungoliant-hunter → ungoliant-digester on the {@code pages} queue: a page was
 * fetched and its markup stored at {@code s3Key}.
 */
public record Page(
    String url,
    int depth,
    String s3Key,
    int httpStatus,
    String contentType,
    Instant fetchedAt
) {}
