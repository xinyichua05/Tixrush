package com.tixrush.order.messaging;

import com.tixrush.order.Order;
import com.tixrush.order.OrderEmails;
import com.tixrush.order.OrderRepository;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Background worker #3: 2 minutes before a hold ends, nudge the buyer if they still haven't paid.
 *
 * Skipped when the order was paid or cancelled meanwhile, or when there's almost no time left
 * anyway (a reminder arriving 10 seconds before the end would only frustrate). Practice orders are
 * skipped by OrderEmails.
 */
@Component
public class HoldReminderListener {

    /** Less time than this left = too late to be useful. */
    static final Duration MIN_TIME_LEFT = Duration.ofSeconds(30);

    private final OrderRepository orderRepository;
    private final OrderEmails orderEmails;

    public HoldReminderListener(OrderRepository orderRepository, OrderEmails orderEmails) {
        this.orderRepository = orderRepository;
        this.orderEmails = orderEmails;
    }

    @RabbitListener(queues = OrderQueues.REMINDER, concurrency = "1-2")
    public void onReminder(OrderRequested message) {
        orderRepository.findByReservationId(message.reservationId())
                .filter(o -> Order.PENDING_PAYMENT.equals(o.getStatus()))
                .filter(o -> o.getExpiresAt() != null
                        && Duration.between(Instant.now(), o.getExpiresAt()).compareTo(MIN_TIME_LEFT) > 0)
                .ifPresent(orderEmails::holdExpiring);
    }
}
