package org.carlos.ungoliant.sentinel.services.failures;

public record Email(
    String from,
    String to,
    String subject,
    String body
) {}
