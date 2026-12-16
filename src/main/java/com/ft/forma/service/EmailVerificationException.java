package com.ft.forma.service;

import org.springframework.http.HttpStatus;

/**
 * A refused verification step. Carries a stable machine-readable {@code code} the app can switch on, a message written
 * for people, and (for 429) how long to wait. Mapped to the usual error body by GlobalExceptionHandler.
 */
public class EmailVerificationException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Long retryAfterSeconds;

    public EmailVerificationException(HttpStatus status, String code, String message, Long retryAfterSeconds) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
    public Long retryAfterSeconds() { return retryAfterSeconds; }

    static EmailVerificationException invalid() {
        return new EmailVerificationException(HttpStatus.BAD_REQUEST, "EMAIL_CODE_INVALID",
                "That code is not valid. Please check it and try again.", null);
    }

    static EmailVerificationException expired() {
        return new EmailVerificationException(HttpStatus.BAD_REQUEST, "EMAIL_CODE_EXPIRED",
                "That code has expired. Please request a new one.", null);
    }

    static EmailVerificationException attemptsExceeded() {
        return new EmailVerificationException(HttpStatus.TOO_MANY_REQUESTS, "EMAIL_CODE_ATTEMPTS_EXCEEDED",
                "Too many incorrect codes. Please request a new code.", null);
    }

    static EmailVerificationException cooldown(long seconds) {
        return new EmailVerificationException(HttpStatus.TOO_MANY_REQUESTS, "EMAIL_RESEND_COOLDOWN",
                "Please wait " + seconds + " seconds before requesting another code.", seconds);
    }

    static EmailVerificationException resendLimit(long seconds) {
        return new EmailVerificationException(HttpStatus.TOO_MANY_REQUESTS, "EMAIL_RESEND_LIMIT",
                "Too many codes requested. Please try again later.", seconds);
    }

    static EmailVerificationException sendFailed() {
        return new EmailVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_SEND_FAILED",
                "We could not send the email right now. Please try again in a moment.", null);
    }
}
