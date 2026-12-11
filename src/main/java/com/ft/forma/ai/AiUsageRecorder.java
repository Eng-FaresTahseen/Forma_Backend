package com.ft.forma.ai;

import com.ft.forma.entity.identity.UserPlan;

import java.time.Instant;
import java.util.UUID;

/** Receives one record per provider attempt (success or failure). Must never throw. */
public interface AiUsageRecorder {

    record UsageRecord(
            UUID userId,
            UserPlan plan,
            String feature,
            AiProviderType provider,
            String model,
            AiCapability capability,
            boolean success,
            FailureKind failure,       // null on success
            int inputTokens,
            int outputTokens,
            long latencyMs,
            Instant at
    ) {}

    void record(UsageRecord record);

    AiUsageRecorder NOOP = r -> { };
}
