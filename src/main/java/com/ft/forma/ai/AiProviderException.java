package com.ft.forma.ai;

/** Thrown by an {@link AiProvider}. Never carries keys or user text. */
public class AiProviderException extends RuntimeException {

    private final FailureKind kind;
    private final int httpStatus;
    private final long retryAfterSeconds;

    public AiProviderException(FailureKind kind, String message) {
        this(kind, message, 0, 0);
    }

    public AiProviderException(FailureKind kind, String message, int httpStatus, long retryAfterSeconds) {
        super(message);
        this.kind = kind;
        this.httpStatus = httpStatus;
        this.retryAfterSeconds = Math.max(0, retryAfterSeconds);
    }

    public FailureKind kind() { return kind; }
    public int httpStatus() { return httpStatus; }
    /** From a Retry-After header, 0 when unknown. */
    public long retryAfterSeconds() { return retryAfterSeconds; }
}
