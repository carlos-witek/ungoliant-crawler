package org.carlos.ungoliant.digester.services.pages;

import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.carlos.ungoliant.digester.aws.PageQueue;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Service;

/**
 * Consumes the {@code pages} queue with a fixed number of workers. Each worker
 * takes one message (one page) at a time, has the {@link PageHandler} process
 * it, and only then deletes it. So the backlog stays in SQS and the number of
 * workers caps the pages processed at once.
 *
 * <p>
 * A message is deleted after its handler runs, even if the handler failed:
 * failures are reported to ungoliant-sentinel, and a message that keeps failing
 * would otherwise come back forever (there is no dead-letter queue). The
 * exception is shutdown: a worker interrupted mid-page leaves its message on
 * the queue, so it is redelivered and processed later. An empty queue simply
 * means the workers wait for the next message.
 */
@RequiredArgsConstructor
@Service
public class PagesListener {

    private static final Duration POLL_DELAY = Duration.ofMillis(100);

    private final PageQueue queue;
    private final PageHandler handler;
    @Qualifier("pagesScheduler")
    private final ThreadPoolTaskScheduler scheduler;
    @Value("${digester.max-concurrent-pages}")
    private final int workers;

    /**
     * Once the application is ready, schedules one repeating task per worker. The
     * scheduler interrupts them at shutdown.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        for (int i = 0; i < workers; i++) {
            scheduler.scheduleWithFixedDelay(() -> queue.consume(handler, handler::reportUnreadable), POLL_DELAY);
        }
    }

}
