package org.carlos.ungoliant.hunter.services.seed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.carlos.ungoliant.hunter.aws.PageLink;
import org.carlos.ungoliant.hunter.aws.PageLinkQueue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;

class SeedCommandTest {

    private final PageLinkQueue queue = mock(PageLinkQueue.class);
    private final SeedCommand command = new SeedCommand(queue);

    @Test
    void postsOneMessagePerSeedAtSeedDepth(@TempDir final Path dir) throws Exception {
        final Path file = Files.writeString(dir.resolve("urls.txt"), """
                https://example.com/a
                https://other.org/
                not a url
                https://example.com/b
                """);

        assertThat(command.run(List.of("seed", file.toString()))).isEqualTo(SeedCommand.OK);

        final InOrder sent = inOrder(queue);
        sent.verify(queue).send(PageLink.seed("https://example.com/a"));
        sent.verify(queue).send(PageLink.seed("https://other.org/"));
        sent.verify(queue).send(PageLink.seed("https://example.com/b"));
        verifyNoMoreInteractions(queue);
    }

    @Test
    void failsWithoutAFileArgument() {
        assertThat(command.run(List.of("seed"))).isEqualTo(SeedCommand.USAGE);
        verifyNoInteractions(queue);
    }

    @Test
    void failsWhenTheFileDoesNotExist(@TempDir final Path dir) {
        assertThat(command.run(List.of("seed", dir.resolve("missing.txt").toString()))).isEqualTo(SeedCommand.USAGE);
        verifyNoInteractions(queue);
    }

    @Test
    void failsWhenTheFileHasNoValidUrls(@TempDir final Path dir) throws Exception {
        final Path file = Files.writeString(dir.resolve("urls.txt"), "# nothing here\nnot a url\n");

        assertThat(command.run(List.of("seed", file.toString()))).isEqualTo(SeedCommand.NO_URLS);
        verifyNoInteractions(queue);
    }
}
