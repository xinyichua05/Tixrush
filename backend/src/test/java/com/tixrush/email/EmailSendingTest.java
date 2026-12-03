package com.tixrush.email;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** The email worker and the Resend call, without RabbitMQ or the network. */
class EmailSendingTest {

    private final EmailProperties props = new EmailProperties("", "TixRush <t@example.com>", true, "https://tixrush.test/");
    private final EmailComposer composer = new EmailComposer(props);

    @Test
    void worker_buildsTheEmail_andPassesTheIdempotencyKeyOn() {
        List<String> keys = new ArrayList<>();
        List<OutgoingEmail> sent = new ArrayList<>();
        EmailListener listener = new EmailListener(composer, (email, key) -> {
            sent.add(email);
            keys.add(key);
        });

        listener.onEmail(new EmailRequested(EmailKind.SIGNUP_CODE, "fan@example.com", Map.of("code", "042917"), "signup-abc"));

        assertThat(keys).containsExactly("signup-abc");
        OutgoingEmail email = sent.getFirst();
        assertThat(email.to()).isEqualTo("fan@example.com");
        assertThat(email.subject()).isEqualTo("042917 is your TixRush code");
        assertThat(email.text()).contains("042917").contains("15 minutes");
        assertThat(email.html()).contains("042917").contains("https://tixrush.test"); // no trailing slash
    }

    @Test
    void resetEmail_hasTheLink_andHtmlIsEscaped() {
        OutgoingEmail email = composer.compose(new EmailRequested(EmailKind.PASSWORD_RESET, "fan@example.com",
                Map.of("link", "https://tixrush.test/reset-password?token=a&b=<x>"), "reset-1"));

        assertThat(email.text()).contains("https://tixrush.test/reset-password?token=a&b=<x>");
        assertThat(email.html()).contains("token=a&amp;b=&lt;x&gt;").doesNotContain("<x>");
    }

    @Test
    void resend_getsOnePost_withKeyAuthAndAttachments() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer re_test_key"))
                .andExpect(header("Idempotency-Key", "order-confirmed-1"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.from").value("TixRush <t@example.com>"))
                .andExpect(jsonPath("$.to[0]").value("fan@example.com"))
                .andExpect(jsonPath("$.attachments[0].filename").value("tickets.pdf"))
                .andExpect(jsonPath("$.attachments[0].content")
                        .value(Base64.getEncoder().encodeToString("%PDF-1.7".getBytes(StandardCharsets.US_ASCII))))
                .andRespond(withSuccess("{\"id\":\"em_1\"}", MediaType.APPLICATION_JSON));

        new ResendEmailSender(builder, " re_test_key ", "TixRush <t@example.com>").send(new OutgoingEmail(
                "fan@example.com", "Your tickets", "<p>hi</p>", "hi",
                List.of(new OutgoingEmail.Attachment("tickets.pdf", "application/pdf", "%PDF-1.7".getBytes(StandardCharsets.US_ASCII)))),
                "order-confirmed-1");

        server.verify();
    }

    @Test
    void resend_refusing_throws_soRabbitRetriesThenParksIt() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"The domain is not verified\"}"));

        ResendEmailSender sender = new ResendEmailSender(builder, "re_test_key", "TixRush <t@example.com>");
        assertThatThrownBy(() -> sender.send(new OutgoingEmail("fan@example.com", "s", "<p>h</p>", "h"), "k"))
                .hasMessageContaining("403").hasMessageContaining("domain is not verified");
    }
}
