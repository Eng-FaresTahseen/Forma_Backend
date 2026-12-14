package com.ft.forma.ai.spend;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Durable budget ledger (3B-3). Every method is ONE short database transaction; none of them is ever
 * held open while a provider is called. Implementations must be safe across threads and application
 * instances.
 *
 * Scopes: a provider name (GROQ, GEMINI, OPENROUTER) or {@link #OVERALL}. Each reservation touches four
 * period rows, ALWAYS in the same order (provider-daily, provider-monthly, overall-daily,
 * overall-monthly) so concurrent transactions cannot deadlock.
 *
 * A period row holds {@code reserved} (in flight, not yet spent) and {@code settled} (spent). Committed
 * spend is reserved + settled; a reservation is granted only if committed + amount stays at or below
 * every applicable ceiling, decided by ONE conditional UPDATE per row.
 */
public interface SpendStore {

    String OVERALL = "ALL";

    /** Ceilings for the four rows of one reservation; null = no ceiling for that row. */
    record Ceilings(BigDecimal providerDaily, BigDecimal providerMonthly,
                    BigDecimal overallDaily, BigDecimal overallMonthly) {}

    /** One threshold newly crossed by THIS call (exactly one caller wins each crossing). percent 100 = hard stop. */
    record Crossing(String scope, PeriodType type, LocalDate periodStart, int percent,
                    BigDecimal committed, BigDecimal ceiling) {}

    enum ReserveStatus { GRANTED, DUPLICATE_OPEN, DUPLICATE_CLOSED, DENIED }

    record ReserveCommand(UUID operationId, int attemptSeq, String provider, String model, BigDecimal amountUsd,
                          LocalDate day, LocalDate month, Instant now, Instant expiresAt,
                          Ceilings ceilings, List<Integer> warnPercents) {}

    /** deniedScope like "GROQ:DAILY" / "ALL:MONTHLY" when DENIED. */
    record ReserveResult(ReserveStatus status, UUID reservationId, String deniedScope, List<Crossing> crossings) {}

    record CloseCommand(UUID reservationId, boolean release, BigDecimal actualUsd, boolean unknownCost,
                        String resolution, Instant now, Function<String, Ceilings> ceilingsForProvider,
                        List<Integer> warnPercents) {}

    /** applied=false: the reservation was already closed (idempotent no-op). */
    record CloseResult(boolean applied, BigDecimal reservedUsd, BigDecimal overrunUsd, List<Crossing> crossings) {
        public static CloseResult noop() { return new CloseResult(false, BigDecimal.ZERO, BigDecimal.ZERO, List.of()); }
    }

    record UnreservedCommand(UUID operationId, int attemptSeq, String provider, String model, BigDecimal actualUsd,
                             LocalDate day, LocalDate month, Instant now, Ceilings ceilings, List<Integer> warnPercents) {}

    record OpenReservation(UUID id, UUID operationId, int attemptSeq, String provider, String model, BigDecimal reservedUsd) {}

    ReserveResult reserve(ReserveCommand cmd);

    /** Settles or releases exactly once; a second call for the same reservation returns {@link CloseResult#noop()}. */
    CloseResult close(CloseCommand cmd);

    /** Spend that had no reservation (a zero-exposure route that reported a cost). Idempotent per (operation, attempt). */
    CloseResult settleUnreserved(UnreservedCommand cmd);

    /** Reservations still RESERVED whose expiry has passed. */
    List<OpenReservation> findExpired(Instant now, int limit);

    /** Counts a denial against a scope row (visibility only; never affects admission). */
    void recordDenial(String scope, PeriodType type, LocalDate periodStart, Instant now);

    // ------------------------------------------------------------------ shared helpers

    /** A period row address plus its ceiling. */
    record Key(String scope, PeriodType type, LocalDate start, BigDecimal ceiling) {}

    /** The four rows of a reservation, in the fixed lock order. */
    static List<Key> keys(String provider, LocalDate day, LocalDate month, Ceilings c) {
        List<Key> k = new ArrayList<>(4);
        k.add(new Key(provider, PeriodType.DAILY, day, c == null ? null : c.providerDaily()));
        k.add(new Key(provider, PeriodType.MONTHLY, month, c == null ? null : c.providerMonthly()));
        k.add(new Key(OVERALL, PeriodType.DAILY, day, c == null ? null : c.overallDaily()));
        k.add(new Key(OVERALL, PeriodType.MONTHLY, month, c == null ? null : c.overallMonthly()));
        return k;
    }

    /**
     * Highest alert level reached: the largest configured warning percent not above committed/ceiling,
     * or 100 once committed has reached the ceiling (hard stop). 0 = none. A null ceiling never alerts.
     */
    static int levelFor(BigDecimal committed, BigDecimal ceiling, List<Integer> warnPercents) {
        if (ceiling == null) return 0;
        if (committed.compareTo(ceiling) >= 0) return 100;
        if (ceiling.signum() <= 0) return 100;
        BigDecimal pct = committed.multiply(BigDecimal.valueOf(100)).divide(ceiling, 6, java.math.RoundingMode.DOWN);
        int level = 0;
        for (int w : warnPercents) if (pct.compareTo(BigDecimal.valueOf(w)) >= 0) level = Math.max(level, w);
        return level;
    }
}
