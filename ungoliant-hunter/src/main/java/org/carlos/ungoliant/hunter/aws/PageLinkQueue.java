package org.carlos.ungoliant.hunter.aws;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
public class PageLinkQueue {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration OUTAGE_PAUSE = Duration.ofSeconds(2);

    private final SqsClient sqs;
    private final Integer waitSeconds;

    private final String queueUrl;

    public PageLinkQueue(
        final SqsClient sqs,
        @Value("${hunter.queues.page-links.name}") final String queueName,
        @Value("${hunter.queues.page-links.wait-seconds}") final Integer waitSeconds
    ) {
        this.sqs = sqs;
        this.waitSeconds = waitSeconds;
        this.queueUrl = sqs.getQueueUrl(r -> r.queueName(queueName)).queueUrl();
    }

    public void send(final PageLink link) {
        sqs.sendMessage(requestBuilder -> requestBuilder.queueUrl(queueUrl).messageBody(JSON.writeValueAsString(link)));
    }

    /**
     * Waits up to {@code waitSeconds} for a message, passes its link and message id
     * to {@code handler} and then deletes it. A message that cannot be read or
     * handled is logged and deleted too. A message stays on the queue, to be
     * delivered again, if the thread is interrupted (ungoliant-hunter is shutting
     * down) or the shared crawl state is unavailable; in the latter case this also
     * pauses, so an outage does not run through the whole backlog.
     */
    public void consume(final BiConsumer<PageLink, String> handler) {
        receiveMessage().ifPresent(message -> {
            try {
                handler.accept(JSON.readValue(message.body(), PageLink.class), message.messageId());
            } catch (final CrawlStateDDB.UnavailableException e) {
                log
                    .warn(
                        "Crawl state unavailable, leaving message {} on the queue: {}",
                        message.messageId(),
                        e.getMessage()
                    );
                pause();
                return;
            } catch (final AbortedException e) {
                Thread.currentThread().interrupt();
            } catch (final RuntimeException e) {
                log.error("Dropping message {}", message.messageId(), e);
            }
            if (!Thread.currentThread().isInterrupted()) {
                sqs.deleteMessage(r -> r.queueUrl(queueUrl).receiptHandle(message.receiptHandle()));
            }
        });
    }

    private static void pause() {
        try {
            Thread.sleep(OUTAGE_PAUSE);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Optional<Message> receiveMessage() {
        final List<Message> messages = sqs
            .receiveMessage(r -> r.queueUrl(queueUrl).maxNumberOfMessages(1).waitTimeSeconds(waitSeconds))
            .messages();
        return messages.stream().findFirst();
    }

}
