package com.ft.forma.entity.common;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A reservation of monthly AI capacity (table ai_quota_reservation, Milestone 3C-2C). Belongs to exactly one user and,
 * through ledger_id, one monthly period. Rows are created and transitioned only by native conditional statements in
 * {@code AiQuotaReservationRepository} (RESERVED -> RELEASED and RESERVED -> SETTLED, 3C-2D). Settlement columns are reconciliation metadata only:
 * settled usage itself lives in the derived ledger (3C-2B).
 */
@Entity
@Table(name = "ai_quota_reservation",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_ai_quota_res_user_key", columnNames = {"user_id", "idempotency_key"}),
                @UniqueConstraint(name = "uk_ai_quota_res_user_operation", columnNames = {"user_id", "operation_id"})},
        indexes = @Index(name = "idx_ai_quota_res_ledger", columnList = "ledger_id"))
public class AiQuotaReservation {

    public enum Status { RESERVED, RELEASED, SETTLED }

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "ledger_id", nullable = false, updatable = false)
    private UUID ledgerId;

    @Column(name = "feature", length = 32, nullable = false, updatable = false)
    private String feature;

    @Column(name = "reserved_tokens", nullable = false, updatable = false)
    private long reservedTokens;

    @Column(name = "reserved_cost_usd", precision = 20, scale = 10, nullable = false, updatable = false)
    private BigDecimal reservedCostUsd;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 16, nullable = false)
    private Status status;

    @Column(name = "idempotency_key", length = 128, updatable = false)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    // ---- 3C-2D settlement metadata (all NULL until the reservation is settled; NULL = unknown, never zero)
    @Column(name = "operation_id") private UUID operationId;
    @Column(name = "outcome", length = 20) private String outcome;
    @Column(name = "usage_accuracy", length = 12) private String usageAccuracy;
    @Column(name = "cost_status", length = 12) private String costStatus;
    @Column(name = "actual_input_tokens") private Long actualInputTokens;
    @Column(name = "actual_output_tokens") private Long actualOutputTokens;
    @Column(name = "actual_total_tokens") private Long actualTotalTokens;
    @Column(name = "actual_cost_usd", precision = 20, scale = 10) private BigDecimal actualCostUsd;
    @Column(name = "token_delta") private Long tokenDelta;
    @Column(name = "cost_delta_usd", precision = 20, scale = 10) private BigDecimal costDeltaUsd;
    @Column(name = "released_tokens") private Long releasedTokens;
    @Column(name = "released_cost_usd", precision = 20, scale = 10) private BigDecimal releasedCostUsd;
    @Column(name = "overage_tokens", nullable = false, columnDefinition = "bigint not null default 0") private long overageTokens;
    @Column(name = "overage_cost_usd", precision = 20, scale = 10, nullable = false,
            columnDefinition = "numeric(20,10) not null default 0") private BigDecimal overageCostUsd = BigDecimal.ZERO;
    @Column(name = "provider_attempts") private Integer providerAttempts;

    protected AiQuotaReservation() {}

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getLedgerId() { return ledgerId; }
    public String getFeature() { return feature; }
    public long getReservedTokens() { return reservedTokens; }
    public BigDecimal getReservedCostUsd() { return reservedCostUsd; }
    public Status getStatus() { return status; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getClosedAt() { return closedAt; }
    public UUID getOperationId() { return operationId; }
    public String getOutcome() { return outcome; }
    public String getUsageAccuracy() { return usageAccuracy; }
    public String getCostStatus() { return costStatus; }
    public Long getActualInputTokens() { return actualInputTokens; }
    public Long getActualOutputTokens() { return actualOutputTokens; }
    public Long getActualTotalTokens() { return actualTotalTokens; }
    public BigDecimal getActualCostUsd() { return actualCostUsd; }
    public Long getTokenDelta() { return tokenDelta; }
    public BigDecimal getCostDeltaUsd() { return costDeltaUsd; }
    public Long getReleasedTokens() { return releasedTokens; }
    public BigDecimal getReleasedCostUsd() { return releasedCostUsd; }
    public long getOverageTokens() { return overageTokens; }
    public BigDecimal getOverageCostUsd() { return overageCostUsd; }
    public Integer getProviderAttempts() { return providerAttempts; }
}
