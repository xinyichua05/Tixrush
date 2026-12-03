package com.tixrush.email;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Background worker: takes emails off the queue, builds them (plus any files, e.g. the PDF tickets)
 * and hands them to the sender. If sending fails, Spring retries (3 attempts, see application.yml),
 * then the message goes to tixrush.email.dlq instead of being lost.
 *
 * concurrency 1-3: email is never urgent to the millisecond, and Resend's free plan allows only a
 * few requests per second.
 */
@Component
public class EmailListener {

    private final EmailComposer composer;
    private final EmailSender sender;
    private final List<EmailAttachments> attachmentSources;

    public EmailListener(EmailComposer composer, EmailSender sender, List<EmailAttachments> attachmentSources) {
        this.composer = composer;
        this.sender = sender;
        this.attachmentSources = attachmentSources;
    }

    @RabbitListener(queues = EmailQueues.SEND, concurrency = "1-3")
    public void onEmail(EmailRequested request) {
        OutgoingEmail email = composer.compose(request);
        List<OutgoingEmail.Attachment> files = new ArrayList<>(email.attachments());
        for (EmailAttachments source : attachmentSources) {
            files.addAll(source.attachmentsFor(request));
        }
        sender.send(new OutgoingEmail(email.to(), email.subject(), email.html(), email.text(), files),
                request.idempotencyKey());
    }
}
