package com.tixrush.ticket;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * GET /api/orders/{reservationId}/tickets -> the e-tickets of one of YOUR orders (signed QR codes).
 * Empty list while the order is unpaid. (Under /api/orders/**, so any logged-in user, own orders only.)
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
}
