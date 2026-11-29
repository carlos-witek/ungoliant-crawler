package org.carlos.ungoliant.digester.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.TimeUnit;
import org.carlos.ungoliant.digester.support.StubSqsConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** The scheduler that polls for pages has one thread per concurrent page. */
@SpringBootTest
@Import(StubSqsConfig.class)
class AsyncConfigTests {

    @Autowired
    ThreadPoolTaskScheduler pagesScheduler;

    @Autowired
    DigesterProperties props;

    @Test
    void thePoolHasOneThreadPerConcurrentPage() {
        assertThat(pagesScheduler.getScheduledThreadPoolExecutor().getCorePoolSize())
            .isEqualTo(props.maxConcurrentPages());
    }

    @Test
    void tasksRunOnNamedPlatformThreadsThatKeepTheServiceAlive() throws Exception {
        final Thread thread = pagesScheduler.submitCompletable(Thread::currentThread).get(5, TimeUnit.SECONDS);

        assertThat(thread.getName()).startsWith("pages-");
        assertThat(thread.isVirtual()).isFalse();
        assertThat(thread.isDaemon()).isFalse();
    }
}
