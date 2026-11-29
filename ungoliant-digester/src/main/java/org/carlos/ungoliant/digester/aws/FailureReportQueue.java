package org.carlos.ungoliant.digester.aws;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends a {@link FailureReport} for ungoliant-sentinel on the
 * {@code failed-parses} queue, as JSON.
 */
@Component
public class FailureReportQueue {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SqsClient sqs;

    private final String queueUrl;

    public FailureReportQueue(final SqsClient sqs, @Value("${digester.queues.failed-parses}") final String queueName) {
        this.sqs = sqs;
        this.queueUrl = sqs.getQueueUrl(r -> r.queueName(queueName)).queueUrl();
    }

    public void send(final FailureReport message) {
        sqs.sendMessage(r -> r.queueUrl(queueUrl).messageBody(JSON.writeValueAsString(message)));
    }

}
