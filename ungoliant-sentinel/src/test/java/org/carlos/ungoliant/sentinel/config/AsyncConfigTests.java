package org.carlos.ungoliant.sentinel.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Async;

/**
 * An {@code @Async} method runs on one of the async executor's virtual threads.
 */
@SpringBootTest(properties = "listeners.enabled=false")
class AsyncConfigTests {

    @Autowired
    AsyncProbe probe;

    @Test
    void asyncMethodsRunOnTheVirtualThreadExecutor() throws Exception {
        final Thread thread = probe.currentThread().get(5, TimeUnit.SECONDS);

        assertThat(thread.isVirtual()).isTrue();
        assertThat(thread.getName()).startsWith("ungoliant-sentinel-async-");
    }

    static class AsyncProbe {

        @Async
        CompletableFuture<Thread> currentThread() {
            return CompletableFuture.completedFuture(Thread.currentThread());
        }
    }

    @TestConfiguration
    static class ProbeConfig {

        @Bean
        AsyncProbe asyncProbe() {
            return new AsyncProbe();
        }
    }
}
