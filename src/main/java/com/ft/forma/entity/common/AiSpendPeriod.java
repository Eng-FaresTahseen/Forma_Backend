package com.ft.forma.entity.common;

import jakarta.persistence.*;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Spend ledger row for one scope (a provider name, or ALL) and one budget window (3B-3). Written ONLY by
 * PostgresSpendStore with atomic SQL; this entity exists so Hibernate creates the table and the admin
 * API can read it. Equivalent SQL: db/migrations/012_ai_spend_protection.sql.
 */
@Entity
@Table(name = "ai_spend_period")
@IdClass(AiSpendPeriod.Pk.class)
public class AiSpendPeriod {

    public static class Pk implements Serializable {
        private String scope;
        private String periodType;
        private LocalDate periodStart;
        public Pk() {}
        public Pk(String scope, String periodType, LocalDate periodStart) {
            this.scope = scope; this.periodType = periodType; this.periodStart = periodStart;
        }
        @Override public boolean equals(Object o) {
            return o instanceof Pk p && Objects.equals(scope, p.scope) && Objects.equals(periodType, p.periodType)
                    && Objects.equals(periodStart, p.periodStart);
        }
        @Override public int hashCode() { return Objects.hash(scope, periodType, periodStart); }
    }

    @Id @Column(name = "scope", length = 16, nullable = false) private String scope;
    @Id @Column(name = "period_type", length = 8, nullable = false) private String periodType;
    @Id @Column(name = "period_start", nullable = false) private LocalDate periodStart;
    @Column(name = "reserved_usd", precision = 20, scale = 10, nullable = false) private BigDecimal reservedUsd;
    @Column(name = "settled_usd", precision = 20, scale = 10, nullable = false) private BigDecimal settledUsd;
    @Column(name = "overrun_usd", precision = 20, scale = 10, nullable = false) private BigDecimal overrunUsd;
    @Column(name = "unknown_cost_count", nullable = false) private long unknownCostCount;
    @Column(name = "denied_count", nullable = false) private long deniedCount;
    @Column(name = "warn_level", nullable = false) private int warnLevel;
    @Column(name = "first_hard_stop_at") private Instant firstHardStopAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    protected AiSpendPeriod() {}

    public String getScope() { return scope; }
    public String getPeriodType() { return periodType; }
    public LocalDate getPeriodStart() { return periodStart; }
    public BigDecimal getReservedUsd() { return reservedUsd; }
    public BigDecimal getSettledUsd() { return settledUsd; }
    public BigDecimal getOverrunUsd() { return overrunUsd; }
    public long getUnknownCostCount() { return unknownCostCount; }
    public long getDeniedCount() { return deniedCount; }
    public int getWarnLevel() { return warnLevel; }
    public Instant getFirstHardStopAt() { return firstHardStopAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
