package org.carlos.ungoliant.digester.aws;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchRequestEntry;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends {@link PageLink}s on the {@code page-links} queue, as JSON, one message
 * per link, in batches of {@value #BATCH_SIZE}. Each message's group id is the
 * link's host (SQS fair queues). Batches are sent independently: if some fail,
 * the rest still go out, and a {@link SendFailedException} reports the failures
 * at the end.
 */
@Component
public class PageLinkQueue {

    static final int BATCH_SIZE = 10;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SqsClient sqs;

    private final String queueUrl;

    public PageLinkQueue(final SqsClient sqs, @Value("${digester.queues.page-links}") final String queueName) {
        this.sqs = sqs;
        this.queueUrl = sqs.getQueueUrl(r -> r.queueName(queueName)).queueUrl();
    }

    /**
     * @throws SendFailedException if any link could not be sent (the others were
     *                             sent)
     * @throws AbortedException    if the thread was interrupted (ungoliant-digester
     *                             is shutting down)
     */
    public void sendAll(final List<PageLink> links) {
        int failed = 0;
        RuntimeException firstError = null;
        for (int from = 0; from < links.size(); from += BATCH_SIZE) {
            final List<PageLink> batch = links.subList(from, Math.min(from + BATCH_SIZE, links.size()));
            try {
                final List<SendMessageBatchRequestEntry> entries = new ArrayList<>();
                for (int i = 0; i < batch.size(); i++) {
                    final PageLink link = batch.get(i);
                    entries
                        .add(
                            SendMessageBatchRequestEntry
                                .builder()
                                .id(Integer.toString(i))
                                .messageBody(JSON.writeValueAsString(link))
                                .messageGroupId(URI.create(link.url()).getHost())
                                .build()
                        );
                }
                final var response = sqs.sendMessageBatch(r -> r.queueUrl(queueUrl).entries(entries));
                if (!response.failed().isEmpty()) {
                    failed += response.failed().size();
                    if (firstError == null) {
                        firstError = new IllegalStateException(response.failed().getFirst().message());
                    }
                }
            } catch (final AbortedException e) {
                throw e;
            } catch (final RuntimeException e) {
                failed += batch.size();
                if (firstError == null) {
                    firstError = e;
                }
            }
        }
        if (failed > 0) {
            throw new SendFailedException(failed, links.size(), firstError);
        }
    }

    /** Some links could not be sent; the cause is the first error. */
    public static class SendFailedException extends RuntimeException {

        SendFailedException(final int failed, final int total, final RuntimeException cause) {
            super(failed + " of " + total + " links could not be sent: " + cause.getMessage(), cause);
        }
    }
}
