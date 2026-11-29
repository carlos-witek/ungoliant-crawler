package org.carlos.ungoliant.digester.aws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlResponse;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchRequestEntry;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchResponse;

class PageLinkQueueTest {

    private final SqsClient sqs = mock(SqsClient.class);
    private PageLinkQueue queue;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void queueExists() {
        when(sqs.getQueueUrl(any(Consumer.class)))
            .thenReturn(GetQueueUrlResponse.builder().queueUrl("http://sqs/page-links").build());
        when(sqs.sendMessageBatch(any(Consumer.class))).thenReturn(SendMessageBatchResponse.builder().build());
        queue = new PageLinkQueue(sqs, "page-links");
    }

    @Test
    void sendsOneMessagePerLinkInBatchesOfTenGroupedByHost() {
        queue.sendAll(links(25));

        final List<SendMessageBatchRequest> batches = sentBatches(3);
        assertThat(batches).extracting(b -> b.entries().size()).containsExactly(10, 10, 5);
        final SendMessageBatchRequestEntry first = batches.getFirst().entries().getFirst();
        assertThat(first.messageGroupId()).isEqualTo("host0.example");
        assertThat(first.messageBody()).isEqualTo("{\"url\":\"https://host0.example/p0\",\"depth\":1}");
        assertThat(batches.getFirst().queueUrl()).isEqualTo("http://sqs/page-links");
    }

    @Test
    @SuppressWarnings("unchecked")
    void aFailedBatchDoesNotStopTheOthers() {
        when(sqs.sendMessageBatch(any(Consumer.class)))
            .thenThrow(new IllegalStateException("SQS unavailable"))
            .thenReturn(SendMessageBatchResponse.builder().build());

        assertThatThrownBy(() -> queue.sendAll(links(25)))
            .isInstanceOf(PageLinkQueue.SendFailedException.class)
            .hasMessage("10 of 25 links could not be sent: SQS unavailable");
        sentBatches(3);
    }

    @Test
    @SuppressWarnings("unchecked")
    void stopsSendingWhenInterruptedAtShutdown() {
        when(sqs.sendMessageBatch(any(Consumer.class))).thenThrow(AbortedException.builder().build());

        assertThatThrownBy(() -> queue.sendAll(links(25))).isInstanceOf(AbortedException.class);
        sentBatches(1);
    }

    private static List<PageLink> links(final int count) {
        return IntStream
            .range(0, count)
            .mapToObj(i -> new PageLink("https://host" + i % 3 + ".example/p" + i, 1))
            .toList();
    }

    @SuppressWarnings("unchecked")
    private List<SendMessageBatchRequest> sentBatches(final int expected) {
        final ArgumentCaptor<Consumer<SendMessageBatchRequest.Builder>> captor = ArgumentCaptor
            .forClass(Consumer.class);
        verify(sqs, times(expected)).sendMessageBatch(captor.capture());
        return captor.getAllValues().stream().map(customizer -> {
            final SendMessageBatchRequest.Builder builder = SendMessageBatchRequest.builder();
            customizer.accept(builder);
            return builder.build();
        }).toList();
    }
}
