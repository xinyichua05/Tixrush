package com.tixrush.ticket;

import com.tixrush.common.NotFoundException;
import com.tixrush.event.Event;
import com.tixrush.event.EventRepository;
import com.tixrush.event.TicketType;
import com.tixrush.event.TicketTypeRepository;
import com.tixrush.order.Order;
import com.tixrush.order.OrderRepository;
import com.tixrush.seat.SeatLabel;
import com.tixrush.seat.SeatRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Turns a paid order into real tickets: one per person, each with its own random code and a signed QR.
 *
 * ensureIssued is idempotent (UNIQUE (order_id, seq) + ON CONFLICT DO NOTHING), so it's safe to call
 * from every place that might be first: the moment an order is paid (test button or Stripe), and when
 * someone looks at their tickets (covers orders paid before tickets existed).
 */
@Service
public class TicketService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();

    private final TicketRepository tickets;
    private final TicketSigner signer;
    private final OrderRepository orderRepository;
    private final EventRepository eventRepository;
    private final SeatRepository seatRepository;
    private final TicketTypeRepository ticketTypeRepository;

    public TicketService(TicketRepository tickets, TicketSigner signer, OrderRepository orderRepository,
                         EventRepository eventRepository, SeatRepository seatRepository,
                         TicketTypeRepository ticketTypeRepository) {
        this.tickets = tickets;
        this.signer = signer;
        this.orderRepository = orderRepository;
        this.eventRepository = eventRepository;
        this.seatRepository = seatRepository;
        this.ticketTypeRepository = ticketTypeRepository;
    }

    /**
     * Gets tickets: a paid (or old-style confirmed) order, made through the normal buy path (it has a
     * reservation id), for a real show. Practice rush orders never do: they can't get anyone in.
     */
    public boolean getsTickets(Order order) {
        boolean paid = Order.PAID.equals(order.getStatus()) || Order.CONFIRMED.equals(order.getStatus());
        return paid && order.getReservationId() != null
                && !eventRepository.findById(order.getEventId()).map(Event::isPractice).orElse(true);
    }

    /** Creates the order's missing tickets (none, if they all exist). Call inside a transaction. */
    public void ensureIssued(Order order) {
        if (!getsTickets(order) || tickets.countForOrder(order.getId()) >= order.getQuantity()) {
            return;
        }
        // Numbered seats in seat order: ticket 1 gets the first seat, and so on.
        List<Long> seatIds = seatRepository.seatIdsOf(order.getReservationId());
        for (int seq = 1; seq <= order.getQuantity(); seq++) {
            Long seatId = seq <= seatIds.size() ? seatIds.get(seq - 1) : null;
            tickets.insertIfAbsent(order.getId(), seq, order.getEventId(), seatId, newCode());
        }
    }

    /** Your tickets for one of your orders (empty while it's unpaid). */
    @Transactional
    public List<TicketResponse> myTickets(UUID reservationId, Long userId) {
        Order order = orderRepository.findByReservationIdAndUserId(reservationId, userId)
                .orElseThrow(() -> new NotFoundException("We couldn't find that order."));
        if (!getsTickets(order)) {
            return List.of();
        }
        ensureIssued(order);
        return tickets.forOrder(order.getId()).stream().map(this::toResponse).toList();
    }

    /** Your tickets as a PDF, one page each. Empty while the order is unpaid. */
    @Transactional
    public Optional<byte[]> myTicketsPdf(UUID reservationId, Long userId) {
        Order order = orderRepository.findByReservationIdAndUserId(reservationId, userId)
                .orElseThrow(() -> new NotFoundException("We couldn't find that order."));
        return ticketsPdf(order);
    }

    /** The PDF for any paid order (the confirmation email attaches it). Empty if it gets no tickets. */
    @Transactional
    public Optional<byte[]> ticketsPdf(Order order) {
        if (!getsTickets(order)) {
            return Optional.empty();
        }
        ensureIssued(order);
        List<TicketRepository.TicketRow> rows = tickets.forOrder(order.getId());
        Event event = eventRepository.findById(order.getEventId()).orElse(null);
        if (rows.isEmpty() || event == null) {
            return Optional.empty();
        }
        String type = order.getTicketTypeId() == null ? null
                : ticketTypeRepository.findById(order.getTicketTypeId()).map(TicketType::getName).orElse(null);
        List<TicketPdf.Page> pages = rows.stream().map(t -> new TicketPdf.Page(event.getName(), event.getVenue(),
                event.getStartsAt(), type, t.seatRow() == null ? null : "Row " + t.seatRow() + ", Seat " + t.seatNumber(),
                t.seq(), rows.size(), t.code(), signer.sign(t.eventId(), t.code()), order.getReservationId())).toList();
        return Optional.of(TicketPdf.render(pages));
    }

    /** "tixrush-tickets-3f2a9c1b.pdf" */
    public static String pdfFileName(UUID reservationId) {
        return "tixrush-tickets-" + reservationId.toString().substring(0, 8) + ".pdf";
    }

    private TicketResponse toResponse(TicketRepository.TicketRow t) {
        SeatLabel seat = t.seatRow() == null ? null : new SeatLabel(t.seatRow(), t.seatNumber());
        return new TicketResponse(t.seq(), t.code(), signer.sign(t.eventId(), t.code()), t.status(), seat,
                t.usedAt(), t.gate());
    }

    /** 128 random bits, base64url: 22 characters nobody can guess (unlike the row id 1, 2, 3...). */
    static String newCode() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return B64URL.encodeToString(bytes);
    }
}
