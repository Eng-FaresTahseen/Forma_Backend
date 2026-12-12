package com.ft.forma.entity.identity;

/**
 * What a user may do in the application. Separate from {@link UserPlan} (FREE / PREMIUM):
 * a Premium user is NOT an administrator and an administrator is not automatically Premium.
 * Stored as text in users.role. Spring authority = ROLE_ + name().
 */
public enum UserRole {
    USER,
    ADMIN;

    /** The Spring Security authority for this role (ROLE_USER, ROLE_ADMIN). */
    public String authority() {
        return "ROLE_" + name();
    }

    /**
     * Maps a stored value to a role. Anything that is not exactly "ADMIN" (null, blank, an
     * unknown value) is USER: an unrecognised value must never grant privileges.
     */
    public static UserRole fromStored(String value) {
        return value != null && ADMIN.name().equals(value.trim()) ? ADMIN : USER;
    }
}
