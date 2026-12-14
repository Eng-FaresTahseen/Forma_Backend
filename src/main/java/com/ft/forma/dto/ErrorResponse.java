package com.ft.forma.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Map;

/**
 * Every non-2xx answer. The app shows {@code message} as-is and, for
 * validation errors, reads {@code errors} ({"field": "reason"}).
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public class ErrorResponse {

    private final int status;
    private final String error;
    private final String message;
    private final Instant timestamp;
    private final Map<String, String> errors;
    private final String code;
    private final Object usage;

    public ErrorResponse(int status, String error, String message) {
        this(status, error, message, null);
    }

    public ErrorResponse(int status, String error, String message, Map<String, String> errors) {
        this(status, error, message, errors, null, null);
    }

    /** 3C-2E: AI quota refusals carry a stable machine-readable {@code code} and an optional safe {@code usage} block. */
    public ErrorResponse(int status, String error, String message, Map<String, String> errors, String code, Object usage) {
        this.code = code;
        this.usage = usage;
        this.status = status;
        this.error = error;
        this.message = message;
        this.errors = errors;
        this.timestamp = Instant.now();
    }

    public int getStatus() {
        return status;
    }

    public String getError() {
        return error;
    }

    public String getMessage() {
        return message;
    }

    public Instant getTimestamp() {
        return timestamp;
    }

    public String getCode() {
        return code;
    }

    public Object getUsage() {
        return usage;
    }

    public Map<String, String> getErrors() {
        return errors;
    }
}
