package com.ft.forma.service;

import org.springframework.http.HttpStatus;

/**
 * A refused password-reset step. Carries a stable machine-readable {@code code} and a message written for people.
 * Mapped to the usual error body by GlobalExceptionHandler.
 *
 * There is exactly ONE refusal for a bad reset code (unknown email, unverified account, no code, wrong, expired,
 * consumed, locked): distinguishing them would tell a caller which emails have an account.
 */
public class PasswordResetException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public PasswordResetException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    static PasswordResetException invalidCode() {
        return new PasswordResetException(HttpStatus.BAD_REQUEST, "PASSWORD_RESET_CODE_INVALID",
                "That code is not valid or has expired. Please request a new one.");
    }
}
