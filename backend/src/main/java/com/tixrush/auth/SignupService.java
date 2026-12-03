package com.tixrush.auth;

import com.tixrush.common.BadRequestException;
import com.tixrush.common.ConflictException;
import com.tixrush.common.RateLimitedException;
import com.tixrush.email.EmailKind;
import com.tixrush.email.EmailPublisher;
import com.tixrush.email.EmailRequested;
import com.tixrush.user.Role;
import com.tixrush.user.User;
import com.tixrush.user.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Sign-up with a proven email:
 *
 *   start   email + password -> nothing is created yet; we email a 6-digit code
 *   verify  email + code     -> the account is created and you're logged in
 *   resend  a new code, at most once a minute
 *
 * Until the code comes back, the email address is only a claim. This way the users table never
 * holds typos or other people's addresses, and every ticket email reaches someone real.
 */
@Service
public class SignupService {

    static final Duration CODE_LIFETIME = Duration.ofMinutes(15);
    static final Duration RESEND_AFTER = Duration.ofSeconds(60);
    static final int MAX_ATTEMPTS = 5;

    /** What the website needs to show the "enter your code" step. */
    public record VerifyEmail(String status, String email, long resendAfterSeconds) {
        static VerifyEmail of(String email, long seconds) {
            return new VerifyEmail("VERIFY_EMAIL", email, seconds);
        }
    }

    private final AccountTokenRepository tokens;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final SecretCodes codes;
    private final EmailPublisher emails;

    public SignupService(AccountTokenRepository tokens, UserRepository users, PasswordEncoder passwordEncoder,
                         JwtService jwtService, SecretCodes codes, EmailPublisher emails) {
        this.tokens = tokens;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.codes = codes;
        this.emails = emails;
    }

    @Transactional
    public VerifyEmail start(String email, String password) {
        if (users.existsByEmail(email)) {
            throw new ConflictException("Email already registered");
        }
        String passwordHash = passwordEncoder.encode(password);
        var pending = tokens.findPending(email);
        long wait = secondsUntilResend(pending.map(AccountTokenRepository.Pending::lastSentAt).orElse(null));
        if (pending.isPresent() && wait > 0 && pending.get().expiresAt().isAfter(Instant.now())) {
            // Pressed "Create account" twice: the code is already on its way. Keep it, take the new password.
            tokens.updatePendingPassword(email, passwordHash);
            return VerifyEmail.of(email, wait);
        }
        sendNewCode(email, passwordHash);
        return VerifyEmail.of(email, RESEND_AFTER.toSeconds());
    }

    @Transactional
    public VerifyEmail resend(String email) {
        var pending = tokens.findPending(email)
                .orElseThrow(() -> new BadRequestException("Nothing to confirm for this email. Please sign up again."));
        long wait = secondsUntilResend(pending.lastSentAt());
        if (wait > 0) {
            throw new RateLimitedException(wait);
        }
        sendNewCode(email, pending.passwordHash());
        return VerifyEmail.of(email, RESEND_AFTER.toSeconds());
    }

    /**
     * The code is right -> the account exists from now on.
     * noRollbackFor: a wrong code must still COUNT as a try (the BadRequestException would otherwise
     * roll back the attempts + 1, and guessing would be free).
     */
    @Transactional(noRollbackFor = BadRequestException.class)
    public AuthResponse verify(String email, String code) {
        var pending = tokens.useAttempt(email, MAX_ATTEMPTS);
        if (pending.isEmpty()) {
            throw new BadRequestException(tokens.findPending(email).isPresent()
                    ? "Too many wrong codes. Send yourself a new one."
                    : "Nothing to confirm for this email. Please sign up again.");
        }
        var p = pending.get();
        if (!p.expiresAt().isAfter(Instant.now())) {
            throw new BadRequestException("That code has expired. Send yourself a new one.");
        }
        if (!SecretCodes.same(p.codeHash(), codes.hashSignupCode(email, code.trim()))) {
            int left = MAX_ATTEMPTS - p.attempts();
            throw new BadRequestException(left > 0
                    ? "Wrong code. " + left + (left == 1 ? " try" : " tries") + " left."
                    : "Wrong code. Send yourself a new one.");
        }
        if (users.existsByEmail(email)) { // verified in another tab a moment ago
            tokens.deletePending(email);
            throw new ConflictException("Email already registered: log in instead.");
        }
        User user = users.save(new User(email, p.passwordHash(), Role.USER));
        tokens.deletePending(email);
        return jwtService.issueToken(user);
    }

    private void sendNewCode(String email, String passwordHash) {
        String code = codes.sixDigitCode();
        tokens.savePending(email, passwordHash, codes.hashSignupCode(email, code), Instant.now().plus(CODE_LIFETIME));
        // Each code is its own email (new key), so a resend really sends again.
        emails.sendAfterCommit(new EmailRequested(EmailKind.SIGNUP_CODE, email, Map.of("code", code),
                "signup-" + codes.hashToken(email + ":" + code).substring(0, 24)));
    }

    private static long secondsUntilResend(Instant lastSentAt) {
        if (lastSentAt == null) {
            return 0;
        }
        long left = Duration.between(Instant.now(), lastSentAt.plus(RESEND_AFTER)).toSeconds();
        return Math.max(0, left);
    }
}
