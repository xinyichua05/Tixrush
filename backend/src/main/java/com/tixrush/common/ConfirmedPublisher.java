package com.tixrush.common;

import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Sends a message to a RabbitMQ queue and WAITS until RabbitMQ confirms it has stored it.
 *
 * Without the confirm, "send" only means "handed to the network". If the broker crashed a
 * millisecond later, the message would be gone and nobody would know. With publisher confirms +
 * "mandatory", we only carry on after RabbitMQ says "stored in a queue". The cost is one network
 * round trip. Used for orders (OrderPublisher) and emails (EmailPublisher).
 */
@Component
public class ConfirmedPublisher {

    private static final long CONFIRM_TIMEOUT_SECONDS = 5;

    private final RabbitTemplate rabbit;

    public ConfirmedPublisher(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    /**
     * Fire and forget: no waiting for RabbitMQ's confirm. Only for messages that are nice to have
     * (the "2 minutes left" reminder), where saving a network round trip matters more than a rare loss.
     */
    public void sendWithoutWaiting(String queue, Object message) {
        rabbit.convertAndSend("", queue, message);
    }

    /** queue = the queue's name (sent through the default exchange ""). id = shows up in errors/logs. */
    public void send(String queue, Object message, String id) {
        CorrelationData correlation = new CorrelationData(id);
        rabbit.convertAndSend("", queue, message, correlation); // "" = default exchange: routes by queue name
        try {
            CorrelationData.Confirm confirm = correlation.getFuture().get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!confirm.ack()) {
                throw new AmqpException("RabbitMQ refused the message: " + confirm.reason());
            }
            if (correlation.getReturned() != null) { // "mandatory": no queue took it
                throw new AmqpException("No queue named " + queue);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AmqpException("Interrupted while waiting for RabbitMQ", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new AmqpException("No confirm from RabbitMQ within " + CONFIRM_TIMEOUT_SECONDS + "s", e);
        }
    }
}
