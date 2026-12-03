package com.tixrush.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * tixrush.payments.*
 *
 * @param stripeSecretKey  sk_test_... from the Stripe dashboard (env STRIPE_SECRET_KEY). Empty = Stripe off:
 *                         every order keeps the instant test "Pay now" button, like before.
 * @param webhookSecret    whsec_... for checking that a webhook really comes from Stripe (env STRIPE_WEBHOOK_SECRET).
 *                         Only needed once the site is on the internet; empty = the webhook endpoint answers 503.
 * @param frontendUrl      where Stripe sends the buyer back to after paying
 * @param currency         "myr" = Malaysian ringgit
 * @param paymentMethods   STRIPE_PAYMENT_METHODS: what Stripe's page offers. Default: card, FPX (Malaysian online
 *                         banking) and GrabPay. Each must also be switched on in the Stripe Dashboard
 *                         (Settings -> Payment methods); if Stripe refuses the list, we fall back to card only.
 */
@ConfigurationProperties("tixrush.payments")
public record PaymentProperties(@DefaultValue("") String stripeSecretKey,
                                @DefaultValue("") String webhookSecret,
                                @DefaultValue("http://localhost:5173") String frontendUrl,
                                @DefaultValue("myr") String currency,
                                @DefaultValue("card,fpx,grabpay") List<String> paymentMethods) {

    public boolean stripeOn() {
        return stripeSecretKey != null && !stripeSecretKey.isBlank();
    }

    /** A live key (sk_live_) would take real money. Not allowed in this project. */
    public boolean liveKey() {
        return stripeOn() && stripeSecretKey.trim().startsWith("sk_live_");
    }
}
