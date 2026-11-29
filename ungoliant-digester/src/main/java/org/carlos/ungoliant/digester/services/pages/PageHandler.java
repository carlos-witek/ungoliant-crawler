package org.carlos.ungoliant.digester.services.pages;

import java.net.URI;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.carlos.ungoliant.digester.aws.Page;
import org.carlos.ungoliant.digester.aws.PageLink;
import org.carlos.ungoliant.digester.aws.PageLinkQueue;
import org.carlos.ungoliant.digester.aws.PageStore;
import org.carlos.ungoliant.digester.services.FailureReporter;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.AbortedException;

/**
 * Handles a {@code pages} message: loads the markup from S3, extracts the
 * links, logs them against the source URL and sends each one back to
 * ungoliant-hunter as its own message (batched; the queue sets the link's host
 * as the message group). If some links can't be sent, the others still are and
 * the failure is reported; any failure affects this page alone and never stops
 * the processing of other pages.
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class PageHandler implements Consumer<Page> {

    static final String UNKNOWN_URL = "(unreadable message)";

    private final PageStore store;
    private final LinkExtractor extractor;
    private final PageLinkQueue linkQueue;
    private final FailureReporter failures;

    @Override
    public void accept(final Page page) {
        try {
            final List<URI> links = extractor.extract(store.get(page.s3Key()), page.url(), page.contentType());
            log.info("{} -> {} links: {}", page.url(), links.size(), links);
            linkQueue.sendAll(links.stream().map(link -> new PageLink(link.toString(), page.depth())).toList());
        } catch (final AbortedException e) {
            // Only happens at shutdown. Keeping the thread interrupted tells the queue to
            // leave the message where it is, so the page is processed again after
            // redelivery instead of being reported as a failure.
            log.warn("Processing of {} abandoned: ungoliant-digester is shutting down", page.url());
            Thread.currentThread().interrupt();
        } catch (final RuntimeException e) {
            failures.report(page.url(), e);
        }
    }

    /** Reports a {@code pages} message that could not be read. */
    public void reportUnreadable(final RuntimeException error) {
        failures.report(UNKNOWN_URL, error);
    }
}
