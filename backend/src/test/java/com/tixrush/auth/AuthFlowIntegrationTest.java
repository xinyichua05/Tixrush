package com.tixrush.auth;

import com.jayway.jsonpath.JsonPath;
import com.tixrush.TestcontainersConfiguration;
import com.tixrush.email.EmailKind;
import com.tixrush.email.RecordingEmailPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end test of the whole login flow with REAL tokens and the REAL database: signing up with a
 * proven email (code by email -> account), logging in, roles, and "forgot password".
 * Emails are recorded instead of sent (RecordingEmailPublisher), so the test can read the code.
 *
 * @Transactional on a test = everything it writes is rolled back afterwards, so the
 * database stays clean between runs.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AuthFlowIntegrationTest {

    @TestConfiguration
    static class RecordEmails {
        @Bean
        @Primary
        RecordingEmailPublisher recordingEmailPublisher() {
            return new RecordingEmailPublisher();
        }
    }

    @Autowired MockMvc mockMvc;
    @Autowired RecordingEmailPublisher emails;
    @Autowired JdbcClient jdbc;

    private static final String EVENT_BODY = """
            {
              "name": "Integration Fest",
              "venue": "Axiata Arena",
              "startsAt": "2031-05-01T12:00:00Z",
              "saleStartsAt": "2031-04-01T02:00:00Z",
              "totalTickets": 100
            }
            """;

    // ------------------------------------------------------------------ sign-up with a code

    @Test
    void signUp_noAccountUntilTheEmailedCodeComesBack() throws Exception {
        String email = newEmail();

        post("/api/auth/register", creds(email, "supersecret"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("VERIFY_EMAIL"))
                .andExpect(jsonPath("$.token").doesNotExist());
        assertThat(userExists(email)).as("not an account yet").isFalse();
        post("/api/auth/login", creds(email, "supersecret")).andExpect(status().isUnauthorized());

        String code = emails.last(EmailKind.SIGNUP_CODE, email).param("code");
        assertThat(code).matches("\\d{6}");
        post("/api/auth/register/verify", "{\"email\":\"" + email.toUpperCase() + "\",\"code\":\"" + code + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.token").isNotEmpty());

        assertThat(userExists(email)).isTrue();
        login(creds(email, "supersecret"));
    }

    @Test
    void wrongCodes_countDown_andAfterFiveEvenTheRightCodeIsRefused() throws Exception {
        String email = newEmail();
        post("/api/auth/register", creds(email, "supersecret")).andExpect(status().isAccepted());
        String code = emails.last(EmailKind.SIGNUP_CODE, email).param("code");
        String wrong = code.equals("000000") ? "111111" : "000000";

        post("/api/auth/register/verify", verify(email, wrong))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Wrong code. 4 tries left."));
        for (int i = 0; i < 4; i++) {
            post("/api/auth/register/verify", verify(email, wrong)).andExpect(status().isBadRequest());
        }
        post("/api/auth/register/verify", verify(email, code))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Too many wrong codes. Send yourself a new one."));
        assertThat(userExists(email)).isFalse();
    }

    @Test
    void anExpiredCode_isRefused() throws Exception {
        String email = newEmail();
        post("/api/auth/register", creds(email, "supersecret")).andExpect(status().isAccepted());
        String code = emails.last(EmailKind.SIGNUP_CODE, email).param("code");
        jdbc.sql("update pending_registrations set expires_at = now() - interval '1 second' where email = :e")
                .param("e", email).update();

        post("/api/auth/register/verify", verify(email, code))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("That code has expired. Send yourself a new one."));
    }

    @Test
    void resend_atMostOnceAMinute_andTheNewCodeWorks() throws Exception {
        String email = newEmail();
        post("/api/auth/register", creds(email, "supersecret")).andExpect(status().isAccepted());

        post("/api/auth/register/resend", "{\"email\":\"" + email + "\"}")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));

        jdbc.sql("update pending_registrations set last_sent_at = now() - interval '61 seconds' where email = :e")
                .param("e", email).update();
        String oldCode = emails.last(EmailKind.SIGNUP_CODE, email).param("code");
        post("/api/auth/register/resend", "{\"email\":\"" + email + "\"}").andExpect(status().isAccepted());
        String newCode = emails.last(EmailKind.SIGNUP_CODE, email).param("code");
        assertThat(emails.count(EmailKind.SIGNUP_CODE, email)).isEqualTo(2);

        if (!newCode.equals(oldCode)) {
            post("/api/auth/register/verify", verify(email, oldCode)).andExpect(status().isBadRequest());
        }
        post("/api/auth/register/verify", verify(email, newCode)).andExpect(status().isCreated());
    }

    @Test
    void duplicateEmail_returns409() throws Exception {
        post("/api/auth/register", creds("admin@tixrush.local", "supersecret")).andExpect(status().isConflict());
    }

    // ------------------------------------------------------------------ forgot password

    @Test
    void forgotPassword_linkWorksOnce_andTheNewPasswordLogsIn() throws Exception {
        String email = registeredUser("supersecret");

        post("/api/auth/password/forgot", "{\"email\":\"" + email + "\"}").andExpect(status().isAccepted());
        String link = emails.last(EmailKind.PASSWORD_RESET, email).param("link");
        assertThat(link).startsWith("http://localhost:5173/reset-password?token=");
        String token = link.substring(link.indexOf("token=") + 6);

        post("/api/auth/password/reset", "{\"token\":\"" + token + "\",\"password\":\"brand-new-pw\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
        post("/api/auth/password/reset", "{\"token\":\"" + token + "\",\"password\":\"another-pw-1\"}")
                .andExpect(status().isBadRequest()); // used once already

        post("/api/auth/login", creds(email, "supersecret")).andExpect(status().isUnauthorized());
        login(creds(email, "brand-new-pw"));
    }

    @Test
    void forgotPassword_saysTheSameForUnknownEmails_andSendsNothing() throws Exception {
        String nobody = newEmail();
        post("/api/auth/password/forgot", "{\"email\":\"" + nobody + "\"}").andExpect(status().isAccepted());
        assertThat(emails.count(EmailKind.PASSWORD_RESET, nobody)).isZero();
    }

    @Test
    void forgotPassword_atMostThreeLinksPer15Minutes() throws Exception {
        String email = registeredUser("supersecret");
        for (int i = 0; i < 5; i++) {
            post("/api/auth/password/forgot", "{\"email\":\"" + email + "\"}").andExpect(status().isAccepted());
        }
        assertThat(emails.count(EmailKind.PASSWORD_RESET, email)).isEqualTo(3);
    }

    @Test
    void anExpiredResetLink_isRefused() throws Exception {
        String email = registeredUser("supersecret");
        post("/api/auth/password/forgot", "{\"email\":\"" + email + "\"}").andExpect(status().isAccepted());
        String link = emails.last(EmailKind.PASSWORD_RESET, email).param("link");
        jdbc.sql("update password_resets set expires_at = now() - interval '1 second'").update();

        post("/api/auth/password/reset", "{\"token\":\"" + link.substring(link.indexOf("token=") + 6) + "\",\"password\":\"brand-new-pw\"}")
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ login + roles (unchanged)

    @Test
    void userCanLogin_butCannotCreateEvents() throws Exception {
        String email = registeredUser("supersecret");
        String token = login(creds(email, "supersecret"));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(EVENT_BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    void seededAdminCanCreateEvents() throws Exception {
        String token = login(creds("admin@tixrush.local", "admin12345"));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(EVENT_BODY))
                .andExpect(status().isCreated());
    }

    @Test
    void seededDemoStaff_canUseTheGate_butNotTheAdminPages() throws Exception {
        assertThat(jdbc.sql("select role from users where email = 'gate@tixrush.local'").query(String.class).single())
                .isEqualTo("STAFF");
        String token = login(creds("gate@tixrush.local", "gate12345"));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/gate/events")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/admin/staff")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void wrongPassword_returns401() throws Exception {
        post("/api/auth/login", creds("admin@tixrush.local", "wrong-password"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid email or password"));
    }

    @Test
    void tamperedToken_returns401() throws Exception {
        String token = login(creds("admin@tixrush.local", "admin12345"));
        String tampered = token.substring(0, token.length() - 2) + "xx"; // break the signature

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/events")
                        .header("Authorization", "Bearer " + tampered)
                        .contentType(MediaType.APPLICATION_JSON).content(EVENT_BODY))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions post(String url, String json) throws Exception {
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    /** Signs up and confirms the code, like a real person would. */
    private String registeredUser(String password) throws Exception {
        String email = newEmail();
        post("/api/auth/register", creds(email, password)).andExpect(status().isAccepted());
        post("/api/auth/register/verify", verify(email, emails.last(EmailKind.SIGNUP_CODE, email).param("code")))
                .andExpect(status().isCreated());
        return email;
    }

    private String login(String creds) throws Exception {
        String json = post("/api/auth/login", creds).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.token");
    }

    private boolean userExists(String email) {
        return jdbc.sql("select exists (select 1 from users where email = :e)").param("e", email)
                .query(Boolean.class).single();
    }

    private static String newEmail() {
        return "fan-" + UUID.randomUUID() + "@example.com";
    }

    private static String creds(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private static String verify(String email, String code) {
        return "{\"email\":\"" + email + "\",\"code\":\"" + code + "\"}";
    }
}
