package com.tixrush.auth;

import com.tixrush.config.JwtProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Random codes and tokens, and how they're stored (never as-is).
 *
 *   6-digit sign-up code -> HMAC-SHA256 with a server secret. A plain hash of "123456" could be
 *                           reversed by trying all 1,000,000 codes; without the secret you can't.
 *   reset-link token     -> SHA-256. 256 random bits can't be guessed, so a plain hash is enough.
 */
@Component
public class SecretCodes {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] hmacKey;

    public SecretCodes(JwtProperties jwt) {
        this.hmacKey = ("signup-code:" + jwt.secret()).getBytes(StandardCharsets.UTF_8);
    }

    public String sixDigitCode() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    public String urlToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** The email is part of it, so the same code for two people is stored differently. */
    public String hashSignupCode(String email, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacKey, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((email + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String hashToken(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Compares in constant time, so the response time doesn't hint how many characters were right. */
    public static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
