package com.ft.forma.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;

/**
 * Monthly ledger periods in an explicit time zone (the coach quota zone, {@code coach.quota-timezone}, default UTC;
 * never the server default). A period is the half-open interval [start, end): local midnight on the 1st to local
 * midnight on the 1st of the next month. DST and year changes are handled by java.time.
 */
public final class AiUsageLedgerPeriods {

    /** @param start inclusive; @param end exclusive (= start of the next period). */
    public record Period(Instant start, Instant end) {
        public boolean contains(Instant at) {
            return !at.isBefore(start) && at.isBefore(end);
        }
    }

    private AiUsageLedgerPeriods() {}

    public static Period of(YearMonth month, ZoneId zone) {
        LocalDate first = month.atDay(1);
        return new Period(first.atStartOfDay(zone).toInstant(), first.plusMonths(1).atStartOfDay(zone).toInstant());
    }

    public static Period at(Instant instant, ZoneId zone) {
        return of(YearMonth.from(instant.atZone(zone)), zone);
    }
}
