package com.ft.forma.ai.spend;

import com.ft.forma.ai.AiProviderType;
import com.ft.forma.ai.AiRequest;
import com.ft.forma.ai.TokenUsage;
import com.ft.forma.entity.identity.UserPlan;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * The 3B-3 gate in front of EVERY paid provider attempt (each fallback and each transient retry is its
 * own admission). Contract used by the router:
 *
 *   admit(...)  -> granted (maybe tracked by a durable reservation) or denied (no provider call)
 *   settle(...) -> after the attempt, exactly once, with the vendor-reported usage; never throws
 *   abandon(..) -> the attempt ended in an unexpected exception: settle conservatively; never throws
 */
public interface SpendGuard {

    record AdmitCommand(UUID operationId, int attemptSeq, UserPlan plan, AiProviderType provider, String model,
                        AiRequest request, boolean throttledEarlier, Instant at) {}

    /**
     * @param tracked false for a zero-exposure route: no database row exists, nothing to release
     * @param amountUsd the reserved maximum exposure (zero when untracked)
     */
    record Reservation(UUID id, UUID operationId, int attemptSeq, AiProviderType provider, String model,
                       com.ft.forma.ai.AiCapability capability, BigDecimal amountUsd, boolean tracked,
                       java.time.LocalDate day, java.time.LocalDate month) {}

    enum DenyReason {
        /** ENFORCE mode and an overall ceiling is not configured. */
        NOT_CONFIGURED(true),
        PROVIDER_DAILY(true), PROVIDER_MONTHLY(true), OVERALL_DAILY(true), OVERALL_MONTHLY(true),
        /** Paid model without a price and no explicit flat reserve policy. */
        UNKNOWN_PRICE(true),
        /** The ledger could not be reached: fail closed for paid attempts. */
        STORE_UNAVAILABLE(true),
        /** Free-plan cost cap or no-paid-fallback-after-throttle rule. Not a budget exhaustion. */
        PLAN_POLICY(false);

        private final boolean budget;
        DenyReason(boolean budget) { this.budget = budget; }
        public boolean isBudget() { return budget; }
    }

    record Admission(Reservation reservation, DenyReason denial) {
        public boolean granted() { return denial == null; }
        public static Admission granted(Reservation r) { return new Admission(r, null); }
        public static Admission denied(DenyReason reason) { return new Admission(null, reason); }
    }

    Admission admit(AdmitCommand cmd);

    void settle(Reservation reservation, boolean success, TokenUsage usage, Instant at);

    void abandon(Reservation reservation, Instant at);

    /** No-op guard (used by tests and wiring that predates 3B-3): admits everything, tracks nothing. */
    SpendGuard NOOP = new SpendGuard() {
        @Override public Admission admit(AdmitCommand c) {
            return Admission.granted(new Reservation(null, c.operationId(), c.attemptSeq(), c.provider(), c.model(),
                    c.request().capability(), BigDecimal.ZERO, false, null, null));
        }
        @Override public void settle(Reservation r, boolean success, TokenUsage usage, Instant at) { }
        @Override public void abandon(Reservation r, Instant at) { }
    };
}
