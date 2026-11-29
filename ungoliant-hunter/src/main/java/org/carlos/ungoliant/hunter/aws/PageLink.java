package org.carlos.ungoliant.hunter.aws;

/**
 * On the {@code page-links} queue: one link to fetch. Sent by
 * ungoliant-digester for each link found on a page ({@code depth} is that
 * page's depth), and by {@code ungoliant-hunter seed} for each seed URL.
 * ungoliant-digester sets the message's group id to the link's host, so SQS
 * fair queues spread delivery across hosts.
 */
public record PageLink(
    String url,
    int depth

) {
    public static PageLink seed(final String url) {
        return new PageLink(url, -1);
    }
}
