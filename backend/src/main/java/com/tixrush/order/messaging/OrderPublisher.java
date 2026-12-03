package com.tixrush.order.messaging;

import com.tixrush.common.ConfirmedPublisher;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sends OrderRequested messages and WAITS until RabbitMQ confirms it has them (ConfirmedPublisher).
 *
 * Without the confirm, the buyer could get a 202 "you're in the queue" for a message the broker
 * lost a millisecond later, and no order would ever appear. With publisher confirms + "mandatory",
 * we only answer 202 after RabbitMQ says "stored in a queue".
 */
@Component
public class OrderPublisher {

    private final ConfirmedPublisher publisher;
    private final AmqpAdmin admin;
    private final Set<Long> declaredHoldQueues = ConcurrentHashMap.newKeySet();
    private final Set<Long> declaredRemindQueues = ConcurrentHashMap.newKeySet();

    public OrderPublisher(ConfirmedPublisher publisher, AmqpAdmin admin) {
        this.publisher = publisher;
        this.admin = admin;
    }

    /** Step 1: "please create this order". */
    public void sendToCreateQueue(OrderRequested message) {
        publisher.send(OrderQueues.CREATE, message, message.reservationId().toString());
    }

    /** Step 2: start the payment timer. The hold queue is declared on first use for this duration. */
    public void sendToHoldQueue(OrderRequested message) {
        ensureHoldQueue(message.holdSeconds());
        publisher.send(OrderQueues.holdName(message.holdSeconds()), message, message.reservationId().toString());
    }

    /**
     * Step 2b: the "2 minutes left" timer (holds over 150 s only). Best effort: no waiting for the
     * confirm, so the order worker isn't slowed down. A lost reminder just means no email.
     */
    public void sendToReminderQueue(OrderRequested message) {
        long delay = OrderQueues.reminderDelay(message.holdSeconds());
        if (delay <= 0) {
            return;
        }
        if (declaredRemindQueues.add(delay)) {
            try {
                admin.declareQueue(OrderQueues.remindAfter(delay));
            } catch (RuntimeException e) {
                declaredRemindQueues.remove(delay);
                throw e;
            }
        }
        publisher.sendWithoutWaiting(OrderQueues.remindName(delay), message);
    }

    /**
     * Declares the hold queue for this duration once (a no-op if it already exists).
     * Declaring on CloudAMQP takes a moment, so the Live Rush demo calls this before the sale opens.
     */
    public void ensureHoldQueue(long seconds) {
        if (declaredHoldQueues.add(seconds)) {
            try {
                admin.declareQueue(OrderQueues.hold(seconds)); // no-op if it already exists
            } catch (RuntimeException e) {
                declaredHoldQueues.remove(seconds);
                throw e;
            }
        }
    }
}
