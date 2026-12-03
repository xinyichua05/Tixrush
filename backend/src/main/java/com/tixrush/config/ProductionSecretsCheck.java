package com.tixrush.config;

import com.tixrush.email.EmailProperties;
import com.tixrush.ticket.TicketProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Refuses to start ONLINE with the development passwords from application.yml.
 *
 * "Online" = the host chose our port (hosts like Render set the PORT env var; on a laptop or in
 * docker compose it isn't set). There, the JWT secret, the admin password and the ticket signing key
 * must be real secrets: with the defaults from GitHub, anyone could sign their own admin token, log in
 * as admin, or print valid tickets.
 */
@Component
public class ProductionSecretsCheck {

    static final String DEV_JWT_SECRET = "dev-only-secret-change-me-0123456789abcdef";
    static final String DEV_ADMIN_PASSWORD = "admin12345";

    public ProductionSecretsCheck(@Value("${PORT:}") String hostPort, JwtProperties jwt, AdminProperties admin,
                                  TicketProperties tickets, EmailProperties email) {
        if (hostPort.isBlank()) {
            return; // laptop / docker compose: dev defaults are fine
        }
        List<String> problems = new ArrayList<>();
        if (DEV_JWT_SECRET.equals(jwt.secret())) {
            problems.add("JWT_SECRET is still the development value");
        }
        if (DEV_ADMIN_PASSWORD.equals(admin.password())) {
            problems.add("ADMIN_PASSWORD is still the development value");
        }
        if (tickets.usesDevKey()) {
            problems.add("TICKET_SIGNING_PRIVATE_KEY is still the development key (anyone could sign tickets)");
        }
        if (!email.verification()) {
            problems.add("EMAIL_VERIFICATION is off (accounts would be created for unproven emails)");
        }
        if (!email.resendOn()) {
            problems.add("RESEND_API_KEY is not set (sign-up codes would never arrive)");
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Refusing to start on a server with development secrets: "
                    + String.join("; ", problems) + ". Set them as environment variables on the host.");
        }
    }
}
