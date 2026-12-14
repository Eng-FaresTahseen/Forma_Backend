package com.ft.forma.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Admin-only spend views (3B-3). Company spend: never returned by a user endpoint. No user ids, prompts,
 * provider bodies or keys. Amounts are USD (provider inference only, see 3B-2).
 */
public final class AdminSpendDtos {

    private AdminSpendDtos() {}

    /**
     * One scope (a provider name or ALL) in one window.
     * state: OK | WARNING | HARD_STOP | NO_CEILING (provider row without its own ceiling, bounded by ALL) |
     * UNCONFIGURED (ALL without a ceiling in ENFORCE mode: paid attempts are denied) | UNLIMITED (DEV_UNLIMITED mode).
     */
    public record ScopeState(
            String scope, String periodType, LocalDate periodStart,
            BigDecimal ceilingUsd, BigDecimal reservedUsd, BigDecimal settledUsd, BigDecimal committedUsd,
            BigDecimal remainingUsd, BigDecimal percentUsed, String state, int warnLevel,
            BigDecimal overrunUsd, long unknownCostCount, long deniedCount, Instant firstHardStopAt) {}

    public record Overview(
            String mode, String timezone, boolean overallCeilingsConfigured, List<Integer> warnPercents,
            Instant generatedAt, LocalDate dailyPeriodStart, LocalDate monthlyPeriodStart,
            List<ScopeState> daily, List<ScopeState> monthly, long openReservations, String note) {}

    public record PeriodPage(List<ScopeState> items, int page, int size, long totalItems, int totalPages) {}

    public record ReservationView(
            UUID id, UUID operationId, int attemptSeq, String provider, String model, String status,
            BigDecimal reservedUsd, BigDecimal actualUsd, BigDecimal overrunUsd, boolean unknownCost, String resolution,
            Instant createdAt, Instant expiresAt, Instant settledAt) {}

    public record ReservationPage(List<ReservationView> items, int page, int size, long totalItems, int totalPages) {}
}
