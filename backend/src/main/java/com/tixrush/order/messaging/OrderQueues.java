package com.tixrush.order.messaging;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;

/**
 * The queue names and shapes, in one place.
 *
 *   buy ──► [create] ──worker──► INSERT order ──► [hold.600s] ──(TTL runs out)──► [expired] ──worker──► unpaid? release ticket
 *              │ fails 3x                                                              │ fails 3x
 *              ▼                                                                       ▼
 *        [create.dlq]                                                           [expired.dlq]
 *
 * Plus the reminder, a second timer that runs out 2 minutes before the hold does:
 *
 *   ... ──► [remind.480s] ──(TTL runs out)──► [reminder] ──worker──► still unpaid? email "2 minutes left"
 *
 * We send straight to queues through RabbitMQ's built-in "default exchange" (exchange name ""),
 * which routes a message to the queue whose name equals the routing key. Simple and enough here.
 */
public final class OrderQueues {

    public static final String CREATE = "tixrush.orders.create";
    public static final String CREATE_DLQ = "tixrush.orders.create.dlq";
    public static final String EXPIRED = "tixrush.orders.expired";
    public static final String EXPIRED_DLQ = "tixrush.orders.expired.dlq";
    public static final String REMINDER = "tixrush.orders.reminder";
    public static final String REMINDER_DLQ = "tixrush.orders.reminder.dlq";
    private static final String HOLD_PREFIX = "tixrush.orders.hold.";
    private static final String REMIND_PREFIX = "tixrush.orders.remind.";

    /** The reminder goes out this long before the hold ends... */
    public static final long REMIND_BEFORE_SECONDS = 120;
    /** ...but only for holds longer than this (a 1-minute Live Rush hold needs no reminder). */
    public static final long REMIND_MIN_HOLD_SECONDS = 150;

    private OrderQueues() {
    }

    /** "Dead letter queue": messages that failed 3 times are parked here so nothing is silently lost. */
    public static Queue create() {
        return QueueBuilder.durable(CREATE).deadLetterExchange("").deadLetterRoutingKey(CREATE_DLQ).build();
    }

    public static Queue expired() {
        return QueueBuilder.durable(EXPIRED).deadLetterExchange("").deadLetterRoutingKey(EXPIRED_DLQ).build();
    }

    /**
     * The payment timer. Nobody consumes this queue. Every message waits here for `seconds`
     * (x-message-ttl), then RabbitMQ "dead-letters" it into the EXPIRED queue.
     *
     * The duration is part of the name: RabbitMQ refuses to redeclare a queue with different
     * settings, so "hold.600s" and "hold.30s" are simply two different queues.
     */
    public static Queue hold(long seconds) {
        return QueueBuilder.durable(holdName(seconds))
                .ttl((int) Math.min(Integer.MAX_VALUE, seconds * 1000))
                .deadLetterExchange("")
                .deadLetterRoutingKey(EXPIRED)
                .build();
    }

    public static String holdName(long seconds) {
        return HOLD_PREFIX + seconds + "s";
    }

    public static Queue reminder() {
        return QueueBuilder.durable(REMINDER).deadLetterExchange("").deadLetterRoutingKey(REMINDER_DLQ).build();
    }

    /** Like hold(), but the message dead-letters into REMINDER after `seconds`. */
    public static Queue remindAfter(long seconds) {
        return QueueBuilder.durable(remindName(seconds))
                .ttl((int) Math.min(Integer.MAX_VALUE, seconds * 1000))
                .deadLetterExchange("")
                .deadLetterRoutingKey(REMINDER)
                .build();
    }

    public static String remindName(long seconds) {
        return REMIND_PREFIX + seconds + "s";
    }

    /** Seconds until the reminder for this hold, or -1 = no reminder (hold too short). */
    public static long reminderDelay(long holdSeconds) {
        return holdSeconds > REMIND_MIN_HOLD_SECONDS ? holdSeconds - REMIND_BEFORE_SECONDS : -1;
    }
}
