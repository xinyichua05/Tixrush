package com.tixrush.email;

/** Every email TixRush sends. EmailComposer has the words for each. */
public enum EmailKind {
    /** params: code */
    SIGNUP_CODE,
    /** params: link */
    PASSWORD_RESET,
    /** params: reservationId, event, when, venue, tickets, link. The PDF tickets are attached when sent. */
    ORDER_CONFIRMED,
    /** params: event, deadline ("8:42 PM"), link. "Your tickets are held for 2 more minutes." */
    HOLD_EXPIRING
}
