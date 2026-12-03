package com.tixrush.auth;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * The two "prove it's you" tables, in plain SQL: pending_registrations (sign-up codes) and
 * password_resets (reset links). See V13__email_verification_and_resets.sql.
 */
@Repository
public class AccountTokenRepository {

    public record Pending(String email, String passwordHash, String codeHash, Instant expiresAt, int attempts,
                          Instant lastSentAt) {
    }

    private final JdbcClient jdbc;

    public AccountTokenRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ sign-up codes

    public Optional<Pending> findPending(String email) {
        return jdbc.sql("""
                        select email, password_hash, code_hash, expires_at, attempts, last_sent_at
                        from pending_registrations where email = :email
                        """)
                .param("email", email).query(Pending.class).optional();
    }

    /** A new code (and password): starts the 15 minutes and the 5 tries again. */
    public void savePending(String email, String passwordHash, String codeHash, Instant expiresAt) {
        jdbc.sql("""
                        insert into pending_registrations (email, password_hash, code_hash, expires_at)
                        values (:email, :pw, :code, :expires)
                        on conflict (email) do update
                          set password_hash = excluded.password_hash, code_hash = excluded.code_hash,
                              expires_at = excluded.expires_at, attempts = 0, last_sent_at = now()
                        """)
                .param("email", email).param("pw", passwordHash).param("code", codeHash)
                .param("expires", java.sql.Timestamp.from(expiresAt))
                .update();
    }

    /** Signed up again within the minute: keep the code that's on its way, but use the new password. */
    public void updatePendingPassword(String email, String passwordHash) {
        jdbc.sql("update pending_registrations set password_hash = :pw where email = :email")
                .param("email", email).param("pw", passwordHash).update();
    }

    /**
     * Uses up one try BEFORE the code is compared, in one statement: even 100 guesses sent at the same
     * moment can't get more than 5 tries. Empty = no sign-up waiting, or all 5 tries used.
     */
    public Optional<Pending> useAttempt(String email, int maxAttempts) {
        return jdbc.sql("""
                        update pending_registrations set attempts = attempts + 1
                        where email = :email and attempts < :max
                        returning email, password_hash, code_hash, expires_at, attempts, last_sent_at
                        """)
                .param("email", email).param("max", maxAttempts).query(Pending.class).optional();
    }

    public void deletePending(String email) {
        jdbc.sql("delete from pending_registrations where email = :email").param("email", email).update();
    }

    // ------------------------------------------------------------------ password resets

    public void saveReset(String tokenHash, long userId, Instant expiresAt) {
        jdbc.sql("insert into password_resets (token_hash, user_id, expires_at) values (:hash, :userId, :expires)")
                .param("hash", tokenHash).param("userId", userId).param("expires", java.sql.Timestamp.from(expiresAt))
                .update();
    }

    public int countResetsSince(long userId, Duration window) {
        return jdbc.sql("select count(*) from password_resets where user_id = :userId and created_at > :since")
                .param("userId", userId).param("since", java.sql.Timestamp.from(Instant.now().minus(window)))
                .query(Integer.class).single();
    }

    /**
     * Single use, in one statement: marks the link used ONLY if it's unused and not expired, and says
     * whose it was. Clicking the link twice (or two tabs at once): only the first gets a user id.
     */
    public Optional<Long> useReset(String tokenHash) {
        return jdbc.sql("""
                        update password_resets set used_at = now()
                        where token_hash = :hash and used_at is null and expires_at > now()
                        returning user_id
                        """)
                .param("hash", tokenHash).query(Long.class).optional();
    }

    /** After a reset, any other reset links still lying in the inbox stop working too. */
    public void useAllResetsOf(long userId) {
        jdbc.sql("update password_resets set used_at = now() where user_id = :userId and used_at is null")
                .param("userId", userId).update();
    }
}
