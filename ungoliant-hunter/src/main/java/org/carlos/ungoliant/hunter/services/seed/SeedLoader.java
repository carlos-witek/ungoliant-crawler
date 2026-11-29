package org.carlos.ungoliant.hunter.services.seed;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.carlos.ungoliant.hunter.services.UrlNormalizer;

/**
 * Reads seed URLs: one per line, blank lines and {@code #} comments ignored,
 * invalid URLs logged and skipped.
 */
@Slf4j
public final class SeedLoader {

    private SeedLoader() {}

    public static List<URI> load(final Path file) throws IOException {
        final List<URI> seeds = new ArrayList<>();
        final List<String> lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (i == 0 && line.startsWith("\uFEFF")) {
                line = line.substring(1); // UTF-8 byte order mark, e.g. from Windows Notepad
            }
            line = line.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            final Optional<URI> url = UrlNormalizer.normalize(line);
            if (url.isPresent()) {
                seeds.add(url.get());
            } else {
                log.warn("Skipping invalid seed URL on line {}: {}", i + 1, line);
            }
        }
        return seeds;
    }
}
