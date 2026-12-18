package com.tixrush.payment;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The background check: every 30 s, ask Stripe about payment pages that are still open.
 *
 * This is how a payment is never lost, even if you pay and then close the tab before coming back
 * (and even without webhooks, like on this laptop). Real payment systems always have a job like
 * this next to their webhooks, because webhooks can be late or go missing too.
 *
 * With several copies of the backend, every copy's timer fires, but ShedLock lets only ONE of them run
 * each round (the others skip it): otherwise every copy would ask Stripe about the same payments.
 *   lockAtMostFor  if the copy holding the lock dies mid-run, another may take over after 2 minutes
 *   lockAtLeastFor keep the lock 20 s even when the run is quick, so another copy whose timer fires a
 *                  moment later doesn't run the same round again
 */
@Component
public class PaymentReconciler {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciler.class);

    private final PaymentService paymentService;

    public PaymentReconciler(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @Scheduled(initialDelay = 30_000, fixedDelay = 30_000)
    @SchedulerLock(name = "payment-reconciler", lockAtMostFor = "2m", lockAtLeastFor = "20s")
    public void checkOpenPayments() {
        log.debug("Payment check: this copy has the lock");
        for (String sessionId : paymentService.openSessionsToCheck()) {
            try {
                paymentService.sync(sessionId);
            } catch (RuntimeException e) {
                log.warn("Background payment check failed for one session: {}", e.getMessage()); // next round retries
            }
        }
    }
}
