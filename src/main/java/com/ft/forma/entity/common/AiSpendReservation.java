package com.ft.forma.entity.common;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One spend reservation per provider attempt (3B-3). unique (operation_id, attempt_seq) is the same
 * correlation key as ai_usage_event, so an attempt can be reserved and settled at most once. Written
 * ONLY by PostgresSpendStore; read by the admin API. No prompt text, no user ids, no provider bodies.
 */
@Entity
@Table(name = "ai_spend_reservation",
        uniqueConstraints = @UniqueConstraint(name = "uk_ai_spend_res_attempt", columnNames = {"operation_id", "attempt_seq"}),
        indexes = {
                @Index(name = "idx_ai_spend_res_status_expiry", columnList = "status, expires_at"),
                @Index(name = "idx_ai_spend_res_created", columnList = "created_at")
        })
public class AiSpendReservation {

    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "operation_id", nullable = false) private UUID operationId;
    @Column(name = "attempt_seq", nullable = false) private int attemptSeq;
    @Column(name = "provider", length = 16, nullable = false) private String provider;
    @Column(name = "model", length = 120, nullable = false) private String model;
    /** RESERVED, SETTLED or RELEASED. */
    @Column(name = "status", length = 12, nullable = false) private String status;
    @Column(name = "reserved_usd", precision = 20, scale = 10, nullable = false) private BigDecimal reservedUsd;
    @Column(name = "actual_usd", precision = 20, scale = 10) private BigDecimal actualUsd;
    @Column(name = "overrun_usd", precision = 20, scale = 10) private BigDecimal overrunUsd;
    @Column(name = "unknown_cost", nullable = false) private boolean unknownCost;
    /** How it was closed, e.g. SETTLED, RELEASED_NO_USAGE, EXPIRED_RECONCILED, UNRESERVED. */
    @Column(name = "resolution", length = 40) private String resolution;
    @Column(name = "daily_start", nullable = false) private LocalDate dailyStart;
    @Column(name = "monthly_start", nullable = false) private LocalDate monthlyStart;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "settled_at") private Instant settledAt;

    protected AiSpendReservation() {}

    public UUID getId() { return id; }
    public UUID getOperationId() { return operationId; }
    public int getAttemptSeq() { return attemptSeq; }
    public String getProvider() { return provider; }
    public String getModel() { return model; }
    public String getStatus() { return status; }
    public BigDecimal getReservedUsd() { return reservedUsd; }
    public BigDecimal getActualUsd() { return actualUsd; }
    public BigDecimal getOverrunUsd() { return overrunUsd; }
    public boolean isUnknownCost() { return unknownCost; }
    public String getResolution() { return resolution; }
    public LocalDate getDailyStart() { return dailyStart; }
    public LocalDate getMonthlyStart() { return monthlyStart; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getSettledAt() { return settledAt; }
}
