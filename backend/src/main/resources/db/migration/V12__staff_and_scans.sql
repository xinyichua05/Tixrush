-- Gate staff: a third role. STAFF can scan tickets at the door (the /gate page), nothing else.
-- Admins promote existing users to STAFF (and back) in the Admin page.

ALTER TABLE users DROP CONSTRAINT users_role_check;
ALTER TABLE users ADD CONSTRAINT users_role_check CHECK (role IN ('USER', 'ADMIN', 'STAFF'));

-- Every scan at a gate, allowed or not: an audit log ("who tried to get in with this ticket, where,
-- when?"). Two gates scanning the same ticket in the same millisecond leave two rows here, and
-- exactly one of them says ADMITTED.
--
--   ADMITTED      first valid scan: the ticket is now USED
--   ALREADY_USED  a valid ticket that was already scanned in
--   WRONG_EVENT   a genuine ticket, for a different show
--   VOID          a genuine ticket that's no longer valid
--   INVALID       not a ticket of ours (bad or missing signature, unknown code)
CREATE TABLE ticket_scans (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ticket_id  BIGINT REFERENCES tickets (id) ON DELETE CASCADE,  -- null when it wasn't one of our tickets
    event_id   BIGINT NOT NULL REFERENCES events (id) ON DELETE CASCADE, -- the event the gate is scanning for
    gate       VARCHAR(40) NOT NULL,
    scanned_by BIGINT REFERENCES users (id) ON DELETE SET NULL,
    result     VARCHAR(12) NOT NULL
        CHECK (result IN ('ADMITTED', 'ALREADY_USED', 'WRONG_EVENT', 'VOID', 'INVALID')),
    scanned_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_ticket_scans_ticket ON ticket_scans (ticket_id);
CREATE INDEX idx_ticket_scans_event ON ticket_scans (event_id, scanned_at);
