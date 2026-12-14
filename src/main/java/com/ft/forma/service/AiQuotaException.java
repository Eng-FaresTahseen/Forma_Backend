package com.ft.forma.service;

/** A reservation was refused (or misused). Thrown from a transactional method so everything it changed rolls back. */
public class AiQuotaException extends RuntimeException {

    public enum Reason {
        INVALID_REQUEST, USER_NOT_FOUND, PLAN_NOT_ENTITLED, UNKNOWN_FEATURE, FEATURE_DISABLED,
        TOKENS_EXHAUSTED, COST_EXHAUSTED, COST_UNKNOWN, IDEMPOTENCY_CONFLICT,
        // 3C-2D settlement
        RESERVATION_NOT_FOUND, RESERVATION_RELEASED, SETTLEMENT_CONFLICT, DUPLICATE_OPERATION, USAGE_NOT_RECORDED,
        INVALID_SETTLEMENT
    }

    private final Reason reason;

    public AiQuotaException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
