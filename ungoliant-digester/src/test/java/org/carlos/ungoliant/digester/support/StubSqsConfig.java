package org.carlos.ungoliant.digester.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.function.Consumer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlResponse;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;

/**
 * Stands in for SQS in context tests, so no LocalStack is needed: every queue
 * exists and is empty. It has to be stubbed before the context starts, because
 * the queue classes look up their URL when they are created.
 */
@TestConfiguration(proxyBeanMethods = false)
public class StubSqsConfig {

    @Bean
    @Primary
    @SuppressWarnings("unchecked")
    SqsClient stubSqsClient() {
        final SqsClient sqs = mock(SqsClient.class);
        when(sqs.getQueueUrl(any(Consumer.class)))
            .thenReturn(GetQueueUrlResponse.builder().queueUrl("http://sqs/queue").build());
        when(sqs.receiveMessage(any(Consumer.class))).thenReturn(ReceiveMessageResponse.builder().build());
        return sqs;
    }
}
