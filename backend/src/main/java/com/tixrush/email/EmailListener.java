package com.tixrush.email;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Background worker: takes emails off the queue, builds them and hands them to the sender.
 * If sending fails, Spring retries (3 attempts, see application.yml), then the message goes to
 * tixrush.email.dlq instead of being lost.
 *
 * concurrency 1-3: email is never urgent to the millisecond, and Resend's free plan allows only a
 * few requests per second.
 */
@Component
public class EmailListener {

    private final EmailComposer composer;
    private final EmailSender sender;

    public EmailListener(EmailComposer composer, EmailSender sender) {
        this.composer = composer;
        this.sender = sender;
    }

    @RabbitListener(queues = EmailQueues.SEND, concurrency = "1-3")
    public void onEmail(EmailRequested email) {
        sender.send(composer.compose(email), email.idempotencyKey());
    }
}
