package com.tixrush.auth;

import com.tixrush.common.BadRequestException;
import com.tixrush.email.EmailKind;
import com.tixrush.email.EmailProperties;
import com.tixrush.email.EmailPublisher;
import com.tixrush.email.EmailRequested;
import com.tixrush.user.User;
import com.tixrush.user.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * "Forgot password?":
 *   forgot  email -> if there's such an account, email it a one-time link (30 minutes)
 *   reset   token from the link + new password -> password changed, and you're logged in
 *
 * forgot answers the SAME for every email, known or not, so the form can't be used to find out
 * who has an account. At most 3 links per account per 15 minutes, so nobody can flood an inbox.
 *
 * Known limit: login tokens issued before the reset stay valid until they expire (1 hour). They're
 * stateless, so the server has no list to cross them off; a "tokens valid after" column would fix it.
 */
@Service
public class PasswordResetService {

    static final Duration LINK_LIFETIME = Duration.ofMinutes(30);
    static final Duration LIMIT_WINDOW = Duration.ofMinutes(15);
    static final int LIMIT = 3;

    private final AccountTokenRepository tokens;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final SecretCodes codes;
    private final EmailPublisher emails;
    private final EmailProperties emailProps;

    public PasswordResetService(AccountTokenRepository tokens, UserRepository users, PasswordEncoder passwordEncoder,
                                JwtService jwtService, SecretCodes codes, EmailPublisher emails,
                                EmailProperties emailProps) {
        this.tokens = tokens;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.codes = codes;
        this.emails = emails;
        this.emailProps = emailProps;
    }

    @Transactional
    public void forgot(String email) {
        User user = users.findByEmail(email).orElse(null);
        if (user == null || tokens.countResetsSince(user.getId(), LIMIT_WINDOW) >= LIMIT) {
            return; // same answer either way: the caller learns nothing
        }
        String token = codes.urlToken();
        String hash = codes.hashToken(token);
        tokens.saveReset(hash, user.getId(), Instant.now().plus(LINK_LIFETIME));
        String link = emailProps.site() + "/reset-password?token=" + token;
        emails.sendAfterCommit(new EmailRequested(EmailKind.PASSWORD_RESET, user.getEmail(), Map.of("link", link),
                "reset-" + hash.substring(0, 24)));
    }

    @Transactional
    public AuthResponse reset(String token, String newPassword) {
        long userId = tokens.useReset(codes.hashToken(token.trim()))
                .orElseThrow(() -> new BadRequestException("This reset link is invalid, already used or expired. "
                        + "Ask for a new one."));
        users.updatePassword(userId, passwordEncoder.encode(newPassword));
        tokens.useAllResetsOf(userId);
        return jwtService.issueToken(users.findById(userId).orElseThrow());
    }
}
