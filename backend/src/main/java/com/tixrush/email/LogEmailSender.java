package com.tixrush.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * No RESEND_API_KEY: emails are printed in the backend console instead of sent.
 * Locally that's all you need: the sign-up code and the reset link show up right there.
 */
public class LogEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(LogEmailSender.class);

    @Override
    public void send(OutgoingEmail email, String idempotencyKey) {
        log.info("""

                ===== EMAIL (not sent: no RESEND_API_KEY) =====
                To:      {}
                Subject: {}{}

                {}
                ===============================================""",
                email.to(), email.subject(),
                email.attachments().isEmpty() ? "" : "\nFiles:   " + email.attachments().stream()
                        .map(a -> a.filename() + " (" + a.content().length / 1024 + " KB)").toList(),
                email.text().strip());
    }
}
