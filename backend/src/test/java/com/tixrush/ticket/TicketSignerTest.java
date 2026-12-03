package com.tixrush.ticket;

import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The QR text: only we can make it, and any change to it is caught. No Spring, no database. */
class TicketSignerTest {

    private static final String DEV_PUBLIC = "MCowBQYDK2VwAyEAL7/q9VizX8EypHD1KSkXOV0T2K4BB3FwxTKcMEW3LTc=";
    private final TicketSigner signer = new TicketSigner(new TicketProperties(TicketProperties.DEV_PRIVATE_KEY, DEV_PUBLIC));

    @Test
    void signedTicket_verifies_andSaysWhichEventAndCode() {
        String qr = signer.sign(42, "q3Xc9dLmR0aT1vYbWz8kPg");

        assertThat(qr).startsWith("TIX1.42.q3Xc9dLmR0aT1vYbWz8kPg.");
        assertThat(signer.verify(qr)).contains(new TicketSigner.Verified(42, "q3Xc9dLmR0aT1vYbWz8kPg"));
    }

    @Test
    void changingAnything_breaksTheSignature() {
        String qr = signer.sign(42, "q3Xc9dLmR0aT1vYbWz8kPg");

        assertThat(signer.verify(qr.replace("TIX1.42.", "TIX1.43."))).isEmpty();        // other event
        assertThat(signer.verify(qr.replace("q3Xc9", "q3Xc8"))).isEmpty();              // other code
        String sig = qr.substring(qr.lastIndexOf('.') + 1);
        char flipped = sig.charAt(10) == 'A' ? 'B' : 'A';
        assertThat(signer.verify(qr.substring(0, qr.length() - sig.length())
                + sig.substring(0, 10) + flipped + sig.substring(11))).isEmpty();          // other signature
    }

    @Test
    void garbage_isNotATicket() {
        assertThat(signer.verify(null)).isEmpty();
        assertThat(signer.verify("")).isEmpty();
        assertThat(signer.verify("TIXRUSH:3f1c2a54-0000-4000-8000-000000000000")).isEmpty(); // the old unsigned QR
        assertThat(signer.verify("TIX1.42.q3Xc9dLmR0aT1vYbWz8kPg.not-a-signature")).isEmpty();
    }

    @Test
    void aTicketSignedWithAnotherKey_isRejected() throws Exception {
        KeyPair other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Base64.Encoder b64 = Base64.getEncoder();
        TicketSigner forger = new TicketSigner(new TicketProperties(
                b64.encodeToString(other.getPrivate().getEncoded()), b64.encodeToString(other.getPublic().getEncoded())));

        assertThat(signer.verify(forger.sign(42, "q3Xc9dLmR0aT1vYbWz8kPg"))).isEmpty();
    }

    @Test
    void keysThatDontBelongTogether_stopTheAppAtStartup() throws Exception {
        KeyPair other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String otherPublic = Base64.getEncoder().encodeToString(other.getPublic().getEncoded());

        assertThatThrownBy(() -> new TicketSigner(new TicketProperties(TicketProperties.DEV_PRIVATE_KEY, otherPublic)))
                .hasMessageContaining("not a pair");
    }
}
