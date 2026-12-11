package com.ft.forma.ai;

/** Every candidate model failed (or none is configured). */
public class AiUnavailableException extends RuntimeException {

    public enum Reason {
        /** No provider with a key exists for this plan/capability. */
        NOT_CONFIGURED,
        /** At least one candidate was rate limited and none succeeded. */
        BUSY,
        /** Every candidate that was tried rejected our credentials. */
        MISCONFIGURED,
        /** Anything else (timeouts, bad responses, time budget spent). */
        FAILED
    }

    private final Reason reason;

    public AiUnavailableException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() { return reason; }
}
