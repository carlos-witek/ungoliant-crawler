package org.carlos.ungoliant.sentinel.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param failureQueues queues of failure reports to watch
 * @param from          sender address of the alert emails
 * @param recipient     the human who receives them
 */
@ConfigurationProperties("sentinel")
public record SentinelProperties(
    List<String> failureQueues,
    String from,
    String recipient
) {}
