package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

import java.net.URI;

/**
 * Result of a fetch that did not fail: either an HTML page, or a response
 * deliberately not processed.
 */
public sealed interface FetchOutcome {

    URI url();

    /** A 2xx HTML response. */
    record Page(
        URI url,
        int status,
        String contentType,
        byte[] body
    ) implements FetchOutcome {}

    /**
     * A 2xx response that is not HTML (PDF, image, ...): not an error, just nothing
     * to extract links from.
     */
    record Skipped(
        URI url,
        String reason
    ) implements FetchOutcome {}
}
