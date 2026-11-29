package org.carlos.ungoliant.hunter.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.TimeUnit;
import org.carlos.ungoliant.hunter.support.StubSqsConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** The scheduler that polls for links has one thread per concurrent fetch. */
@SpringBootTest
@Import(StubSqsConfig.class)
class AsyncConfigTests {

    @Autowired
    ThreadPoolTaskScheduler pageLinksScheduler;

    @Autowired
    HunterProperties props;

    @Test
    void thePoolHasOneThreadPerConcurrentFetch() {
        assertThat(pageLinksScheduler.getScheduledThreadPoolExecutor().getCorePoolSize())
            .isEqualTo(props.maxConcurrentFetches());
    }

    @Test
    void tasksRunOnNamedPlatformThreadsThatKeepTheServiceAlive() throws Exception {
        final Thread thread = pageLinksScheduler.submitCompletable(Thread::currentThread).get(5, TimeUnit.SECONDS);

        assertThat(thread.getName()).startsWith("page-links-");
        assertThat(thread.isVirtual()).isFalse();
        assertThat(thread.isDaemon()).isFalse();
    }
}
