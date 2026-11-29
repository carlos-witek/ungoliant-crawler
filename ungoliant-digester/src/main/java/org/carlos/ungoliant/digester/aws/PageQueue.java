package org.carlos.ungoliant.digester.aws;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import tools.jackson.databind.json.JsonMapper;

/**
 * Receives the {@link Page}s ungoliant-hunter sends on the {@code pages} queue.
 */
@Slf4j
@Component
public class PageQueue {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SqsClient sqs;
    private final int waitSeconds;

    private final String queueUrl;

    public PageQueue(
        final SqsClient sqs,
        @Value("${digester.queues.pages.name}") final String queueName,
        @Value("${digester.queues.pages.wait-seconds}") final int waitSeconds
    ) {
        this.sqs = sqs;
        this.waitSeconds = waitSeconds;
        this.queueUrl = sqs.getQueueUrl(r -> r.queueName(queueName)).queueUrl();
    }

    /**
     * Waits up to {@code waitSeconds} for a message, passes its page to
     * {@code handler} and then deletes it. A message that cannot be read goes to
     * {@code onUnreadable} instead, and is deleted too, as is one whose handling
     * fails. A message stays on the queue only if the thread is interrupted
     * (ungoliant-digester is shutting down), so it is delivered again.
     */
    public void consume(final Consumer<Page> handler, final Consumer<RuntimeException> onUnreadable) {
        receiveMessage().ifPresent(message -> {
            try {
                read(message, onUnreadable).ifPresent(handler);
            } catch (final RuntimeException | Error e) {
                // Errors too (e.g. OutOfMemoryError on a huge page): such a message would
                // otherwise come back forever.
                log.error("Dropping message {}", message.messageId(), e);
            }
            if (!Thread.currentThread().isInterrupted()) {
                sqs.deleteMessage(r -> r.queueUrl(queueUrl).receiptHandle(message.receiptHandle()));
            }
        });
    }

    private Optional<Message> receiveMessage() {
        final List<Message> messages = sqs
            .receiveMessage(r -> r.queueUrl(queueUrl).maxNumberOfMessages(1).waitTimeSeconds(waitSeconds))
            .messages();
        return messages.stream().findFirst();
    }

    private static Optional<Page> read(final Message message, final Consumer<RuntimeException> onUnreadable) {
        try {
            return Optional.of(JSON.readValue(message.body(), Page.class));
        } catch (final RuntimeException e) {
            onUnreadable.accept(e);
            return Optional.empty();
        }
    }

}
