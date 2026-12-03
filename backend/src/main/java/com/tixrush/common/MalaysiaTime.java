package com.tixrush.common;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Times printed by the server (PDF tickets, emails) are shown in Malaysian time: the shows are in
 * Malaysia, and an email or a PDF can't adjust to the reader's own clock the way the website does.
 */
public final class MalaysiaTime {

    public static final ZoneId ZONE = ZoneId.of("Asia/Kuala_Lumpur");

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a", Locale.ENGLISH).withZone(ZONE);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH).withZone(ZONE);

    private MalaysiaTime() {
    }

    /** "Sat 30 Jan 2027, 8:00 PM" */
    public static String dateTime(Instant t) {
        return t == null ? "" : DATE_TIME.format(t);
    }

    /** "8:00 PM" */
    public static String time(Instant t) {
        return t == null ? "" : TIME.format(t);
    }
}
