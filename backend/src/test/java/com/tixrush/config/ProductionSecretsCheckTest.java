package com.tixrush.config;

import com.tixrush.email.EmailProperties;
import com.tixrush.ticket.TicketProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Online (PORT set by the host) the app must not start with the development secrets. */
class ProductionSecretsCheckTest {

    private static final JwtProperties DEV_JWT = new JwtProperties(ProductionSecretsCheck.DEV_JWT_SECRET, Duration.ofHours(1));
    private static final JwtProperties REAL_JWT = new JwtProperties("k3J9x-a-long-random-production-secret-9Qz7", Duration.ofHours(1));
    private static final AdminProperties DEV_ADMIN = new AdminProperties("admin@tixrush.local", ProductionSecretsCheck.DEV_ADMIN_PASSWORD);
    private static final AdminProperties REAL_ADMIN = new AdminProperties("owner@example.com", "a-real-password-7731");
    private static final TicketProperties DEV_KEYS = new TicketProperties(TicketProperties.DEV_PRIVATE_KEY, "dev-public");
    private static final TicketProperties REAL_KEYS = new TicketProperties("another-private-key", "another-public");
    private static final EmailProperties DEV_EMAIL = new EmailProperties("", "TixRush <onboarding@resend.dev>", true, "http://localhost:5173");
    private static final EmailProperties REAL_EMAIL = new EmailProperties("re_123", "TixRush <t@example.com>", true, "https://example.com");
    private static final EmailProperties NO_VERIFY = new EmailProperties("re_123", "TixRush <t@example.com>", false, "https://example.com");

    @Test
    void onALaptop_devDefaultsAreFine() {
        assertThatCode(() -> new ProductionSecretsCheck("", DEV_JWT, DEV_ADMIN, DEV_KEYS, DEV_EMAIL)).doesNotThrowAnyException();
    }

    @Test
    void online_devDefaults_stopTheApp() {
        assertThatThrownBy(() -> new ProductionSecretsCheck("10000", DEV_JWT, REAL_ADMIN, REAL_KEYS, REAL_EMAIL))
                .hasMessageContaining("JWT_SECRET");
        assertThatThrownBy(() -> new ProductionSecretsCheck("10000", REAL_JWT, DEV_ADMIN, REAL_KEYS, REAL_EMAIL))
                .hasMessageContaining("ADMIN_PASSWORD");
        assertThatThrownBy(() -> new ProductionSecretsCheck("10000", REAL_JWT, REAL_ADMIN, DEV_KEYS, REAL_EMAIL))
                .hasMessageContaining("TICKET_SIGNING_PRIVATE_KEY");
        assertThatThrownBy(() -> new ProductionSecretsCheck("10000", REAL_JWT, REAL_ADMIN, REAL_KEYS, DEV_EMAIL))
                .hasMessageContaining("RESEND_API_KEY");
        assertThatThrownBy(() -> new ProductionSecretsCheck("10000", REAL_JWT, REAL_ADMIN, REAL_KEYS, NO_VERIFY))
                .hasMessageContaining("EMAIL_VERIFICATION");
    }

    @Test
    void online_realSecrets_start() {
        assertThatCode(() -> new ProductionSecretsCheck("10000", REAL_JWT, REAL_ADMIN, REAL_KEYS, REAL_EMAIL)).doesNotThrowAnyException();
    }
}
