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
        FAILED,
        /** Scheduler (2C-1): the shared AI queue is full or the maximum wait expired. Maps to 503. */
        OVERLOADED,
        /** Scheduler (2C-1): this user already has the maximum number of AI jobs in flight. Maps to 429. */
        TOO_MANY_REQUESTS,
        /**
         * 3B-3: every remaining candidate was denied by the shared spend guard (ceiling reached, ceilings not
         * configured, unknown paid price, ledger unavailable, or a plan cost rule). Maps to 503; the user's
         * quota is refunded by the caller like any other failure.
         */
        BUDGET_EXHAUSTED
    }

    private final Reason reason;

    public AiUnavailableException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() { return reason; }
}
