package com.tixrush.user;

/** What a user is allowed to do. Stored as text ("USER"/"ADMIN"/"STAFF") in the users.role column. */
public enum Role {
    USER,
    ADMIN,
    /** Gate staff: can scan tickets at the door (/api/gate/**). Admins give and take this role. */
    STAFF
}
