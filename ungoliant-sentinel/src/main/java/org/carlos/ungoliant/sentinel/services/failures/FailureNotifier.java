package org.carlos.ungoliant.sentinel.services.failures;

import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.carlos.ungoliant.sentinel.aws.DumpStore;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns a failure report into an email for a human, including the error dump
 * from S3. If the dump cannot be loaded the email is still sent, saying so.
 */
@RequiredArgsConstructor
public class FailureNotifier implements Consumer<String> {

    private final JsonMapper json;
    private final DumpStore store;
    private final EmailSender emails;
    private final String from;
    private final String to;

    @Override
    public void accept(final String body) {
        final FailureReport report = json.readValue(body, FailureReport.class);
        final String subject = "[ungoliant-crawler] %s failed in %s: %s"
            .formatted(report.stage(), report.service(), report.url());
        final String text = """
                A %s failed and needs a look.

                URL:     %s
                Service: %s
                When:    %s
                Reason:  %s
                Dump:    %s

                ----- error dump -----
                %s"""
            .formatted(
                report.stage(),
                report.url(),
                report.service(),
                report.occurredAt(),
                report.reason(),
                report.s3Key() == null ? "(none)" : "s3://.../" + report.s3Key(),
                loadDump(report)
            );
        emails.send(new Email(from, to, subject, text));
    }

    private String loadDump(final FailureReport report) {
        if (report.s3Key() == null) {
            return "(no dump was stored)";
        }
        try {
            return new String(store.get(report.s3Key()), StandardCharsets.UTF_8);
        } catch (final RuntimeException e) {
            return "(could not load the dump: " + e.getMessage() + ")";
        }
    }
}
