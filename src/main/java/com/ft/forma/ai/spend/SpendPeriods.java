package com.ft.forma.ai.spend;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Period-boundary convention (3B-3): a window is identified by the LOCAL calendar date, in the budget
 * time zone ({@code ai.budget.timezone}, default UTC), of its first day. DAILY starts at local
 * midnight; MONTHLY starts at local midnight on the 1st. A reservation stores the two period starts
 * it was reserved in and settles against exactly those rows, even if midnight passes during the call.
 */
public final class SpendPeriods {

    private SpendPeriods() {}

    public static LocalDate day(Instant at, ZoneId zone) {
        return at.atZone(zone).toLocalDate();
    }

    public static LocalDate month(Instant at, ZoneId zone) {
        return at.atZone(zone).toLocalDate().withDayOfMonth(1);
    }

    public static LocalDate start(PeriodType type, Instant at, ZoneId zone) {
        return type == PeriodType.DAILY ? day(at, zone) : month(at, zone);
    }

    /** Exclusive end of the window that starts at {@code start}. */
    public static Instant endExclusive(PeriodType type, LocalDate start, ZoneId zone) {
        LocalDate next = type == PeriodType.DAILY ? start.plusDays(1) : start.plusMonths(1);
        return next.atStartOfDay(zone).toInstant();
    }
}
