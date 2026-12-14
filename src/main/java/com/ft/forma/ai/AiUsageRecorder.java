package com.ft.forma.ai;

import com.ft.forma.entity.identity.UserPlan;

import java.time.Instant;
import java.util.UUID;

/** Receives one record per provider attempt (success or failure). Must never throw. */
public interface AiUsageRecorder {

    /** Outcome of one provider attempt. (Timeouts are not distinguishable from TRANSIENT failures.) */
    enum AttemptStatus {
        SUCCESS, RATE_LIMITED, FAILED;

        public static AttemptStatus of(boolean success, FailureKind failure) {
            if (success) return SUCCESS;
            return failure == FailureKind.RATE_LIMITED ? RATE_LIMITED : FAILED;
        }
    }

    /**
     * @param operationId one id per logical AI call (router.generate); shared by all its attempts
     * @param attemptSeq  1-based attempt number inside the operation; (operationId, attemptSeq) is unique
     * @param usage       what the vendor reported for THIS attempt (never null)
     */
    record UsageRecord(
            UUID userId,
            UserPlan plan,
            String feature,
            AiProviderType provider,
            String model,
            AiCapability capability,
            boolean success,
            FailureKind failure,       // null on success
            TokenUsage usage,
            long latencyMs,
            Instant at,
            UUID operationId,
            int attemptSeq
    ) {
        public UsageRecord {
            usage = usage == null ? TokenUsage.UNKNOWN : usage;
        }

        public AttemptStatus attemptStatus() { return AttemptStatus.of(success, failure); }
        public int inputTokens() { return usage.inputOrZero(); }
        public int outputTokens() { return usage.outputOrZero(); }
    }

    void record(UsageRecord record);

    AiUsageRecorder NOOP = r -> { };
}
