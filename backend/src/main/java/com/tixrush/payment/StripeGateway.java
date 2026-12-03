package com.tixrush.payment;

import com.stripe.StripeClient;
import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.RefundCreateParams;
import com.stripe.param.checkout.SessionCreateParams;
import com.tixrush.common.TooBusyException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The real thing: Stripe Checkout (Stripe's own payment page). With a test key (sk_test_...) no real
 * money moves; you pay with test cards like 4242 4242 4242 4242.
 *
 * The card number is typed on Stripe's page, never on ours, so card data never reaches our server.
 *
 * Malaysian payment methods: besides cards, the page offers FPX (pay straight from a Malaysian bank
 * account) and GrabPay. Nothing else changes for them: the buyer comes back, and sync() / the
 * webhook / the background check see "paid" exactly like a card payment.
 */
public class StripeGateway implements PaymentGateway {

    private static final Logger log = LoggerFactory.getLogger(StripeGateway.class);

    private final StripeClient stripe;
    private final List<SessionCreateParams.AllowedPaymentMethodType> methods;

    /** methods: Stripe names like "card", "fpx", "grabpay". An unknown name stops the app at startup. */
    public StripeGateway(String secretKey, List<String> methods) {
        this.stripe = new StripeClient(secretKey.trim());
        this.methods = parseMethods(methods);
    }

    static List<SessionCreateParams.AllowedPaymentMethodType> parseMethods(List<String> names) {
        return names.stream().map(String::trim).filter(n -> !n.isEmpty()).map(n -> n.toLowerCase(Locale.ROOT))
                .distinct()
                .map(n -> Arrays.stream(SessionCreateParams.AllowedPaymentMethodType.values())
                        .filter(t -> n.equals(t.getValue())).findFirst()
                        .orElseThrow(() -> new IllegalStateException("STRIPE_PAYMENT_METHODS: Stripe has no payment method \""
                                + n + "\" (use names like card, fpx, grabpay)")))
                .toList();
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public Checkout createCheckout(CheckoutRequest r) {
        try {
            return create(params(r, methods), r.idempotencyKey());
        } catch (InvalidRequestException e) {
            if (!isAboutPaymentMethods(e) || methods.equals(CARD_ONLY)) {
                log.warn("Stripe: could not create a checkout session: {}", e.getMessage());
                throw new TooBusyException("We couldn't reach the payment provider. Please try again.");
            }
            // e.g. FPX not switched on in the Stripe Dashboard yet: still let people pay by card.
            log.warn("Stripe refused the payment methods {} ({}). Falling back to card only: switch them on in "
                    + "the Stripe Dashboard -> Settings -> Payment methods.", methods, e.getMessage());
            try {
                // A different key: Stripe refuses the same key with different parameters.
                return create(params(r, CARD_ONLY), r.idempotencyKey() + "-card");
            } catch (StripeException again) {
                log.warn("Stripe: could not create a checkout session: {}", again.getMessage());
                throw new TooBusyException("We couldn't reach the payment provider. Please try again.");
            }
        } catch (StripeException e) {
            log.warn("Stripe: could not create a checkout session: {}", e.getMessage());
            throw new TooBusyException("We couldn't reach the payment provider. Please try again.");
        }
    }

    private static final List<SessionCreateParams.AllowedPaymentMethodType> CARD_ONLY =
            List.of(SessionCreateParams.AllowedPaymentMethodType.CARD);

    private static boolean isAboutPaymentMethods(InvalidRequestException e) {
        String param = e.getParam() == null ? "" : e.getParam();
        String message = e.getMessage() == null ? "" : e.getMessage();
        return param.contains("payment_method") || message.contains("payment method");
    }

    private Checkout create(SessionCreateParams params, String idempotencyKey) throws StripeException {
        // Same idempotency key = same session: a double click (or a retry after a timeout) can't
        // create two payment pages for one order.
        Session session = stripe.v1().checkout().sessions().create(params,
                RequestOptions.builder().setIdempotencyKey(idempotencyKey).build());
        return new Checkout(session.getId(), session.getUrl());
    }

    /** The payment page's settings. Package-private so a unit test can check them without calling Stripe. */
    static SessionCreateParams params(CheckoutRequest r, List<SessionCreateParams.AllowedPaymentMethodType> methods) {
        SessionCreateParams.LineItem.PriceData.ProductData.Builder product =
                SessionCreateParams.LineItem.PriceData.ProductData.builder().setName(r.name());
        if (r.description() != null && !r.description().isBlank()) {
            product.setDescription(r.description());
        }
        SessionCreateParams.Builder params = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .setClientReferenceId(r.reservationId().toString()) // so every payment can be traced to its order
                .putMetadata("reservationId", r.reservationId().toString())
                .setSuccessUrl(r.successUrl())
                .setCancelUrl(r.cancelUrl())
                .setExpiresAt(r.expiresAt().getEpochSecond())
                .addLineItem(SessionCreateParams.LineItem.builder()
                        .setQuantity((long) r.quantity())
                        .setPriceData(SessionCreateParams.LineItem.PriceData.builder()
                                .setCurrency(r.currency())
                                .setUnitAmount(r.unitAmountSen())
                                .setProductData(product.build())
                                .build())
                        .build());
        if (!methods.isEmpty()) {
            params.addAllAllowedPaymentMethodType(methods); // empty = whatever the Dashboard has switched on
        }
        return params.build();
    }

    @Override
    public Status retrieve(String sessionId) {
        try {
            Session s = stripe.v1().checkout().sessions().retrieve(sessionId);
            // "paid" also covers delayed methods (FPX online banking) once the bank confirms.
            return new Status("paid".equals(s.getPaymentStatus()), "expired".equals(s.getStatus()), s.getPaymentIntent());
        } catch (StripeException e) {
            throw new TooBusyException("We couldn't reach the payment provider. Please try again.");
        }
    }

    @Override
    public void expire(String sessionId) {
        try {
            stripe.v1().checkout().sessions().expire(sessionId);
        } catch (InvalidRequestException e) {
            // Already expired, or already paid: nothing to close. (A paid one is handled by sync -> refund.)
            log.debug("Stripe: session {} not expired: {}", sessionId, e.getMessage());
        } catch (StripeException e) {
            log.warn("Stripe: could not expire session {}: {}", sessionId, e.getMessage());
        }
    }

    @Override
    public void refund(String paymentIntentId) {
        try {
            stripe.v1().refunds().create(RefundCreateParams.builder().setPaymentIntent(paymentIntentId).build(),
                    RequestOptions.builder().setIdempotencyKey("refund-" + paymentIntentId).build());
        } catch (StripeException e) {
            throw new TooBusyException("We couldn't reach the payment provider to refund. We'll try again.");
        }
    }
}
