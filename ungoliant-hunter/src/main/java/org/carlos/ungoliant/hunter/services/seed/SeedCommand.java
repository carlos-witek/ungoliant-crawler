package org.carlos.ungoliant.hunter.services.seed;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.carlos.ungoliant.hunter.aws.PageLink;
import org.carlos.ungoliant.hunter.aws.PageLinkQueue;
import org.springframework.stereotype.Service;

/**
 * {@code java -jar ungoliant-hunter.jar seed <url-file>}: reads the URL file
 * and posts the URLs to the page-links queue, one message per URL, where the
 * ungoliant-hunter service picks them up at depth 0. Returns a process exit
 * code.
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class SeedCommand {

    public static final int OK = 0;
    public static final int NO_URLS = 1;
    public static final int USAGE = 2;

    private final PageLinkQueue sender;

    /** @param params the non-option arguments, e.g. {@code ["seed", "urls.txt"]} */
    public int run(final List<String> params) {
        if (params.size() != 2) {
            log.error("Usage: java -jar ungoliant-hunter.jar seed <url-file>");
            return USAGE;
        }
        final Path file = Path.of(params.get(1));
        final List<URI> seeds;
        try {
            seeds = SeedLoader.load(file);
        } catch (final IOException e) {
            log.error("Cannot read URL file {}: {}", file, e.toString());
            return USAGE;
        }
        if (seeds.isEmpty()) {
            log.error("No valid URLs in {}", file);
            return NO_URLS;
        }
        publish(seeds);
        log.info("Posted {} seed URLs from {} for ungoliant-hunter to fetch", seeds.size(), file);
        return OK;
    }

    private void publish(final List<URI> seeds) {
        seeds.stream().map(seed -> PageLink.seed(seed.toString())).forEach(sender::send);
    }
}
