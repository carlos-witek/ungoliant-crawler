package org.carlos.ungoliant.sentinel.services.failures;

import java.time.Duration;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;

/**
 * Long-polls one failure queue ({@code failed-fetches} or
 * {@code failed-parses}; ungoliant-sentinel runs one instance per queue) on a
 * dedicated thread and hands each message body to the {@link FailureNotifier}.
 *
 * <p>
 * Every message is deleted after its handler runs, even if the handler throws:
 * a message that keeps failing would otherwise be redelivered forever (there is
 * no dead-letter queue). An empty queue simply means the listener waits for the
 * next message.
 */
@Slf4j
@RequiredArgsConstructor
public class FailuresListener implements SmartLifecycle {

    private static final Duration RETRY_DELAY = Duration.ofSeconds(2);
    static final Duration STOP_TIMEOUT = Duration.ofSeconds(5);

    private final SqsClient sqs;
    private final String queueName;
    private final Consumer<String> handler;
    private final int waitSeconds;

    private String queueUrl;
    private volatile boolean running;
    private Thread thread;

    /**
     * Looks up the queue URL, then starts polling. If the queue does not exist (or
     * SQS cannot be reached) this throws, so the application fails to start instead
     * of retrying forever.
     */
    @Override
    public void start() {
        queueUrl = sqs.getQueueUrl(r -> r.queueName(queueName)).queueUrl();
        running = true;
        thread = Thread.ofPlatform().name("sqs-" + queueName).start(this::run);
    }

    /**
     * Tells the polling thread to stop, without waiting for it; {@link #stop()}
     * also waits.
     */
    void requestStop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public void stop() {
        requestStop();
        awaitStop(STOP_TIMEOUT);
    }

    /** Waits up to {@code timeout} for the polling thread to finish. */
    void awaitStop(final Duration timeout) {
        if (thread != null && !timeout.isNegative()) {
            try {
                thread.join(timeout);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void run() {
        log.info("Listening on queue '{}'", queueName);
        while (running) {
            try {
                final var messages = sqs
                    .receiveMessage(r -> r.queueUrl(queueUrl).maxNumberOfMessages(10).waitTimeSeconds(waitSeconds))
                    .messages();
                for (final Message message : messages) {
                    process(message);
                }
            } catch (final RuntimeException e) {
                if (!running) {
                    break;
                }
                log.warn("Polling '{}' failed, retrying in {}s: {}", queueName, RETRY_DELAY.toSeconds(), e.toString());
                pause();
            }
        }
        log.info("Stopped listening on queue '{}'", queueName);
    }

    private void process(final Message message) {
        try {
            handler.accept(message.body());
        } catch (final Throwable e) {
            // Throwable, not just RuntimeException: an Error (e.g. OutOfMemoryError on a
            // huge page) must not kill the
            // only polling thread while the service still looks healthy.
            log.error("Handler for '{}' failed on message {}; dropping it", queueName, message.messageId(), e);
        } finally {
            sqs.deleteMessage(r -> r.queueUrl(queueUrl).receiptHandle(message.receiptHandle()));
        }
    }

    private void pause() {
        try {
            Thread.sleep(RETRY_DELAY);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
