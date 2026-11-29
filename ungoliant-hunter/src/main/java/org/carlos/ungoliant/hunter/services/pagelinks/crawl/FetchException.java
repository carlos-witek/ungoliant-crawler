package org.carlos.ungoliant.hunter.services.pagelinks.crawl;

/**
 * The server answered, but not with something usable (e.g. HTTP 404 or 500).
 */
@SuppressWarnings("serial")
public class FetchException extends Exception {

    public FetchException(final String message) {
        super(message);
    }
}
