package com.tixrush.email;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * Turns a queued EmailRequested into the actual email: subject, HTML and plain text.
 *
 * Deliberately simple HTML (one centred card, inline styles): email apps ignore most CSS, and many
 * show the plain-text version instead, so both always say the same thing.
 */
@Component
public class EmailComposer {

    private final EmailProperties props;

    public EmailComposer(EmailProperties props) {
        this.props = props;
    }

    public OutgoingEmail compose(EmailRequested e) {
        return switch (e.kind()) {
            case SIGNUP_CODE -> signupCode(e.to(), e.param("code"));
            case PASSWORD_RESET -> passwordReset(e.to(), e.param("link"));
        };
    }

    private OutgoingEmail signupCode(String to, String code) {
        String subject = code + " is your TixRush code";
        String text = """
                Welcome to TixRush!

                Your code: %s

                Type it on the sign-up page to finish creating your account. It works for 15 minutes.
                If you didn't try to sign up, ignore this email: no account is made without the code.
                """.formatted(code);
        String html = card("Confirm your email",
                "<p>Type this code on the sign-up page to finish creating your account:</p>"
                        + "<p style=\"font-size:34px;font-weight:700;letter-spacing:8px;margin:24px 0;font-family:monospace\">"
                        + esc(code) + "</p>"
                        + "<p style=\"color:#666\">It works for 15 minutes. Didn't try to sign up? Ignore this email: "
                        + "no account is made without the code.</p>");
        return new OutgoingEmail(to, subject, html, text);
    }

    private OutgoingEmail passwordReset(String to, String link) {
        String subject = "Reset your TixRush password";
        String text = """
                Someone (hopefully you) asked to reset the password of your TixRush account.

                Choose a new password here (the link works once, for 30 minutes):
                %s

                Didn't ask? Ignore this email: your password stays the same.
                """.formatted(link);
        String html = card("Reset your password",
                "<p>Someone (hopefully you) asked to reset the password of your TixRush account.</p>"
                        + button("Choose a new password", link)
                        + "<p style=\"color:#666\">The link works once, for 30 minutes. Didn't ask? Ignore this "
                        + "email: your password stays the same.</p>");
        return new OutgoingEmail(to, subject, html, text);
    }

    // ------------------------------------------------------------------ building blocks

    String card(String title, String body) {
        return """
                <div style="background:#f4f3f8;padding:32px 12px;font-family:Arial,Helvetica,sans-serif;color:#15141a">
                  <div style="max-width:520px;margin:0 auto;background:#fff;border-radius:16px;padding:32px">
                    <div style="font-size:20px;font-weight:700;margin-bottom:20px">Tix<span style="color:#ff2d75">Rush</span></div>
                    <h1 style="font-size:22px;margin:0 0 12px">%s</h1>
                    %s
                  </div>
                  <p style="text-align:center;color:#999;font-size:12px;margin-top:16px">%s</p>
                </div>
                """.formatted(esc(title), body, esc(props.site()));
    }

    String button(String label, String link) {
        return "<p style=\"margin:24px 0\"><a href=\"" + esc(link) + "\" style=\"background:#ff2d75;color:#fff;"
                + "padding:12px 20px;border-radius:10px;text-decoration:none;font-weight:700\">" + esc(label) + "</a></p>";
    }

    static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s);
    }
}
