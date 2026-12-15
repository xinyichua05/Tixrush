package com.tixrush.gate;

import com.tixrush.common.BusinessMetrics;
import com.tixrush.common.NotFoundException;
import com.tixrush.order.Order;
import com.tixrush.seat.SeatLabel;
import com.tixrush.ticket.TicketRepository;
import com.tixrush.ticket.TicketSigner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The door. A staff member's phone scans a QR code and asks: may this person come in?
 *
 *   1. Is it really our ticket?        signature check (no database needed)   -> INVALID
 *   2. Is it for THIS show?            the signed event id                    -> WRONG_EVENT
 *   3. Is the ticket still good?       order paid, ticket not void            -> VOID
 *   4. First time through?             one conditional UPDATE (the race guard) -> ADMITTED / ALREADY_USED
 *
 * Every scan is written to ticket_scans, whatever the answer.
 */
@Service
public class GateService {

    public enum Result { ADMITTED, ALREADY_USED, WRONG_EVENT, VOID, INVALID }

    /** What the gate screen shows. Ticket details are null for INVALID. */
    public record ScanResponse(Result result, String message, Integer seq, Integer quantity, String ticketType,
                               SeatLabel seat, Instant usedAt, String gate, String usedBy) {

        static ScanResponse of(Result result, String message) {
            return new ScanResponse(result, message, null, null, null, null, null, null, null);
        }

        static ScanResponse of(Result result, String message, TicketRepository.ScanRow t) {
            SeatLabel seat = t.seatRow() == null ? null : new SeatLabel(t.seatRow(), t.seatNumber());
            return new ScanResponse(result, message, t.seq(), t.quantity(), t.ticketType(), seat, t.usedAt(), t.gate(),
                    t.usedByEmail());
        }
    }

    public record GateEvent(Long id, String name, String venue, Instant startsAt) {
    }

    public record GateStats(long issued, long admitted) {
    }

    private final TicketSigner signer;
    private final TicketRepository tickets;
    private final JdbcClient jdbc;
    private final BusinessMetrics metrics;

    public GateService(TicketSigner signer, TicketRepository tickets, JdbcClient jdbc, BusinessMetrics metrics) {
        this.metrics = metrics;
        this.signer = signer;
        this.tickets = tickets;
        this.jdbc = jdbc;
    }

    @Transactional
    public ScanResponse scan(String payload, long eventId, String gate, Long staffUserId) {
        ScanResponse response = check(payload, eventId, gate, staffUserId);
        metrics.gateScan(response.result().name()); // admitted / already used / ... per second, on the dashboard
        return response;
    }

    private ScanResponse check(String payload, long eventId, String gate, Long staffUserId) {
        String gateName = gate.trim();
        Optional<TicketSigner.Verified> verified = signer.verify(payload);
        if (verified.isEmpty()) {
            tickets.logScan(null, eventId, gateName, staffUserId, Result.INVALID.name());
            return ScanResponse.of(Result.INVALID, "Not a TixRush ticket (or it was altered).");
        }
        Optional<TicketRepository.ScanRow> found = tickets.findForScan(verified.get().code());
        if (found.isEmpty()) {
            // Correctly signed, but the ticket is gone (e.g. the event's orders were reset).
            tickets.logScan(null, eventId, gateName, staffUserId, Result.INVALID.name());
            return ScanResponse.of(Result.INVALID, "This ticket doesn't exist any more.");
        }
        TicketRepository.ScanRow t = found.get();
        if (verified.get().eventId() != eventId) {
            tickets.logScan(t.id(), eventId, gateName, staffUserId, Result.WRONG_EVENT.name());
            return ScanResponse.of(Result.WRONG_EVENT, "This ticket is for a different show.", t);
        }
        boolean paid = Order.PAID.equals(t.orderStatus()) || Order.CONFIRMED.equals(t.orderStatus());
        if (!paid || "VOID".equals(t.status())) {
            tickets.logScan(t.id(), eventId, gateName, staffUserId, Result.VOID.name());
            return ScanResponse.of(Result.VOID, "This ticket is no longer valid.", t);
        }

        if (tickets.markUsed(t.id(), staffUserId, gateName) == 1) {
            tickets.logScan(t.id(), eventId, gateName, staffUserId, Result.ADMITTED.name());
            return ScanResponse.of(Result.ADMITTED, "Welcome in!", tickets.findForScan(verified.get().code()).orElse(t));
        }
        // Someone (maybe another gate, a millisecond ago) already let this ticket in. Show when and where.
        TicketRepository.ScanRow first = tickets.findForScan(verified.get().code()).orElse(t);
        tickets.logScan(t.id(), eventId, gateName, staffUserId, Result.ALREADY_USED.name());
        return ScanResponse.of(Result.ALREADY_USED, "Already scanned in.", first);
    }

    /** Shows the gates can scan for: real (not practice) events from 12 hours ago onwards, soonest first. */
    @Transactional(readOnly = true)
    public List<GateEvent> events() {
        return jdbc.sql("""
                        select id, name, venue, starts_at from events
                        where practice = false and starts_at > now() - interval '12 hours'
                        order by starts_at limit 30
                        """)
                .query(GateEvent.class).list();
    }

    @Transactional(readOnly = true)
    public GateStats stats(long eventId) {
        boolean exists = jdbc.sql("select exists (select 1 from events where id = :id)").param("id", eventId)
                .query(Boolean.class).single();
        if (!exists) {
            throw new NotFoundException("Event not found");
        }
        TicketRepository.EventCount c = tickets.countForEvent(eventId);
        return new GateStats(c.issued(), c.admitted());
    }
}
