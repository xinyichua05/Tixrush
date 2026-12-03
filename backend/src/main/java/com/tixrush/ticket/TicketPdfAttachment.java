package com.tixrush.ticket;

import com.tixrush.email.EmailAttachments;
import com.tixrush.email.EmailKind;
import com.tixrush.email.EmailRequested;
import com.tixrush.email.OutgoingEmail;
import com.tixrush.order.OrderRepository;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** Attaches the PDF tickets to the "here are your tickets" email, made fresh when the email is sent. */
@Component
public class TicketPdfAttachment implements EmailAttachments {

    private final OrderRepository orderRepository;
    private final TicketService ticketService;

    public TicketPdfAttachment(OrderRepository orderRepository, TicketService ticketService) {
        this.orderRepository = orderRepository;
        this.ticketService = ticketService;
    }

    @Override
    public List<OutgoingEmail.Attachment> attachmentsFor(EmailRequested email) {
        if (email.kind() != EmailKind.ORDER_CONFIRMED) {
            return List.of();
        }
        UUID reservationId = UUID.fromString(email.param("reservationId"));
        return orderRepository.findByReservationId(reservationId)
                .flatMap(ticketService::ticketsPdf)
                .map(pdf -> List.of(new OutgoingEmail.Attachment(TicketService.pdfFileName(reservationId), "application/pdf", pdf)))
                .orElse(List.of());
    }
}
