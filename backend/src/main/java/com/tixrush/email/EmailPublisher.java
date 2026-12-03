package com.tixrush.email;

import com.tixrush.common.ConfirmedPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Puts emails on the queue. Nobody waits for an email to be SENT (Resend can take a second, or be
 * down): the request answers at once, and the background worker (EmailListener) sends it.
 *
 * AFTER COMMIT: if the database change behind the email rolls back (the sign-up failed), no email
 * may go out. So inside a transaction, we queue it only once the transaction has committed.
 * (The small gap: the app dies between the commit and the send -> no email. For sign-up codes and
 * reset links the user just presses "send again". A transactional "outbox" table would close it.)
 */
@Component
public class EmailPublisher {

    private static final Logger log = LoggerFactory.getLogger(EmailPublisher.class);

    private final ConfirmedPublisher publisher;

    public EmailPublisher(ConfirmedPublisher publisher) {
        this.publisher = publisher;
    }

    /** Not final: tests record emails here instead (rolled-back test transactions never commit). */
    public void sendAfterCommit(EmailRequested email) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publishQuietly(email);
                }
            });
        } else {
            publish(email);
        }
    }

    /** Overridden in tests to capture emails instead of queueing them. */
    protected void publish(EmailRequested email) {
        publisher.send(EmailQueues.SEND, email, email.idempotencyKey());
    }

    private void publishQuietly(EmailRequested email) {
        try {
            publish(email);
        } catch (RuntimeException e) {
            // Already committed: we can't undo, so log it loudly. The user can ask for the email again.
            log.error("Could not queue {} email ({}): {}", email.kind(), email.idempotencyKey(), e.getMessage());
        }
    }
}
