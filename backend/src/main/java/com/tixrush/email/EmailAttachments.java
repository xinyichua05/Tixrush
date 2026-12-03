package com.tixrush.email;

import java.util.List;

/**
 * Adds files to an email at the moment it is sent (the PDF tickets of an order confirmation).
 * Files are made by the worker, never carried through RabbitMQ: queue messages stay tiny, and the
 * PDF always shows the tickets as they are when the email goes out.
 *
 * Any Spring bean implementing this is asked about every email; return an empty list to add nothing.
 */
public interface EmailAttachments {

    List<OutgoingEmail.Attachment> attachmentsFor(EmailRequested email);
}
