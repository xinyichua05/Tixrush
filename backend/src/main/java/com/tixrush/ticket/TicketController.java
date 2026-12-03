package com.tixrush.ticket;

import com.tixrush.common.NotFoundException;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Under /api/orders/**, so any logged-in user, own orders only:
 *   GET /api/orders/{reservationId}/tickets     -> the e-tickets (signed QR codes); empty while unpaid
 *   GET /api/orders/{reservationId}/tickets.pdf -> the same tickets as a PDF, one page each
 */
@RestController
public class TicketController {

    private final TicketService ticketService;

    public TicketController(TicketService ticketService) {
        this.ticketService = ticketService;
    }

    @GetMapping("/api/orders/{reservationId}/tickets")
    public List<TicketResponse> mine(@PathVariable UUID reservationId, @AuthenticationPrincipal Jwt jwt) {
        return ticketService.myTickets(reservationId, Long.valueOf(jwt.getSubject()));
    }

    @GetMapping("/api/orders/{reservationId}/tickets.pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID reservationId, @AuthenticationPrincipal Jwt jwt) {
        byte[] pdf = ticketService.myTicketsPdf(reservationId, Long.valueOf(jwt.getSubject()))
                .orElseThrow(() -> new NotFoundException("No tickets yet: they appear once the order is paid."));
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(TicketService.pdfFileName(reservationId)).build().toString())
                .body(pdf);
    }
}
