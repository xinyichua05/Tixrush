package com.tixrush.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sends through Resend's HTTP API (https://resend.com/docs/api-reference/emails/send-email):
 * one POST per email, JSON in, {"id": "..."} out.
 *
 * Idempotency-Key header: Resend remembers it for 24 hours and won't send the same key twice. So if
 * the worker crashes right after Resend sent the email but before RabbitMQ got the "done", the
 * redelivered message is answered with the first send's result: no double emails.
 */
public class ResendEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(ResendEmailSender.class);

    private final RestClient http;
    private final String from;

    public ResendEmailSender(RestClient.Builder builder, String apiKey, String from) {
        this.http = builder.baseUrl("https://api.resend.com")
                .defaultHeader("Authorization", "Bearer " + apiKey.trim())
                .build();
        this.from = from;
    }

    @Override
    public void send(OutgoingEmail email, String idempotencyKey) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", from);
        body.put("to", List.of(email.to()));
        body.put("subject", email.subject());
        body.put("html", email.html());
        body.put("text", email.text());
        if (!email.attachments().isEmpty()) {
            body.put("attachments", email.attachments().stream()
                    .map(a -> Map.of("filename", a.filename(), "content", Base64.getEncoder().encodeToString(a.content())))
                    .toList());
        }
        try {
            http.post().uri("/emails")
                    .header("Idempotency-Key", idempotencyKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            log.info("Email sent: {} ({})", email.subject(), idempotencyKey);
        } catch (RestClientResponseException e) {
            // e.g. 403 "domain not verified", 422 bad address, 429 too many. Throwing = RabbitMQ retries,
            // then parks it in tixrush.email.dlq. Never log the API key; the response body is safe.
            throw new IllegalStateException("Resend refused the email (" + e.getStatusCode().value() + "): "
                    + e.getResponseBodyAsString(), e);
        }
    }
}
