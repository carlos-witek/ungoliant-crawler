package org.carlos.ungoliant.sentinel.config;

import java.lang.reflect.Method;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Enables {@code @Async} methods. They run on virtual threads named
 * {@code ungoliant-sentinel-async-N}; at shutdown the executor waits up to 5 s
 * for running tasks. Exceptions thrown by {@code void} async methods are logged
 * instead of being lost.
 *
 * <p>
 * The executor is handed to Spring here rather than looked up by type, so it is
 * never confused with other executor beans.
 */
@Slf4j
@Configuration
@EnableAsync
class AsyncConfig implements AsyncConfigurer {

    @Bean
    SimpleAsyncTaskExecutor asyncExecutor() {
        final SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("ungoliant-sentinel-async-");
        executor.setVirtualThreads(true);
        executor.setTaskTerminationTimeout(5_000);
        return executor;
    }

    @Override
    public Executor getAsyncExecutor() {
        return asyncExecutor();
    }

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return (final Throwable error, final Method method, final Object... params) -> log
            .error("Async method {} failed", method.toGenericString(), error);
    }
}
