package org.carlos.ungoliant.sentinel.services.failures;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.SmartLifecycle;

/** Starts and stops a group of queue listeners as one unit. */
@RequiredArgsConstructor
public class FailureQueueListeners implements SmartLifecycle {

    private final List<FailuresListener> listeners;

    @Override
    public void start() {
        listeners.forEach(FailuresListener::start);
    }

    @Override
    public void stop() {
        // Signal every listener first, then wait for all of them against one shared
        // deadline, so the group stops
        // within one listener's timeout (about 5 s) rather than 5 s per listener.
        listeners.forEach(FailuresListener::requestStop);
        final Instant deadline = Instant.now().plus(FailuresListener.STOP_TIMEOUT);
        listeners.forEach(listener -> listener.awaitStop(Duration.between(Instant.now(), deadline)));
    }

    @Override
    public boolean isRunning() {
        return listeners.stream().anyMatch(FailuresListener::isRunning);
    }
}
