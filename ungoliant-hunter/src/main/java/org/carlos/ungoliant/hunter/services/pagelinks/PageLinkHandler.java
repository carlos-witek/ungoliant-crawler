package org.carlos.ungoliant.hunter.services.pagelinks;

import java.util.function.Consumer;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.carlos.ungoliant.hunter.HunterApplication;
import org.carlos.ungoliant.hunter.aws.PageLink;
import org.carlos.ungoliant.hunter.services.UrlNormalizer;
import org.carlos.ungoliant.hunter.services.pagelinks.crawl.Crawler;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Handles a {@code page-links} message: fetches its link, one level deeper than
 * its source, if the crawl limits allow. Runs on a listener worker and returns
 * only when the fetch is done.
 */
@Slf4j
@RequiredArgsConstructor
@Component
@Profile("!" + HunterApplication.SEED_PROFILE)
public class PageLinkHandler implements Consumer<PageLink> {

    private final Crawler crawler;

    @Override
    public void accept(final PageLink pageLink) {
        UrlNormalizer
            .normalize(pageLink.url())
            .ifPresentOrElse(
                url -> crawler.crawl(url, pageLink.depth() + 1),
                () -> log.debug("Ignoring unusable link {}", pageLink.url())
            );
    }
}
