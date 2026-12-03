package com.tixrush.ticket;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * tixrush.tickets.*: the Ed25519 key pair that signs ticket QR codes (base64, as printed by
 * backend/tools/TicketKeyGen.java).
 *
 * @param signingPrivateKey TICKET_SIGNING_PRIVATE_KEY. Secret: whoever has it can make valid tickets.
 * @param signingPublicKey  TICKET_SIGNING_PUBLIC_KEY. Safe to share: it can only CHECK tickets.
 */
@ConfigurationProperties("tixrush.tickets")
public record TicketProperties(String signingPrivateKey, String signingPublicKey) {

    /**
     * The development key pair from application.yml. It's in git, so anyone could sign tickets with it:
     * ProductionSecretsCheck refuses to start a real server with it.
     */
    public static final String DEV_PRIVATE_KEY = "MC4CAQAwBQYDK2VwBCIEIAFKJlHcVEXVVnnhG+PVVLuH6s+fGesnh+6+hL3Ncq+I";

    public boolean usesDevKey() {
        return DEV_PRIVATE_KEY.equals(signingPrivateKey == null ? null : signingPrivateKey.trim());
    }
}
