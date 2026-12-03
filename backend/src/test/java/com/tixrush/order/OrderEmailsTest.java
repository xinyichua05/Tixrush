package com.tixrush.order;

import com.tixrush.TestcontainersConfiguration;
import com.tixrush.email.EmailKind;
import com.tixrush.email.EmailRequested;
import com.tixrush.email.OutgoingEmail;
import com.tixrush.email.RecordingEmailPublisher;
import com.tixrush.event.Event;
import com.tixrush.event.EventRepository;
import com.tixrush.order.messaging.HoldReminderListener;
import com.tixrush.order.messaging.OrderQueues;
import com.tixrush.order.messaging.OrderRequested;
import com.tixrush.ticket.TicketPdfAttachment;
import com.tixrush.user.Role;
import com.tixrush.user.User;
import com.tixrush.user.UserRepository;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * After payment: the confirmation email (with the PDF tickets) and the PDF download.
 * Before payment: the "2 minutes left" reminder. Database only (rolled back); emails are recorded.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class OrderEmailsTest {

    @TestConfiguration
    static class RecordEmails {
        @Bean
        @Primary
        RecordingEmailPublisher recordingEmailPublisher() {
            return new RecordingEmailPublisher();
        }
    }

    @Autowired RecordingEmailPublisher emails;
    @Autowired OrderService orderService;
    @Autowired OrderRepository orderRepository;
    @Autowired EventRepository eventRepository;
    @Autowired UserRepository userRepository;
    @Autowired TicketPdfAttachment pdfAttachment;
    @Autowired HoldReminderListener reminderListener;
    @Autowired MockMvc mockMvc;
    @Autowired JdbcClient jdbc;

    private Long ownerId;
    private String ownerEmail;

    @BeforeEach
    void setUp() {
        ownerEmail = "fan-" + UUID.randomUUID() + "@test.local";
        ownerId = userRepository.save(new User(ownerEmail, "x", Role.USER)).getId();
    }

    // ------------------------------------------------------------------ confirmation + PDF

    @Test
    void paying_emailsTheTickets_withThePdfAttached() throws Exception {
        Long eventId = event(false);
        UUID reservation = order(eventId, ticketType(eventId), 2, 10);

        orderService.pay(reservation, ownerId);

        EmailRequested email = emails.last(EmailKind.ORDER_CONFIRMED, ownerEmail);
        assertThat(email.idempotencyKey()).isEqualTo("order-confirmed-" + reservation);
        assertThat(email.param("tickets")).isEqualTo("2");
        assertThat(email.param("venue")).isEqualTo("Test Hall");
        assertThat(email.param("link")).isEqualTo("http://localhost:5173/my-tickets");

        List<OutgoingEmail.Attachment> files = pdfAttachment.attachmentsFor(email);
        assertThat(files).singleElement().satisfies(f -> {
            assertThat(f.filename()).isEqualTo("tixrush-tickets-" + reservation.toString().substring(0, 8) + ".pdf");
            assertThat(f.contentType()).isEqualTo("application/pdf");
            assertThat(pages(f.content())).isEqualTo(2);
        });
    }

    @Test
    void practiceOrders_getNoEmail() {
        Long practiceId = event(true);
        UUID reservation = order(practiceId, ticketType(practiceId), 1, 10);

        orderService.pay(reservation, ownerId);

        assertThat(emails.count(EmailKind.ORDER_CONFIRMED, ownerEmail)).isZero();
    }

    @Test
    void pdfDownload_onlyOnceThePaidOrderHasTickets() throws Exception {
        Long eventId = event(false);
        UUID reservation = order(eventId, ticketType(eventId), 3, 10);

        mockMvc.perform(get("/api/orders/" + reservation + "/tickets.pdf").with(jwt().jwt(j -> j.subject(ownerId.toString()))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No tickets yet: they appear once the order is paid."));

        orderService.pay(reservation, ownerId);
        byte[] pdf = mockMvc.perform(get("/api/orders/" + reservation + "/tickets.pdf")
                        .with(jwt().jwt(j -> j.subject(ownerId.toString()))))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"tixrush-tickets-"
                        + reservation.toString().substring(0, 8) + ".pdf\""))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(pages(pdf)).isEqualTo(3);

        // Someone else's order: not found, as if it didn't exist.
        mockMvc.perform(get("/api/orders/" + reservation + "/tickets.pdf").with(jwt().jwt(j -> j.subject("999999"))))
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ "2 minutes left"

    @Test
    void reminder_goesToAnUnpaidOrder() {
        Long eventId = event(false);
        UUID reservation = order(eventId, ticketType(eventId), 1, 2);

        reminderListener.onReminder(message(reservation, eventId));

        EmailRequested email = emails.last(EmailKind.HOLD_EXPIRING, ownerEmail);
        assertThat(email.idempotencyKey()).isEqualTo("hold-reminder-" + reservation);
        assertThat(email.param("link")).isEqualTo("http://localhost:5173/orders/" + reservation);
        assertThat(email.param("deadline")).matches("\\d{1,2}:\\d{2} [AP]M");
    }

    @Test
    void reminder_isSkipped_whenPaid_cancelled_almostOver_orPractice() {
        Long eventId = event(false);
        long typeId = ticketType(eventId);
        UUID paid = order(eventId, typeId, 1, 2);
        orderService.pay(paid, ownerId);
        UUID cancelled = order(eventId, typeId, 1, 2);
        orderService.cancel(cancelled, ownerId);
        UUID almostOver = order(eventId, typeId, 1, 0); // 0 minutes: expires right now
        Long practiceId = event(true);
        UUID practice = order(practiceId, ticketType(practiceId), 1, 2);

        for (UUID r : List.of(paid, cancelled, almostOver)) {
            reminderListener.onReminder(message(r, eventId));
        }
        reminderListener.onReminder(message(practice, practiceId));

        assertThat(emails.count(EmailKind.HOLD_EXPIRING, ownerEmail)).isZero();
    }

    @Test
    void reminderTimer_twoMinutesBeforeTheEnd_onlyForLongHolds() {
        assertThat(OrderQueues.reminderDelay(600)).isEqualTo(480);
        assertThat(OrderQueues.reminderDelay(180)).isEqualTo(60);
        assertThat(OrderQueues.reminderDelay(150)).isEqualTo(-1); // Live Rush style short hold: no reminder
        assertThat(OrderQueues.reminderDelay(60)).isEqualTo(-1);
    }

    // ------------------------------------------------------------------ helpers

    private static int pages(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return doc.getNumberOfPages();
        }
    }

    private OrderRequested message(UUID reservation, Long eventId) {
        Instant now = Instant.now();
        return new OrderRequested(reservation, eventId, ownerId, "queue", now, now.plusSeconds(120), 600);
    }

    private Long event(boolean practice) {
        Instant now = Instant.now();
        Event e = new Event("Email Test " + UUID.randomUUID(), "Test Hall", now.plus(30, ChronoUnit.DAYS),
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

    /** A held (PENDING_PAYMENT) order that expires in `minutes`, as the queue worker would create it. */
    private UUID order(Long eventId, long typeId, int quantity, int minutes) {
        UUID reservation = UUID.randomUUID();
        Instant now = Instant.now();
        orderRepository.insertPendingTicketsIfAbsent(reservation, eventId, ownerId, "queue",
                now.plus(minutes, ChronoUnit.MINUTES), now, typeId, quantity);
        return reservation;
    }
}
