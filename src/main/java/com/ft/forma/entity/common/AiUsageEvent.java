package com.ft.forma.entity.common;

import jakarta.persistence.*;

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
                @Index(name = "idx_ai_usage_provider_model", columnList = "provider, model, created_at")
        })
public class AiUsageEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id")
    private UUID userId;

    /** FREE or PREMIUM at the time of the call. */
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

    protected AiUsageEvent() {}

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
}
