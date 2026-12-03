package com.tixrush.ticket;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/** The tickets table, in plain SQL (like SeatRepository): small rows, simple bulk statements. */
@Repository
public class TicketRepository {

    /** One ticket, with its seat label already joined in (null row/number = no numbered seat). */
    public record TicketRow(long id, long orderId, int seq, long eventId, String code, String status,
                            Instant usedAt, String gate, String seatRow, Integer seatNumber) {
    }

    private final JdbcClient jdbc;

    public TicketRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Creates ticket number `seq` of an order, unless it already exists. 1 = created, 0 = was there. */
    public int insertIfAbsent(long orderId, int seq, long eventId, Long seatId, String code) {
        return jdbc.sql("""
                        insert into tickets (order_id, seq, event_id, seat_id, code)
                        values (:orderId, :seq, :eventId, :seatId, :code)
                        on conflict (order_id, seq) do nothing
                        """)
                .param("orderId", orderId).param("seq", seq).param("eventId", eventId)
                .param("seatId", seatId).param("code", code)
                .update();
    }

    public int countForOrder(long orderId) {
        return jdbc.sql("select count(*) from tickets where order_id = :orderId")
                .param("orderId", orderId).query(Integer.class).single();
    }

    /** Everything the gate needs to know about one ticket (by its code), in one query. */
    public record ScanRow(long id, long eventId, int seq, int quantity, String status, String orderStatus,
                          String ticketType, String seatRow, Integer seatNumber, Instant usedAt, String gate,
                          String usedByEmail) {
    }

    public java.util.Optional<ScanRow> findForScan(String code) {
        return jdbc.sql("""
                        select t.id, t.event_id, t.seq, o.quantity, t.status, o.status as order_status,
                               tt.name as ticket_type, s.row_label as seat_row, s.seat_number,
                               t.used_at, t.gate, u.email as used_by_email
                        from tickets t
                        join orders o on o.id = t.order_id
                        left join ticket_types tt on tt.id = o.ticket_type_id
                        left join seats s on s.id = t.seat_id
                        left join users u on u.id = t.used_by
                        where t.code = :code
                        """)
                .param("code", code).query(ScanRow.class).optional();
    }

    /**
     * THE race guard at the door: VALID -> USED, but only if it's still VALID.
     *
     * Two gates scanning the same ticket at the same moment both run this. Postgres locks the row for
     * the first UPDATE; the second waits, then re-checks "status = 'VALID'" on the now-USED row and
     * matches nothing. So exactly one gets 1 (let them in) and the other 0 (already used). The same
     * trick as payIfPending / expireIfPending, and the same idea as "never sell the last seat twice".
     */
    public int markUsed(long ticketId, Long staffUserId, String gate) {
        return jdbc.sql("""
                        update tickets set status = 'USED', used_at = now(), used_by = :staff, gate = :gate
                        where id = :id and status = 'VALID'
                        """)
                .param("id", ticketId).param("staff", staffUserId).param("gate", gate)
                .update();
    }

    public void logScan(Long ticketId, long eventId, String gate, Long staffUserId, String result) {
        jdbc.sql("""
                        insert into ticket_scans (ticket_id, event_id, gate, scanned_by, result)
                        values (:ticketId, :eventId, :gate, :staff, :result)
                        """)
                .param("ticketId", ticketId).param("eventId", eventId).param("gate", gate)
                .param("staff", staffUserId).param("result", result)
                .update();
    }

    /** For one event: how many tickets exist and how many are already in. */
    public record EventCount(long issued, long admitted) {
    }

    public EventCount countForEvent(long eventId) {
        return jdbc.sql("""
                        select count(*) filter (where status <> 'VOID') as issued,
                               count(*) filter (where status = 'USED') as admitted
                        from tickets where event_id = :eventId
                        """)
                .param("eventId", eventId).query(EventCount.class).single();
    }

    /** An order's tickets, ticket 1 first. */
    public List<TicketRow> forOrder(long orderId) {
        return jdbc.sql("""
                        select t.id, t.order_id, t.seq, t.event_id, t.code, t.status, t.used_at, t.gate,
                               s.row_label as seat_row, s.seat_number
                        from tickets t left join seats s on s.id = t.seat_id
                        where t.order_id = :orderId
                        order by t.seq
                        """)
                .param("orderId", orderId)
                .query(TicketRow.class).list();
    }
}
