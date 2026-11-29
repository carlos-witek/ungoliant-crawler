package org.carlos.ungoliant.hunter.aws;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends a {@link Page} to ungoliant-digester on the {@code pages} queue, as
 * JSON.
 */
@Component
public class PageQueue {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SqsClient sqs;

    private final String queueUrl;

    public PageQueue(final SqsClient sqs, @Value("${hunter.queues.pages}") final String queueName) {
        this.sqs = sqs;
        this.queueUrl = sqs.getQueueUrl(r -> r.queueName(queueName)).queueUrl();
    }

    public void send(final Page message) {
        sqs
            .sendMessage(
                requestBuilder -> requestBuilder.queueUrl(queueUrl).messageBody(JSON.writeValueAsString(message))
            );
    }

}
