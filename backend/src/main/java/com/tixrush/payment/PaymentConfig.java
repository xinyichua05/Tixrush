package com.tixrush.payment;

import com.tixrush.common.InstanceName;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

import javax.sql.DataSource;

/**
 * Stripe on or off, decided once at startup by whether STRIPE_SECRET_KEY is set.
 * The key itself is never logged, only "on (test mode)" / "off".
 */
@Configuration
@EnableScheduling // PaymentReconciler's background check
@EnableSchedulerLock(defaultLockAtMostFor = "2m") // ...and with several copies, it runs on only one of them
@EnableConfigurationProperties(PaymentProperties.class)
public class PaymentConfig {

    private static final Logger log = LoggerFactory.getLogger(PaymentConfig.class);

    /**
     * ShedLock's locks live in the shedlock table (V14). usingDbTime(): "is the lock still held?" is
     * decided by the database's clock, so copies whose clocks differ a little still agree.
     */
    @Bean
    LockProvider lockProvider(DataSource dataSource, InstanceName instance) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .withLockedByValue(instance.get()) // "select * from shedlock" shows WHICH copy ran the last round
                .build());
    }

    @Bean
    PaymentGateway paymentGateway(PaymentProperties props) {
        if (props.liveKey()) {
            throw new IllegalStateException("STRIPE_SECRET_KEY is a LIVE key (sk_live_). This project only uses "
                    + "Stripe test mode: use the sk_test_ key from the Stripe dashboard.");
        }
        if (!props.stripeOn()) {
            log.info("Payments: Stripe off (no STRIPE_SECRET_KEY). Orders use the test Pay button.");
            return new DisabledGateway();
        }
        log.info("Payments: Stripe on (test mode). Webhooks: {}",
                props.webhookSecret().isBlank() ? "off (the background check finds payments)" : "on");
        log.info("Payments: Stripe page offers {}", props.paymentMethods());
        return new StripeGateway(props.stripeSecretKey(), props.paymentMethods());
    }

    /** No Stripe key: nothing is ever sent anywhere. */
    static final class DisabledGateway implements PaymentGateway {
        @Override public boolean enabled() { return false; }
        @Override public Checkout createCheckout(CheckoutRequest request) { throw new IllegalStateException("Stripe is off"); }
        @Override public Status retrieve(String sessionId) { throw new IllegalStateException("Stripe is off"); }
        @Override public void expire(String sessionId) { }
        @Override public void refund(String paymentIntentId) { throw new IllegalStateException("Stripe is off"); }
    }
}
