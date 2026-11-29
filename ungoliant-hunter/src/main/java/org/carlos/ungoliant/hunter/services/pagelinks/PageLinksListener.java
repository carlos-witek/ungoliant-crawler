package org.carlos.ungoliant.hunter.services.pagelinks;

import java.time.Duration;

import lombok.RequiredArgsConstructor;
import org.carlos.ungoliant.hunter.HunterApplication;
import org.carlos.ungoliant.hunter.aws.PageLinkQueue;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Service;

/**
 * Consumes the {@code page-links} queue with a fixed number of workers. Each
 * worker takes one message (one link) at a time, has the
 * {@link PageLinkHandler} fetch it, and only then deletes it. So the backlog
 * stays in SQS, the number of workers caps concurrent fetches, and a message
 * being worked on stays hidden from other consumers by its visibility timeout.
 *
 * <p>
 * A message is deleted after its handler runs, even if the handler failed:
 * failures are reported to ungoliant-sentinel, and a message that keeps failing
 * would otherwise come back forever (there is no dead-letter queue). The
 * exception is shutdown: a worker interrupted mid-fetch leaves its message on
 * the queue, so it is redelivered and fetched later.
 */
@RequiredArgsConstructor
@Service
@Profile("!" + HunterApplication.SEED_PROFILE)
public class PageLinksListener {

    private static final Duration POLL_DELAY = Duration.ofMillis(100);

    private final PageLinkQueue queue;
    private final PageLinkHandler handler;
    @Qualifier("pageLinksScheduler")
    private final ThreadPoolTaskScheduler scheduler;
    @Value("${hunter.max-concurrent-fetches}")
    private final int workers;

    /**
     * Once the application is ready, schedules one repeating task per worker. The
     * scheduler interrupts them at shutdown.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        for (int i = 0; i < workers; i++) {
            scheduler.scheduleWithFixedDelay(() -> queue.consume(handler), POLL_DELAY);
        }
    }

}
