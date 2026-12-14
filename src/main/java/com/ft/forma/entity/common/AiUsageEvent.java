package com.ft.forma.entity.common;

import jakarta.persistence.*;

import com.ft.forma.ai.cost.CostResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One row per AI provider attempt (success or failure): which provider and model served (or
 * failed) which user's request, with token counts and latency. Written by the router so that
 * Milestone 2's admin analytics can read it. Plain columns (no foreign keys) so a deleted user
 * never blocks the log. The table is created by Hibernate (ddl-auto=update); the equivalent
 * SQL is in db/migrations/001_ai_usage_event.sql.
 */
@Entity
@Table(
        name = "ai_usage_event",
        indexes = {
                @Index(name = "idx_ai_usage_created", columnList = "created_at"),
                @Index(name = "idx_ai_usage_user_created", columnList = "user_id, created_at"),
                @Index(name = "uk_ai_usage_op_attempt", columnList = "operation_id, attempt_seq", unique = true),
                @Index(name = "idx_ai_usage_provider_model", columnList = "provider, model, created_at")
        })
public class AiUsageEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id")
    private UUID userId;

    /** FREE or PRO (PREMIUM in rows written before 3C-1) at the time of the call. */
    @Column(name = "plan", length = 16, nullable = false)
    private String plan;

    /** What the call was for, e.g. COACH_CHAT. */
    @Column(name = "feature", length = 32, nullable = false)
    private String feature;

    /** GROQ, OPENROUTER or GEMINI. */
    @Column(name = "provider", length = 16, nullable = false)
    private String provider;

    @Column(name = "model", length = 120, nullable = false)
    private String model;

    /** TEXT or VISION. */
    @Column(name = "capability", length = 16, nullable = false)
    private String capability;

    @Column(name = "success", nullable = false)
    private boolean success;

    /** RATE_LIMITED, AUTH, TRANSIENT... empty on success. */
    @Column(name = "failure_kind", length = 24)
    private String failureKind;

    @Column(name = "input_tokens", nullable = false)
    private int inputTokens;

    @Column(name = "output_tokens", nullable = false)
    private int outputTokens;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    // ---- 3B-1 (all nullable: rows written before 3B-1 have NULL here = legacy, not actual usage) ----

    /** One id per logical AI call; shared by its retry/fallback attempts. */
    @Column(name = "operation_id")
    private UUID operationId;

    /** 1-based attempt number inside the operation. (operation_id, attempt_seq) is unique. */
    @Column(name = "attempt_seq")
    private Integer attemptSeq;

    /** SUCCESS, RATE_LIMITED or FAILED. */
    @Column(name = "attempt_status", length = 16)
    private String attemptStatus;

    /** ACTUAL, ESTIMATED or UNKNOWN. When not ACTUAL, input/output_tokens (0) are NOT usage. */
    @Column(name = "usage_accuracy", length = 12)
    private String usageAccuracy;

    /** Provider-reported total, as reported (may include thinking tokens). Null = not reported. */
    @Column(name = "total_tokens")
    private Integer totalTokens;

    /** Provider-reported cached input tokens (a subset of input). Null = not reported. */
    @Column(name = "cached_input_tokens")
    private Integer cachedInputTokens;

    /** The model the provider says actually served the call (may differ from {@code model}). */
    @Column(name = "resolved_model", length = 120)
    private String resolvedModel;

    @Column(name = "provider_request_id", length = 100)
    private String providerRequestId;

    // ---- 3B-2 cost accounting (provider inference spend only, USD). All nullable. ----

    /** PROVIDER_REPORTED, CALCULATED, UNKNOWN or NO_USAGE. NULL = written before 3B-2. */
    @Column(name = "cost_status", length = 20)
    private String costStatus;

    /** Authoritative cost: provider-reported if present, else calculated. NULL = unknown (never 0 by default). */
    @Column(name = "cost_usd", precision = 20, scale = 10)
    private BigDecimal costUsd;

    @Column(name = "provider_cost_usd", precision = 20, scale = 10)
    private BigDecimal providerCostUsd;

    @Column(name = "calculated_cost_usd", precision = 20, scale = 10)
    private BigDecimal calculatedCostUsd;

    /** Version of the price row applied; with the rate snapshot below it makes the cost immutable history. */
    @Column(name = "price_version", length = 40)
    private String priceVersion;

    @Column(name = "rate_input_per_1m", precision = 20, scale = 8)
    private BigDecimal rateInputPer1m;
    @Column(name = "rate_cached_input_per_1m", precision = 20, scale = 8)
    private BigDecimal rateCachedInputPer1m;
    @Column(name = "rate_output_per_1m", precision = 20, scale = 8)
    private BigDecimal rateOutputPer1m;

    /** Token counts used in the calculation: uncached input / cached input / output. */
    @Column(name = "billed_input_tokens") private Integer billedInputTokens;
    @Column(name = "billed_cached_tokens") private Integer billedCachedTokens;
    @Column(name = "billed_output_tokens") private Integer billedOutputTokens;

    @Column(name = "costed_at")
    private Instant costedAt;

    protected AiUsageEvent() {}

    /** Stores the cost of this attempt (3B-2). */
    public void applyCost(CostResult c) {
        this.costStatus = c.status().name();
        this.costUsd = c.costUsd();
        this.providerCostUsd = c.providerCostUsd();
        this.calculatedCostUsd = c.calculatedCostUsd();
        this.priceVersion = c.priceVersion();
        this.rateInputPer1m = c.rateInputPer1m();
        this.rateCachedInputPer1m = c.rateCachedInputPer1m();
        this.rateOutputPer1m = c.rateOutputPer1m();
        this.billedInputTokens = c.billedInputTokens();
        this.billedCachedTokens = c.billedCachedTokens();
        this.billedOutputTokens = c.billedOutputTokens();
        this.costedAt = c.costedAt();
    }

    /** 3B-1 attempt record. input/output are 0 when the provider did not report them. */
    public AiUsageEvent(UUID userId, String plan, String feature, String provider, String model,
                        String capability, boolean success, String failureKind,
                        int inputTokens, int outputTokens, long latencyMs, Instant createdAt,
                        UUID operationId, Integer attemptSeq, String attemptStatus, String usageAccuracy,
                        Integer totalTokens, Integer cachedInputTokens, String resolvedModel,
                        String providerRequestId) {
        this(userId, plan, feature, provider, model, capability, success, failureKind,
                inputTokens, outputTokens, latencyMs, createdAt);
        this.operationId = operationId;
        this.attemptSeq = attemptSeq;
        this.attemptStatus = attemptStatus;
        this.usageAccuracy = usageAccuracy;
        this.totalTokens = totalTokens;
        this.cachedInputTokens = cachedInputTokens;
        this.resolvedModel = resolvedModel;
        this.providerRequestId = providerRequestId;
    }

    public AiUsageEvent(UUID userId, String plan, String feature, String provider, String model,
                        String capability, boolean success, String failureKind,
                        int inputTokens, int outputTokens, long latencyMs, Instant createdAt) {
        this.userId = userId;
        this.plan = plan;
        this.feature = feature;
        this.provider = provider;
        this.model = model;
        this.capability = capability;
        this.success = success;
        this.failureKind = failureKind;
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
        this.latencyMs = latencyMs;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getPlan() { return plan; }
    public String getFeature() { return feature; }
    public String getProvider() { return provider; }
    public String getModel() { return model; }
    public String getCapability() { return capability; }
    public boolean isSuccess() { return success; }
    public String getFailureKind() { return failureKind; }
    public int getInputTokens() { return inputTokens; }
    public int getOutputTokens() { return outputTokens; }
    public long getLatencyMs() { return latencyMs; }
    public Instant getCreatedAt() { return createdAt; }
    public UUID getOperationId() { return operationId; }
    public Integer getAttemptSeq() { return attemptSeq; }
    public String getAttemptStatus() { return attemptStatus; }
    public String getUsageAccuracy() { return usageAccuracy; }
    public Integer getTotalTokens() { return totalTokens; }
    public Integer getCachedInputTokens() { return cachedInputTokens; }
    public String getResolvedModel() { return resolvedModel; }
    public String getProviderRequestId() { return providerRequestId; }
    public String getCostStatus() { return costStatus; }
    public BigDecimal getCostUsd() { return costUsd; }
    public BigDecimal getProviderCostUsd() { return providerCostUsd; }
    public BigDecimal getCalculatedCostUsd() { return calculatedCostUsd; }
    public String getPriceVersion() { return priceVersion; }
    public BigDecimal getRateInputPer1m() { return rateInputPer1m; }
    public BigDecimal getRateCachedInputPer1m() { return rateCachedInputPer1m; }
    public BigDecimal getRateOutputPer1m() { return rateOutputPer1m; }
    public Integer getBilledInputTokens() { return billedInputTokens; }
    public Integer getBilledCachedTokens() { return billedCachedTokens; }
    public Integer getBilledOutputTokens() { return billedOutputTokens; }
    public Instant getCostedAt() { return costedAt; }
}
