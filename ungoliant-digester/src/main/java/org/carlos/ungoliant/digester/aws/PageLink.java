package org.carlos.ungoliant.digester.aws;

/**
 * On the {@code page-links} queue: one link found on a page ({@code depth} is
 * that page's depth), for ungoliant-hunter to fetch. The message's group id is
 * the link's host, so SQS fair queues spread delivery across hosts.
 */
public record PageLink(
    String url,
    int depth
) {}
