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
