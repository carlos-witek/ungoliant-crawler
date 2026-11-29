package org.carlos.ungoliant.hunter.services.seed;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SeedLoaderTest {

    @Test
    void readsUrlsSkippingBlanksCommentsAndInvalidLines(@TempDir final Path dir) throws Exception {
        final Path file = Files.writeString(dir.resolve("urls.txt"), """
                # seeds
                https://example.com

                not a url
                  https://example.org/page#top
                mailto:x@example.com
                """);

        assertThat(SeedLoader.load(file))
            .containsExactly(URI.create("https://example.com/"), URI.create("https://example.org/page"));
    }

    @Test
    void ignoresAUtf8ByteOrderMark(@TempDir final Path dir) throws Exception {
        final Path file = Files.writeString(dir.resolve("urls.txt"), "\uFEFFhttps://example.com\n");

        assertThat(SeedLoader.load(file)).containsExactly(URI.create("https://example.com/"));
    }
}
