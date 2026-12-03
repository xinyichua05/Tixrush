-- Proven emails only. Signing up no longer creates the account straight away:
--   1. POST /api/auth/register      -> a row HERE + an email with a 6-digit code
--   2. POST /api/auth/register/verify (the code) -> NOW the user exists (users table), this row is deleted
-- So the users table only ever holds emails that someone could actually read.
--
-- The code is never stored, only an HMAC of it (like a password hash: a leaked table reveals no codes).
-- attempts: 5 wrong guesses and the code is dead (1 in 200,000 chance to guess it, not 1 in 1).
CREATE TABLE pending_registrations (
    email         VARCHAR(254) PRIMARY KEY,
    password_hash VARCHAR(100) NOT NULL,     -- BCrypt, already: the plain password is never kept
    code_hash     VARCHAR(64)  NOT NULL,
    expires_at    TIMESTAMPTZ  NOT NULL,
    attempts      INT          NOT NULL DEFAULT 0,
    last_sent_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),  -- "send again" at most once a minute
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- "Forgot password?" links. Only a SHA-256 of the token is stored: the link in the email is the only
-- copy of the real token. used_at makes each link single-use (a conditional UPDATE, see the repository).
CREATE TABLE password_resets (
    token_hash VARCHAR(64) PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    expires_at TIMESTAMPTZ NOT NULL,
    used_at    TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_password_resets_user ON password_resets (user_id, created_at);
