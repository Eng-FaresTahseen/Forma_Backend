package com.ft.forma.entity.common;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Monthly AI usage of ONE user (table ai_usage_ledger, Milestone 3C-2B), keyed by (user_id, period_start), period =
 * [periodStart, periodEnd). Derived from ai_usage_event by idempotent recomputation; never an extra tracking source.
 * Two accounting dimensions, deliberately separate:
 *  - USER consumption (tokens, completed/unmetered operations): one successful attempt per operation, so provider
 *    retries/fallbacks never charge the user twice.
 *  - PROVIDER cost (attempts, provider cost, unknown-cost attempts): every attempt, including failed billable ones.
 * Read-only in Java: rows are written by native statements in {@code AiUsageLedgerRepository}. pending_* (3C-2C) are changed only by the reservation service.
 */
@Entity
@Table(name = "ai_usage_ledger",
        uniqueConstraints = @UniqueConstraint(name = "uk_ai_usage_ledger_user_period", columnNames = {"user_id", "period_start"}),
        indexes = @Index(name = "idx_ai_usage_ledger_period", columnList = "period_start"))
public class AiUsageLedger {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "period_start", nullable = false, updatable = false)
    private Instant periodStart;

    @Column(name = "period_end", nullable = false, updatable = false)
    private Instant periodEnd;

    @Column(name = "input_tokens", nullable = false, columnDefinition = "bigint not null default 0")
    private long inputTokens;

    @Column(name = "output_tokens", nullable = false, columnDefinition = "bigint not null default 0")
    private long outputTokens;

    @Column(name = "total_tokens", nullable = false, columnDefinition = "bigint not null default 0")
    private long totalTokens;

    @Column(name = "completed_operations", nullable = false, columnDefinition = "bigint not null default 0")
    private long completedOperations;

    @Column(name = "unmetered_operations", nullable = false, columnDefinition = "bigint not null default 0")
    private long unmeteredOperations;

    @Column(name = "provider_attempts", nullable = false, columnDefinition = "bigint not null default 0")
    private long providerAttempts;

    @Column(name = "provider_cost_usd", precision = 20, scale = 10, nullable = false, columnDefinition = "numeric(20,10) not null default 0")
    private BigDecimal providerCostUsd = BigDecimal.ZERO;

    @Column(name = "unknown_cost_attempts", nullable = false, columnDefinition = "bigint not null default 0")
    private long unknownCostAttempts;

    /** 3C-2C: reserved, not yet settled. Never part of the settled counters above. */
    @Column(name = "pending_tokens", nullable = false, columnDefinition = "bigint not null default 0")
    private long pendingTokens;

    @Column(name = "pending_cost_usd", precision = 20, scale = 10, nullable = false, columnDefinition = "numeric(20,10) not null default 0")
    private BigDecimal pendingCostUsd = BigDecimal.ZERO;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AiUsageLedger() {}

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public Instant getPeriodStart() { return periodStart; }
    public Instant getPeriodEnd() { return periodEnd; }
    public long getInputTokens() { return inputTokens; }
    public long getOutputTokens() { return outputTokens; }
    public long getTotalTokens() { return totalTokens; }
    public long getCompletedOperations() { return completedOperations; }
    public long getUnmeteredOperations() { return unmeteredOperations; }
    public long getProviderAttempts() { return providerAttempts; }
    public BigDecimal getProviderCostUsd() { return providerCostUsd; }
    public long getUnknownCostAttempts() { return unknownCostAttempts; }
    public long getPendingTokens() { return pendingTokens; }
    public BigDecimal getPendingCostUsd() { return pendingCostUsd; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
