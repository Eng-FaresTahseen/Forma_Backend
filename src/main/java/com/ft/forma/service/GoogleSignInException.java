package com.ft.forma.service;

import org.springframework.http.HttpStatus;

/** A refused Google Sign-In: a stable {@code code} and a message written for people. */
public class GoogleSignInException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private GoogleSignInException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    static GoogleSignInException invalidToken() {
        return new GoogleSignInException(HttpStatus.UNAUTHORIZED, "GOOGLE_TOKEN_INVALID",
                "Google sign-in failed. Please try again.");
    }

    static GoogleSignInException accountExists() {
        return new GoogleSignInException(HttpStatus.CONFLICT, "GOOGLE_ACCOUNT_CONFLICT",
                "An account with this email already exists. Sign in with your email and password.");
    }

    static GoogleSignInException unavailable() {
        return new GoogleSignInException(HttpStatus.SERVICE_UNAVAILABLE, "GOOGLE_SIGN_IN_UNAVAILABLE",
                "Google sign-in is not available right now. Please try again later.");
    }
}
