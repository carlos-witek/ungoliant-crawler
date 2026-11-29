package org.carlos.ungoliant.sentinel.config;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where to find AWS. {@code endpoint} is set when talking to LocalStack and
 * left empty for real AWS.
 */
@ConfigurationProperties("aws")
public record AwsProperties(
    String region,
    URI endpoint,
    String bucket
) {}
