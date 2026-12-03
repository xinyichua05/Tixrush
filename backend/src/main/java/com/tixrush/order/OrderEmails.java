package com.tixrush.order;

import com.tixrush.common.MalaysiaTime;
import com.tixrush.email.EmailKind;
import com.tixrush.email.EmailProperties;
import com.tixrush.email.EmailPublisher;
import com.tixrush.email.EmailRequested;
import com.tixrush.event.Event;
import com.tixrush.event.EventRepository;
import com.tixrush.user.User;
import com.tixrush.user.UserRepository;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The emails about an order: "here are your tickets" and "2 minutes left to pay".
 *
 * Practice-rush orders never get email (they are a game, and the bots have no inbox).
 * Each email has a fixed idempotency key per order, so however many times it's triggered
 * (test button + Stripe webhook + background check), Resend sends it once.
 */
@Component
public class OrderEmails {

    private final EmailPublisher emails;
    private final EmailProperties props;
    private final EventRepository eventRepository;
    private final UserRepository userRepository;

    public OrderEmails(EmailPublisher emails, EmailProperties props, EventRepository eventRepository,
                       UserRepository userRepository) {
        this.emails = emails;
        this.props = props;
        this.eventRepository = eventRepository;
        this.userRepository = userRepository;
    }

    /** The order was just paid: email the tickets (the PDF is made by the email worker). Sent after commit. */
    public void orderConfirmed(Order order) {
        realShowAndBuyer(order).ifPresent(sb -> emails.sendAfterCommit(new EmailRequested(
                EmailKind.ORDER_CONFIRMED, sb.email(),
                Map.of("reservationId", order.getReservationId().toString(),
                        "event", sb.event().getName(),
                        "when", MalaysiaTime.dateTime(sb.event().getStartsAt()),
                        "venue", Objects.requireNonNullElse(sb.event().getVenue(), ""),
                        "tickets", String.valueOf(order.getQuantity()),
                        "link", props.site() + "/my-tickets"),
                "order-confirmed-" + order.getReservationId())));
    }

    /** Still unpaid near the end of the hold: "pay now or they go back on sale". */
    public void holdExpiring(Order order) {
        realShowAndBuyer(order).ifPresent(sb -> emails.sendAfterCommit(new EmailRequested(
                EmailKind.HOLD_EXPIRING, sb.email(),
                Map.of("event", sb.event().getName(),
                        "deadline", MalaysiaTime.time(order.getExpiresAt()),
                        "link", props.site() + "/orders/" + order.getReservationId()),
                "hold-reminder-" + order.getReservationId())));
    }

    private record ShowAndBuyer(Event event, String email) {
    }

    private Optional<ShowAndBuyer> realShowAndBuyer(Order order) {
        if (order.getReservationId() == null) {
            return Optional.empty();
        }
        Optional<Event> event = eventRepository.findById(order.getEventId()).filter(e -> !e.isPractice());
        Optional<String> email = userRepository.findById(order.getUserId()).map(User::getEmail);
        return event.isPresent() && email.isPresent()
                ? Optional.of(new ShowAndBuyer(event.get(), email.get()))
                : Optional.empty();
    }
}
