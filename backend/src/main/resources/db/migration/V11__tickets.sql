-- Real e-tickets: one row per person who can walk through the gate.
--
-- An order holds 1-4 tickets (orders.quantity), so a paid order gets that many rows here, each with
-- its own code. The QR code on the ticket is that code PLUS a digital signature (see TicketSigner):
-- nobody can invent a valid ticket without our private key.
--
--   VALID  can be scanned in
--   USED   already scanned in at a gate (used_at / used_by / gate say when, who, where)
--   VOID   no longer valid (reserved for refunds / admin cancellations)
--
-- Tickets are created when an order becomes PAID (or on first look, for orders paid before this).
-- UNIQUE (order_id, seq) makes creating them idempotent: ON CONFLICT DO NOTHING.

CREATE TABLE tickets (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id   BIGINT      NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    seq        INT         NOT NULL CHECK (seq >= 1),          -- ticket 1, 2, 3... of the order
    event_id   BIGINT      NOT NULL REFERENCES events (id) ON DELETE CASCADE,
    seat_id    BIGINT REFERENCES seats (id) ON DELETE SET NULL, -- numbered seat, if any
    code       VARCHAR(32) NOT NULL UNIQUE,                    -- random, unguessable (not the row id)
    status     VARCHAR(10) NOT NULL DEFAULT 'VALID' CHECK (status IN ('VALID', 'USED', 'VOID')),
    used_at    TIMESTAMPTZ,
    used_by    BIGINT REFERENCES users (id),
    gate       VARCHAR(40),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (order_id, seq)
);

-- The gate's "admitted / total" counter for one event.
CREATE INDEX idx_tickets_event ON tickets (event_id, status);
