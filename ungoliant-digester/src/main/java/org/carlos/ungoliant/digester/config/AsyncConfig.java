package org.carlos.ungoliant.digester.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** The scheduler the {@code pages} workers run on. */
@Configuration
@EnableAsync
class AsyncConfig {

    @Bean(name = "pagesScheduler")
    ThreadPoolTaskScheduler pagesScheduler(final DigesterProperties props) {
        final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(props.maxConcurrentPages());
        scheduler.setThreadNamePrefix("pages-");
        scheduler.setAwaitTerminationSeconds(1);
        return scheduler;
    }

}
