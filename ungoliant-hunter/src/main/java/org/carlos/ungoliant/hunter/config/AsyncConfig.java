package org.carlos.ungoliant.hunter.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 */
@Configuration
@EnableAsync
class AsyncConfig {

    @Bean(name = "pageLinksScheduler")
    ThreadPoolTaskScheduler pageLinksScheduler(final HunterProperties props) {
        final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(props.maxConcurrentFetches());
        scheduler.setThreadNamePrefix("page-links-");
        scheduler.setAwaitTerminationSeconds(1);
        return scheduler;
    }

}
