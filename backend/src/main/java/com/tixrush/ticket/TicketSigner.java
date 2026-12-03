package com.tixrush.ticket;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Signs and checks the text inside a ticket's QR code, with an Ed25519 DIGITAL SIGNATURE.
 *
 *   TIX1.<eventId>.<code>.<signature>
 *   e.g. TIX1.42.q3Xc9dLmR0aT1vYbWz8kPg.Gk1...(86 characters)
 *
 * Why a signature and not just the code?
 *   - The code alone is a random 128-bit value, already unguessable. The signature adds that the
 *     QR itself proves it came from us: a gate can reject a fake BEFORE asking the database, and
 *     could even check tickets with no network at all (only the PUBLIC key is needed for that).
 *   - Signature vs HMAC: with an HMAC, everything that can check a ticket could also MAKE one
 *     (same secret). With Ed25519, only the server holding the PRIVATE key can make tickets;
 *     gates, apps and partners get the public key, which can only check.
 *
 * eventId is signed too, so a ticket for one show can't be replayed at another (WRONG_EVENT).
 */
@Component
public class TicketSigner {

    static final String PREFIX = "TIX1";
    private static final Pattern FORMAT = Pattern.compile("TIX1\\.(\\d{1,18})\\.([A-Za-z0-9_-]{16,32})\\.([A-Za-z0-9_-]{86})");
    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64URL_IN = Base64.getUrlDecoder();

    /** What a valid QR says: this ticket code, for this event. */
    public record Verified(long eventId, String code) {
    }

    private final PrivateKey privateKey;
    private final PublicKey publicKey;

    public TicketSigner(TicketProperties props) {
        try {
            KeyFactory keys = KeyFactory.getInstance("Ed25519");
            this.privateKey = keys.generatePrivate(new PKCS8EncodedKeySpec(decode(props.signingPrivateKey(), "TICKET_SIGNING_PRIVATE_KEY")));
            this.publicKey = keys.generatePublic(new X509EncodedKeySpec(decode(props.signingPublicKey(), "TICKET_SIGNING_PUBLIC_KEY")));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The ticket signing keys are not valid Ed25519 keys (make new ones with backend/tools/TicketKeyGen.java)", e);
        }
        // Fail at startup, not at the gate: the two keys must belong together.
        if (verify(sign(1, "startup-check-000")).isEmpty()) {
            throw new IllegalStateException("TICKET_SIGNING_PRIVATE_KEY and TICKET_SIGNING_PUBLIC_KEY are not a pair");
        }
    }

    /** The full QR text for one ticket. */
    public String sign(long eventId, String code) {
        String message = PREFIX + "." + eventId + "." + code;
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initSign(privateKey);
            s.update(message.getBytes(StandardCharsets.UTF_8));
            return message + "." + B64URL.encodeToString(s.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not sign a ticket", e);
        }
    }

    /** Empty = not one of ours: wrong format, tampered with, or signed with another key. */
    public Optional<Verified> verify(String payload) {
        if (payload == null) {
            return Optional.empty();
        }
        var m = FORMAT.matcher(payload.trim());
        if (!m.matches()) {
            return Optional.empty();
        }
        String message = PREFIX + "." + m.group(1) + "." + m.group(2);
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(publicKey);
            s.update(message.getBytes(StandardCharsets.UTF_8));
            if (!s.verify(B64URL_IN.decode(m.group(3)))) {
                return Optional.empty();
            }
            return Optional.of(new Verified(Long.parseLong(m.group(1)), m.group(2)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return Optional.empty(); // bad base64 / malformed signature = not valid
        }
    }

    private static byte[] decode(String base64, String name) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException(name + " is not set");
        }
        return Base64.getDecoder().decode(base64.trim());
    }
}
