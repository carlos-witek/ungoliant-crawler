package org.carlos.ungoliant.digester.aws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlResponse;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;

class PageQueueTest {

    private static final String QUEUE_URL = "http://sqs/pages";
    private static final String BODY = """
            {"url":"https://a.example/","depth":0,"s3Key":"pages/a.html","httpStatus":200,
             "contentType":"text/html","fetchedAt":"2026-11-27T11:59:00Z"}""";
    private static final Page PAGE = new Page(
        "https://a.example/",
        0,
        "pages/a.html",
        200,
        "text/html",
        Instant.parse("2026-11-27T11:59:00Z")
    );

    private final SqsClient sqs = mock(SqsClient.class);
    private final List<Page> handled = new ArrayList<>();
    private final List<RuntimeException> unreadable = new ArrayList<>();
    private PageQueue queue;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void queueExists() {
        when(sqs.getQueueUrl(any(Consumer.class)))
            .thenReturn(GetQueueUrlResponse.builder().queueUrl(QUEUE_URL).build());
        queue = new PageQueue(sqs, "pages", 20);
    }

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    @Test
    void waitsForOneMessageAtATime() {
        receives();

        queue.consume(handled::add, unreadable::add);

        final ArgumentCaptor<Consumer<ReceiveMessageRequest.Builder>> captor = captor();
        verify(sqs).receiveMessage(captor.capture());
        final ReceiveMessageRequest.Builder request = ReceiveMessageRequest.builder();
        captor.getValue().accept(request);
        assertThat(request.build().queueUrl()).isEqualTo(QUEUE_URL);
        assertThat(request.build().maxNumberOfMessages()).isEqualTo(1);
        assertThat(request.build().waitTimeSeconds()).isEqualTo(20);
    }

    @Test
    void handlesThePageAndThenDeletesTheMessage() {
        receives(message(BODY));

        queue.consume(handled::add, unreadable::add);

        assertThat(handled).containsExactly(PAGE);
        assertThat(unreadable).isEmpty();
        assertThat(deletedReceiptHandle()).isEqualTo("r1");
    }

    @Test
    void deletesTheMessageEvenWhenTheHandlerFails() {
        receives(message(BODY));

        queue.consume(page -> {
            throw new IllegalStateException("boom");
        }, unreadable::add);

        assertThat(deletedReceiptHandle()).isEqualTo("r1");
    }

    @Test
    void deletesTheMessageEvenWhenTheHandlerRunsOutOfMemory() {
        receives(message(BODY));

        queue.consume(page -> {
            throw new OutOfMemoryError("huge page");
        }, unreadable::add);

        assertThat(deletedReceiptHandle()).isEqualTo("r1");
    }

    @Test
    void passesOnAndDeletesAMessageThatCannotBeRead() {
        receives(message("not json"));

        queue.consume(handled::add, unreadable::add);

        assertThat(handled).isEmpty();
        assertThat(unreadable).hasSize(1);
        assertThat(deletedReceiptHandle()).isEqualTo("r1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void leavesTheMessageOnTheQueueWhenTheWorkWasAbandonedAtShutdown() {
        receives(message(BODY));

        // The handler keeps the worker interrupted when a page is abandoned at
        // shutdown.
        queue.consume(page -> Thread.currentThread().interrupt(), unreadable::add);

        verify(sqs, never()).deleteMessage(any(Consumer.class));
        verify(sqs, never()).deleteMessage(any(DeleteMessageRequest.class));
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void doesNothingWhenTheQueueIsEmpty() {
        receives();

        queue.consume(handled::add, unreadable::add);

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
