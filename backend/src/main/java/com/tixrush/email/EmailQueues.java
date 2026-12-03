package com.tixrush.email;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;

/**
 *   (sign-up, reset, order paid...) ──► [email] ──worker──► Resend
 *                                          │ fails 3x
 *                                          ▼
 *                                     [email.dlq]
 */
public final class EmailQueues {

    public static final String SEND = "tixrush.email";
    public static final String SEND_DLQ = "tixrush.email.dlq";

    private EmailQueues() {
    }

    public static Queue send() {
        return QueueBuilder.durable(SEND).deadLetterExchange("").deadLetterRoutingKey(SEND_DLQ).build();
    }
}
