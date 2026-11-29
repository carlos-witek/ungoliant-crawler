package org.carlos.ungoliant.digester.services.pages;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.function.Consumer;
import org.carlos.ungoliant.digester.aws.PageQueue;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

class PagesListenerTest {

    private final PageQueue queue = mock(PageQueue.class);
    private final PageHandler handler = mock(PageHandler.class);
    private final ThreadPoolTaskScheduler scheduler = mock(ThreadPoolTaskScheduler.class);
    private final PagesListener listener = new PagesListener(queue, handler, scheduler, 3);

    @Test
    void schedulesOneRepeatingTaskPerWorker() {
        listener.start();

        verify(scheduler, times(3)).scheduleWithFixedDelay(any(Runnable.class), eq(Duration.ofMillis(100)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void eachRunOfATaskConsumesFromTheQueue() {
        listener.start();
        final ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, times(3)).scheduleWithFixedDelay(task.capture(), any(Duration.class));

        task.getValue().run();

        final ArgumentCaptor<Consumer<RuntimeException>> onUnreadable = ArgumentCaptor.forClass(Consumer.class);
        verify(queue).consume(eq(handler), onUnreadable.capture());
        final RuntimeException error = new IllegalStateException("not json");
        onUnreadable.getValue().accept(error);
        verify(handler).reportUnreadable(error);
    }
}
