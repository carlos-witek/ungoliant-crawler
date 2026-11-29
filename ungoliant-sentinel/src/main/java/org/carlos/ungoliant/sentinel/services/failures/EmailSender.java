package org.carlos.ungoliant.sentinel.services.failures;

import lombok.extern.slf4j.Slf4j;

/**
 * Delivers an email to a human. No mail server is configured for this project,
 * so the email is written to the log instead of being sent; real delivery
 * (SMTP, SES) would replace the body of {@link #send}.
 */
@Slf4j
public class EmailSender {

    public void send(final Email email) {
        log.info("""
                Email (logged, not sent)
                From:    {}
                To:      {}
                Subject: {}

                {}""", email.from(), email.to(), email.subject(), email.body());
    }
}
