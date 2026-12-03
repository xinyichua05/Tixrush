package com.tixrush.email;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * tixrush.email.*
 *
 * @param resendApiKey  RESEND_API_KEY (re_...). Empty = emails are only printed in the backend console
 *                      (handy locally: the sign-up code shows up there).
 * @param from          EMAIL_FROM, e.g. "TixRush <tickets@yourdomain.com>". Resend's test sender
 *                      onboarding@resend.dev only delivers to your own Resend account's address.
 * @param verification  EMAIL_VERIFICATION. true = an account only exists once its email is proven with
 *                      a 6-digit code. false = register logs you in at once (load tests only; refused online).
 * @param frontendUrl   where links in emails point (the same FRONTEND_URL Stripe uses)
 */
@ConfigurationProperties("tixrush.email")
public record EmailProperties(@DefaultValue("") String resendApiKey,
                              @DefaultValue("TixRush <onboarding@resend.dev>") String from,
                              @DefaultValue("true") boolean verification,
                              @DefaultValue("http://localhost:5173") String frontendUrl) {

    public boolean resendOn() {
        return resendApiKey != null && !resendApiKey.isBlank();
    }

    /** FRONTEND_URL without a trailing slash, for building links. */
    public String site() {
        return frontendUrl.replaceAll("/+$", "");
    }
}
