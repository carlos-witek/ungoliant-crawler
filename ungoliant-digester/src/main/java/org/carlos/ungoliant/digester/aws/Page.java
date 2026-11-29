package org.carlos.ungoliant.digester.aws;

import java.time.Instant;

/**
 * On the {@code pages} queue, sent by ungoliant-hunter: a page was fetched and
 * its markup stored in S3 at {@code s3Key}.
 */
public record Page(
    String url,
    int depth,
    String s3Key,
    int httpStatus,
    String contentType,
    Instant fetchedAt
) {}
