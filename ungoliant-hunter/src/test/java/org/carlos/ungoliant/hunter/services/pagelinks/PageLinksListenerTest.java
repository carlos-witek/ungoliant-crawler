package org.carlos.ungoliant.hunter.services.pagelinks;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;
import org.carlos.ungoliant.hunter.aws.PageLinkQueue;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

class PageLinksListenerTest {

    private final PageLinkQueue queue = mock(PageLinkQueue.class);
    private final PageLinkHandler handler = mock(PageLinkHandler.class);
    private final ThreadPoolTaskScheduler scheduler = mock(ThreadPoolTaskScheduler.class);
    private final PageLinksListener listener = new PageLinksListener(queue, handler, scheduler, 3);

    @Test
    void schedulesOneRepeatingTaskPerWorker() {
        listener.start();

        verify(scheduler, times(3)).scheduleWithFixedDelay(any(Runnable.class), eq(Duration.ofMillis(100)));
        verifyNoInteractions(queue);
    }

    @Test
    void eachRunOfATaskConsumesFromTheQueue() {
        listener.start();
        final ArgumentCaptor<Runnable> tasks = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, times(3)).scheduleWithFixedDelay(tasks.capture(), any(Duration.class));

        tasks.getValue().run();

        verify(queue).consume(handler);
    }
}
