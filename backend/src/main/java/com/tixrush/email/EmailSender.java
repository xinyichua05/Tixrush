package com.tixrush.email;

/**
 * Something that can deliver an email. ResendEmailSender does it for real; LogEmailSender only prints
 * it (no RESEND_API_KEY, e.g. on your laptop); tests use a recording fake.
 */
public interface EmailSender {

    /**
     * idempotencyKey: sending the same key twice must not deliver twice.
     * Throw to make RabbitMQ retry (3 times, then the message goes to the dead letter queue).
     */
    void send(OutgoingEmail email, String idempotencyKey);
}
