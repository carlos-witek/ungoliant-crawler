package org.carlos.ungoliant.hunter.aws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlResponse;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

class PageLinkQueueTest {

    private static final String QUEUE_URL = "http://sqs/page-links";
    private static final String BODY = "{\"url\":\"https://b.example/\",\"depth\":0}";
    private static final PageLink LINK = new PageLink("https://b.example/", 0);

    private final SqsClient sqs = mock(SqsClient.class);
    private final List<PageLink> handled = new ArrayList<>();
    private PageLinkQueue queue;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void queueExists() {
        when(sqs.getQueueUrl(any(Consumer.class)))
            .thenReturn(GetQueueUrlResponse.builder().queueUrl(QUEUE_URL).build());
        queue = new PageLinkQueue(sqs, "page-links", 20);
    }

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    @Test
    void sendsTheLinkAsJson() {
        queue.send(LINK);

        final ArgumentCaptor<Consumer<SendMessageRequest.Builder>> captor = captor();
        verify(sqs).sendMessage(captor.capture());
        final SendMessageRequest.Builder request = SendMessageRequest.builder();
        captor.getValue().accept(request);
        assertThat(request.build().queueUrl()).isEqualTo(QUEUE_URL);
        assertThat(request.build().messageBody()).isEqualTo(BODY);
    }

    @Test
    void waitsForOneMessageAtATime() {
        receives();

        queue.consume((link, id) -> handled.add(link));

        final ArgumentCaptor<Consumer<ReceiveMessageRequest.Builder>> captor = captor();
        verify(sqs).receiveMessage(captor.capture());
        final ReceiveMessageRequest.Builder request = ReceiveMessageRequest.builder();
        captor.getValue().accept(request);
        assertThat(request.build().queueUrl()).isEqualTo(QUEUE_URL);
        assertThat(request.build().maxNumberOfMessages()).isEqualTo(1);
        assertThat(request.build().waitTimeSeconds()).isEqualTo(20);
    }

    @Test
    void handlesTheLinkAndThenDeletesTheMessage() {
        receives(message(BODY));

        queue.consume((link, id) -> handled.add(link));

        assertThat(handled).containsExactly(LINK);
        assertThat(deletedReceiptHandle()).isEqualTo("r1");
    }

    @Test
    void deletesTheMessageEvenWhenTheHandlerFails() {
        receives(message(BODY));

        queue.consume((link, id) -> {
            throw new IllegalStateException("boom");
        });

        assertThat(deletedReceiptHandle()).isEqualTo("r1");
    }

    @Test
    void deletesAMessageThatCannotBeRead() {
        receives(message("not json"));

        queue.consume((link, id) -> handled.add(link));

        assertThat(handled).isEmpty();
        assertThat(deletedReceiptHandle()).isEqualTo("r1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void leavesTheMessageOnTheQueueWhenTheWorkWasAbandonedAtShutdown() {
        receives(message(BODY));

        // The crawler keeps the worker interrupted when a fetch is abandoned at
        // shutdown.
        queue.consume((link, id) -> Thread.currentThread().interrupt());

        verify(sqs, never()).deleteMessage(any(Consumer.class));
        verify(sqs, never()).deleteMessage(any(DeleteMessageRequest.class));
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void passesTheMessageIdToTheHandler() {
        receives(message(BODY));
        final List<String> ids = new ArrayList<>();

        queue.consume((link, id) -> ids.add(id));

        assertThat(ids).containsExactly("m1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepsTheMessageAndPausesWhenTheCrawlStateIsUnavailable() {
        receives(message(BODY));
        final long started = System.nanoTime();

        queue.consume((link, id) -> {
            throw new CrawlStateDDB.UnavailableException("down");
        });

        verify(sqs, never()).deleteMessage(any(Consumer.class));
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isGreaterThanOrEqualTo(Duration.ofMillis(1900));
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepsTheMessageWhenAnAwsCallIsInterrupted() {
        receives(message(BODY));

        queue.consume((link, id) -> {
            throw AbortedException.builder().build();
        });

        verify(sqs, never()).deleteMessage(any(Consumer.class));
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void doesNothingWhenTheQueueIsEmpty() {
        receives();

        queue.consume((link, id) -> handled.add(link));

        assertThat(handled).isEmpty();
        verify(sqs, never()).deleteMessage(any(Consumer.class));
    }

    @SuppressWarnings("unchecked")
    private void receives(final Message... messages) {
        when(sqs.receiveMessage(any(Consumer.class)))
            .thenReturn(ReceiveMessageResponse.builder().messages(messages).build());
    }

    private String deletedReceiptHandle() {
        final ArgumentCaptor<Consumer<DeleteMessageRequest.Builder>> captor = captor();
        verify(sqs).deleteMessage(captor.capture());
        final DeleteMessageRequest.Builder request = DeleteMessageRequest.builder();
        captor.getValue().accept(request);
        return request.build().receiptHandle();
    }

    private static Message message(final String body) {
        return Message.builder().messageId("m1").receiptHandle("r1").body(body).build();
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static <T> ArgumentCaptor<Consumer<T>> captor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(Consumer.class);
    }
}
