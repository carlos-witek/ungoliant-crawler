package org.carlos.ungoliant.sentinel.config;

import org.carlos.ungoliant.sentinel.aws.DumpStore;
import org.carlos.ungoliant.sentinel.services.failures.EmailSender;
import org.carlos.ungoliant.sentinel.services.failures.FailureNotifier;
import org.carlos.ungoliant.sentinel.services.failures.FailureQueueListeners;
import org.carlos.ungoliant.sentinel.services.failures.FailuresListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class SentinelConfig {

    @Bean
    EmailSender emailSender() {
        return new EmailSender();
    }

    @Bean
    FailureNotifier failureNotifier(
        final SentinelProperties props,
        final JsonMapper json,
        final DumpStore store,
        final EmailSender emailSender
    ) {
        return new FailureNotifier(json, store, emailSender, props.from(), props.recipient());
    }

    /**
     * One listener per failure queue, started and stopped together with the
     * application.
     */
    @Bean
    @ConditionalOnProperty(
        name = "listeners.enabled",
        matchIfMissing = true
    )
    FailureQueueListeners failureQueueListeners(
        final SqsClient sqs,
        final SentinelProperties props,
        final FailureNotifier notifier
    ) {
        return new FailureQueueListeners(
            props.failureQueues().stream().map(queue -> new FailuresListener(sqs, queue, notifier, 20)).toList()
        );
    }
}
