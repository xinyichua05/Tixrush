package com.tixrush.email;

import com.tixrush.RequiresServices;
import com.tixrush.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real pipeline: publish -> RabbitMQ -> EmailListener -> sender. Only the last step (Resend) is
 * replaced by a recorder. Also checks the "after commit" rule: a rolled-back change sends nothing.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@RequiresServices(rabbit = true)
class EmailQueueFlowTest {

    static final List<String> delivered = new CopyOnWriteArrayList<>();

    @TestConfiguration
    static class RecordDeliveries {
        @Bean
        @Primary
        EmailSender recordingSender() {
            return (email, key) -> delivered.add(key + " -> " + email.to() + ": " + email.subject());
        }
    }

    @Autowired EmailPublisher publisher;
    @Autowired TransactionTemplate tx;

    @Test
    void anEmailTravelsThroughTheQueue_toTheSender() throws Exception {
        String key = "test-" + UUID.randomUUID();
        tx.executeWithoutResult(t -> publisher.sendAfterCommit(
                new EmailRequested(EmailKind.SIGNUP_CODE, "fan@example.com", Map.of("code", "123456"), key)));

        String line = waitFor(key, 20_000);
        assertThat(line).isEqualTo(key + " -> fan@example.com: 123456 is your TixRush code");
    }

    @Test
    void aRolledBackChange_sendsNoEmail() throws Exception {
        String rolledBack = "test-rollback-" + UUID.randomUUID();
        String committed = "test-commit-" + UUID.randomUUID();
        tx.executeWithoutResult(t -> {
            publisher.sendAfterCommit(new EmailRequested(EmailKind.SIGNUP_CODE, "a@example.com", Map.of("code", "111111"), rolledBack));
            t.setRollbackOnly();
        });
        tx.executeWithoutResult(t -> publisher.sendAfterCommit(
                new EmailRequested(EmailKind.SIGNUP_CODE, "b@example.com", Map.of("code", "222222"), committed)));

        waitFor(committed, 20_000); // the queue is FIFO: once this one is through, the other would be too
        assertThat(delivered).noneMatch(l -> l.startsWith(rolledBack));
    }

    private static String waitFor(String key, long ms) throws InterruptedException {
        long until = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < until) {
            for (String line : delivered) {
                if (line.startsWith(key)) {
                    return line;
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Email " + key + " never reached the sender. Delivered: " + delivered);
    }
}
