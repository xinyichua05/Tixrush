package com.tixrush.ticket;

import com.tixrush.seat.SeatLabel;

import java.time.Instant;

/**
 * One e-ticket, as the website shows it.
 *
 * qr = the signed text to put in the QR code (TIX1.eventId.code.signature).
 * seat = null when the ticket has no numbered seat. usedAt / gate: set once it has been scanned in.
 */
public record TicketResponse(int seq, String code, String qr, String status, SeatLabel seat, Instant usedAt, String gate) {
}
