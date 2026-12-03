package com.tixrush.email;

/** Every email TixRush sends. EmailTemplates has the words for each. */
public enum EmailKind {
    /** params: code */
    SIGNUP_CODE,
    /** params: link */
    PASSWORD_RESET
}
