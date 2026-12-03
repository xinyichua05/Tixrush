package com.tixrush.email;

import java.util.Map;

/**
 * The message on the email queue: "please send this kind of email to this person".
 *
 * Only the facts travel (a code, an order id), not the finished email: the worker builds the
 * email when it sends it, so a message stuck in the queue during a deploy still gets today's
 * template, and attachments (PDF tickets) are never stuffed into RabbitMQ.
 *
 * idempotencyKey: the same key = the same email. Resend refuses to send a key twice (24 h), so a
 * RabbitMQ redelivery (worker crashed after sending, before acking) can't email someone twice.
 */
public record EmailRequested(EmailKind kind, String to, Map<String, String> params, String idempotencyKey) {

    public String param(String name) {
        return params == null ? null : params.get(name);
    }
}
