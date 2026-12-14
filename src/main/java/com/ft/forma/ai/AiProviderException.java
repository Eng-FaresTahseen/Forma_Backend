package com.ft.forma.ai;

/** Thrown by an {@link AiProvider}. Never carries keys or user text. */
public class AiProviderException extends RuntimeException {

    private final FailureKind kind;
    private final int httpStatus;
    private final long retryAfterSeconds;
    private final TokenUsage usage;

    public AiProviderException(FailureKind kind, String message) {
        this(kind, message, 0, 0);
    }

    /** For a 2xx answer that still failed (empty/blocked): the vendor may have billed tokens. */
    public AiProviderException(FailureKind kind, String message, TokenUsage usage) {
        this(kind, message, 0, 0, usage);
    }

    public AiProviderException(FailureKind kind, String message, int httpStatus, long retryAfterSeconds) {
        this(kind, message, httpStatus, retryAfterSeconds, null);
    }

    private AiProviderException(FailureKind kind, String message, int httpStatus, long retryAfterSeconds,
                                TokenUsage usage) {
        super(message);
        this.usage = usage == null ? TokenUsage.UNKNOWN : usage;
        this.kind = kind;
        this.httpStatus = httpStatus;
        this.retryAfterSeconds = Math.max(0, retryAfterSeconds);
    }

    public FailureKind kind() { return kind; }
    /** Usage the vendor reported with a failed 2xx answer; UNKNOWN for every other failure. */
    public TokenUsage usage() { return usage; }
    public int httpStatus() { return httpStatus; }
    /** From a Retry-After header, 0 when unknown. */
    public long retryAfterSeconds() { return retryAfterSeconds; }
}
