package com.ft.forma.service;

import org.springframework.http.HttpStatus;

/** A refused password change. Never 401: the app would treat that as an expired access token. */
public class PasswordChangeException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private PasswordChangeException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    static PasswordChangeException notSet() {
        return new PasswordChangeException(HttpStatus.CONFLICT, "PASSWORD_NOT_SET",
                "This account has no password yet. Use \"Forgot password\" to set one by email.");
    }

    static PasswordChangeException incorrect() {
        return new PasswordChangeException(HttpStatus.BAD_REQUEST, "CURRENT_PASSWORD_INCORRECT",
                "Your current password is not correct.");
    }

    static PasswordChangeException unchanged() {
        return new PasswordChangeException(HttpStatus.BAD_REQUEST, "PASSWORD_UNCHANGED",
                "The new password must be different from the current one.");
    }
}
