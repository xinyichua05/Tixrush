package com.tixrush.ticket;

import com.tixrush.TestcontainersConfiguration;
import com.tixrush.event.Event;
import com.tixrush.event.EventRepository;
import com.tixrush.order.Order;
import com.tixrush.order.OrderRepository;
import com.tixrush.order.OrderService;
import com.tixrush.seat.SeatLabel;
import com.tixrush.seat.SeatRepository;
import com.tixrush.user.Role;
import com.tixrush.user.User;
import com.tixrush.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A paid order becomes real, signed e-tickets: one per person, created once. Database only (rolled back). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class TicketIssuingTest {

    @Autowired OrderService orderService;
    @Autowired OrderRepository orderRepository;
    @Autowired EventRepository eventRepository;
    @Autowired UserRepository userRepository;
    @Autowired SeatRepository seatRepository;
    @Autowired TicketService ticketService;
    @Autowired TicketSigner signer;
    @Autowired JdbcClient jdbc;

    private Long ownerId;

    @BeforeEach
    void setUp() {
        ownerId = userRepository.save(new User("fan-" + UUID.randomUUID() + "@test.local", "x", Role.USER)).getId();
    }

    @Test
    void unpaidOrder_hasNoTickets() {
        UUID reservation = order(event(false), null, 2);

        assertThat(ticketService.myTickets(reservation, ownerId)).isEmpty();
    }

    @Test
    void paying_createsOneSignedTicketPerPerson() {
        Long eventId = event(false);
        UUID reservation = order(eventId, ticketType(eventId), 3);

        orderService.pay(reservation, ownerId);
        List<TicketResponse> tickets = ticketService.myTickets(reservation, ownerId);

        assertThat(tickets).extracting(TicketResponse::seq).containsExactly(1, 2, 3);
        assertThat(tickets).extracting(TicketResponse::code).doesNotHaveDuplicates();
        assertThat(tickets).allSatisfy(t -> {
            assertThat(t.status()).isEqualTo("VALID");
            assertThat(signer.verify(t.qr())).contains(new TicketSigner.Verified(eventId, t.code()));
        });
    }

    @Test
    void lookingAgain_neverCreatesMoreOrNewCodes() {
        Long eventId = event(false);
        UUID reservation = order(eventId, ticketType(eventId), 2);
        orderService.pay(reservation, ownerId);

        List<String> first = ticketService.myTickets(reservation, ownerId).stream().map(TicketResponse::code).toList();
        List<String> second = ticketService.myTickets(reservation, ownerId).stream().map(TicketResponse::code).toList();

        assertThat(second).isEqualTo(first).hasSize(2);
    }

    @Test
    void numberedSeats_goToTheTicketsInSeatOrder() {
        Long eventId = event(false);
        long typeId = ticketType(eventId);
        seatRepository.generate(typeId, 1, 4); // row A, seats 1-4
        List<Long> seats = jdbc.sql("select id from seats where ticket_type_id = :t order by seat_number")
                .param("t", typeId).query(Long.class).list();
        UUID reservation = order(eventId, typeId, 2);
        seatRepository.assign(reservation, typeId, List.of(seats.get(2), seats.get(1))); // A3 and A2

        orderService.pay(reservation, ownerId);

        assertThat(ticketService.myTickets(reservation, ownerId)).extracting(TicketResponse::seat)
                .containsExactly(new SeatLabel("A", 2), new SeatLabel("A", 3));
    }

    @Test
    void practiceRushOrders_neverGetTickets() {
        Long practiceId = event(true);
        UUID reservation = order(practiceId, ticketType(practiceId), 1);

        orderService.pay(reservation, ownerId);

        assertThat(orderRepository.findByReservationId(reservation)).get().extracting(Order::getStatus).isEqualTo(Order.PAID);
        assertThat(ticketService.myTickets(reservation, ownerId)).isEmpty();
    }

    // ---------------------------------------------------------------- helpers

    private Long event(boolean practice) {
        Instant now = Instant.now();
        Event e = new Event("Ticket Test " + UUID.randomUUID(), "Test Hall", now.plus(30, ChronoUnit.DAYS),
                now.minus(1, ChronoUnit.DAYS), 100);
        if (practice) {
            e.markPractice();
        }
        return eventRepository.saveAndFlush(e).getId();
    }

    private long ticketType(Long eventId) {
        return jdbc.sql("""
                        insert into ticket_types (event_id, name, price, total_tickets, available_tickets, sort_order)
                        values (:e, 'CAT 1', 100.00, 50, 50, 0) returning id
                        """)
                .param("e", eventId).query(Long.class).single();
    }

    /** A held (PENDING_PAYMENT) order, as the queue worker would create it. typeId null = old single pool. */
    private UUID order(Long eventId, Long typeId, int quantity) {
        UUID reservation = UUID.randomUUID();
        Instant now = Instant.now();
        Instant expires = now.plus(10, ChronoUnit.MINUTES);
        if (typeId == null) {
            orderRepository.insertPendingIfAbsent(reservation, eventId, ownerId, "queue", expires, now);
        } else {
            orderRepository.insertPendingTicketsIfAbsent(reservation, eventId, ownerId, "queue", expires, now, typeId, quantity);
        }
        return reservation;
    }
}
