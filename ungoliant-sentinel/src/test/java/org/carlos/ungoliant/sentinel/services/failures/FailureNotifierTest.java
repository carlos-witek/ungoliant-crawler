package org.carlos.ungoliant.sentinel.services.failures;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import org.carlos.ungoliant.sentinel.aws.DumpStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import tools.jackson.databind.json.JsonMapper;

class FailureNotifierTest {

    private final DumpStore store = mock(DumpStore.class);
    private final EmailSender emails = mock(EmailSender.class);
    private final FailureNotifier notifier = new FailureNotifier(
        JsonMapper.builder().build(),
        store,
        emails,
        "ungoliant-sentinel@test",
        "ops@test"
    );

    @Test
    void emailsAHumanWithTheErrorDump() {
        when(store.get("errors/ungoliant-hunter/abc.txt"))
            .thenReturn("java.io.IOException: boom".getBytes(StandardCharsets.UTF_8));

        notifier.accept(report("errors/ungoliant-hunter/abc.txt"));

        final Email email = sentEmail();
        assertThat(email.from()).isEqualTo("ungoliant-sentinel@test");
        assertThat(email.to()).isEqualTo("ops@test");
        assertThat(email.subject())
            .isEqualTo("[ungoliant-crawler] fetch failed in ungoliant-hunter: https://example.com/x");
        assertThat(email.body()).contains("Reason:  HTTP 500", "java.io.IOException: boom");
    }

    @Test
    void stillEmailsWhenTheDumpCannotBeLoaded() {
        when(store.get("errors/ungoliant-hunter/missing.txt"))
            .thenThrow(NoSuchKeyException.builder().message("missing").build());

        notifier.accept(report("errors/ungoliant-hunter/missing.txt"));

        assertThat(sentEmail().body()).contains("(could not load the dump");
    }

    @Test
    void stillEmailsWhenNoDumpWasStored() {
        notifier.accept(report(null));

        assertThat(sentEmail().body()).contains("Dump:    (none)", "(no dump was stored)");
    }

    /** The single email handed to the sender. */
    private Email sentEmail() {
        final ArgumentCaptor<Email> email = ArgumentCaptor.forClass(Email.class);
        verify(emails).send(email.capture());
        return email.getValue();
    }

    private static String report(final String key) {
        return """
                {"url":"https://example.com/x","service":"ungoliant-hunter","stage":"fetch","reason":"HTTP 500",
                 "s3Key":%s,"occurredAt":"2026-11-27T12:00:00Z"}""".formatted(key == null ? "null" : '"' + key + '"');
    }
}
