package com.ft.forma.security;

import java.util.UUID;

/**
 * Looks up, on every authenticated request, whether the account's email is verified. Like the role, it is read from the
 * database and never from the token, a header or a body, so verifying takes effect on the very next request.
 */
public interface UserVerificationResolver {

    boolean isEmailVerified(UUID userId);
}
