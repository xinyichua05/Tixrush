package com.tixrush.email;

import java.util.List;

/** A finished email, ready to hand to the sender: both an HTML and a plain-text version, plus files. */
public record OutgoingEmail(String to, String subject, String html, String text, List<Attachment> attachments) {

    public record Attachment(String filename, String contentType, byte[] content) {
    }

    public OutgoingEmail(String to, String subject, String html, String text) {
        this(to, subject, html, text, List.of());
    }
}
