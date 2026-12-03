package com.tixrush.email;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tests: emails are recorded right away instead of queued after commit (a test transaction that
 * rolls back would never commit, so they'd never show up). Read the sign-up code from here.
 */
public class RecordingEmailPublisher extends EmailPublisher {

    public final List<EmailRequested> sent = new CopyOnWriteArrayList<>();

    public RecordingEmailPublisher() {
        super(null);
    }

    @Override
    public void sendAfterCommit(EmailRequested email) {
        sent.add(email);
    }

    /** The last email of this kind to this address. */
    public EmailRequested last(EmailKind kind, String to) {
        return sent.reversed().stream().filter(e -> e.kind() == kind && e.to().equals(to)).findFirst()
                .orElseThrow(() -> new AssertionError("No " + kind + " email to " + to + " in " + sent));
    }

    public long count(EmailKind kind, String to) {
        return sent.stream().filter(e -> e.kind() == kind && e.to().equals(to)).count();
    }
}
