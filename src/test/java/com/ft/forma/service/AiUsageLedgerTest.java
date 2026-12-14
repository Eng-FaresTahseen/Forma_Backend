package com.ft.forma.service;

import com.ft.forma.entity.common.AiUsageLedger;
import com.ft.forma.repository.common.AiUsageLedgerRepository;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Milestone 3C-2B, no database: period maths and service orchestration. What needs PostgreSQL (unique constraint,
 * race-safe insert, aggregation, unknown cost, retry de-duplication) is in db/verification/3c2b_ledger_check.sql (NOT RUN).
 */
class AiUsageLedgerTest {

    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");

    // ---- periods ----

    @Test
    void periodIsHalfOpenAndStartsAtLocalMidnightOnTheFirst() {
        var p = AiUsageLedgerPeriods.of(YearMonth.of(2026, 12), UTC);
        assertEquals(Instant.parse("2026-12-01T00:00:00Z"), p.start());
        assertEquals(Instant.parse("2027-01-01T00:00:00Z"), p.end());
        assertTrue(p.contains(Instant.parse("2026-12-01T00:00:00Z")), "start is inclusive");
        assertTrue(p.contains(Instant.parse("2026-12-31T23:59:59.999Z")));
        assertFalse(p.contains(Instant.parse("2027-01-01T00:00:00Z")), "end is exclusive");
        assertFalse(p.contains(Instant.parse("2026-11-30T23:59:59.999Z")));
    }

    @Test
    void yearBoundaryAndLeapFebruaryAreHandled() {
        var dec = AiUsageLedgerPeriods.of(YearMonth.of(2026, 12), UTC);
        var jan = AiUsageLedgerPeriods.at(Instant.parse("2027-01-01T00:00:00Z"), UTC);
        assertEquals(dec.end(), jan.start(), "consecutive periods tile with no gap or overlap");
        assertEquals(Instant.parse("2027-02-01T00:00:00Z"), jan.end());
        var feb = AiUsageLedgerPeriods.of(YearMonth.of(2028, 2), UTC);
        assertEquals(Instant.parse("2028-03-01T00:00:00Z"), feb.end());
    }

    @Test
    void periodsFollowTheConfiguredZoneNotTheServerZone() {
        // Cairo is UTC+2 in December: local Dec 1 00:00 = Nov 30 22:00Z.
        var p = AiUsageLedgerPeriods.of(YearMonth.of(2026, 12), CAIRO);
        assertEquals(Instant.parse("2026-11-30T22:00:00Z"), p.start());
        assertEquals(Instant.parse("2026-12-31T22:00:00Z"), p.end());
        // 23:30Z on Dec 31 is already January in Cairo, still December in UTC.
        Instant at = Instant.parse("2026-12-31T23:30:00Z");
        assertEquals(Instant.parse("2026-12-31T22:00:00Z"), AiUsageLedgerPeriods.at(at, CAIRO).start());
        assertEquals(Instant.parse("2026-12-01T00:00:00Z"), AiUsageLedgerPeriods.at(at, UTC).start());
    }

    @Test
    void summerTimeShiftsTheOffsetOfTheBoundary() {
        var zone = ZoneId.of("Europe/Berlin");
        var jul = AiUsageLedgerPeriods.of(YearMonth.of(2026, 7), zone);
        assertEquals(Instant.parse("2026-06-30T22:00:00Z"), jul.start(), "CEST = UTC+2");
        assertEquals(Instant.parse("2026-07-31T22:00:00Z"), jul.end());
    }

    // ---- service ----

    private AiUsageLedgerService service(AiUsageLedgerRepository repo, ZoneId zone, String now) {
        return new AiUsageLedgerService(repo, zone, Clock.fixed(Instant.parse(now), ZoneOffset.UTC));
    }

    @Test
    void currentPeriodUsesTheInjectedClockAndZone() {
        var s = service(mock(AiUsageLedgerRepository.class), CAIRO, "2026-12-31T23:30:00Z");
        assertEquals(Instant.parse("2026-12-31T22:00:00Z"), s.currentPeriod().start(), "already January in Cairo");
        assertEquals(CAIRO, s.zone());
    }

    @Test
    void getOrCreateInsertsIfAbsentThenReadsTheRowAndIsRepeatable() {
        var repo = mock(AiUsageLedgerRepository.class);
        var s = service(repo, UTC, "2026-12-14T10:00:00Z");
        UUID user = UUID.randomUUID();
        Instant start = Instant.parse("2026-12-01T00:00:00Z");
        AiUsageLedger row = mock(AiUsageLedger.class);
        when(repo.findByUserIdAndPeriodStart(user, start)).thenReturn(Optional.of(row));

        assertSame(row, s.getOrCreateCurrent(user));
        assertSame(row, s.getOrCreateCurrent(user), "a second call returns the same row (insert is ON CONFLICT DO NOTHING)");
        verify(repo, times(2)).insertIfAbsent(user, start, Instant.parse("2027-01-01T00:00:00Z"));
        verify(repo, never()).save(any());
    }

    @Test
    void findDoesNotCreateAndHistoricalMonthsAreAddressable() {
        var repo = mock(AiUsageLedgerRepository.class);
        var s = service(repo, UTC, "2026-12-14T10:00:00Z");
        UUID user = UUID.randomUUID();
        when(repo.findByUserIdAndPeriodStart(user, Instant.parse("2026-11-01T00:00:00Z"))).thenReturn(Optional.empty());
        assertTrue(s.findForMonth(user, YearMonth.of(2026, 11)).isEmpty());
        assertTrue(s.findCurrent(user).isEmpty());
        verify(repo, never()).insertIfAbsent(any(), any(), any());
        verify(repo, never()).refreshUser(any(), any(), any());
    }

    @Test
    void refreshRecomputesForExactlyTheRequestedUserAndPeriodThenReturnsTheRow() {
        var repo = mock(AiUsageLedgerRepository.class);
        var s = service(repo, UTC, "2026-12-14T10:00:00Z");
        UUID user = UUID.randomUUID();
        Instant start = Instant.parse("2026-11-01T00:00:00Z"), end = Instant.parse("2026-12-01T00:00:00Z");
        AiUsageLedger row = mock(AiUsageLedger.class);
        when(repo.findByUserIdAndPeriodStart(user, start)).thenReturn(Optional.of(row));
        assertSame(row, s.refresh(user, s.period(YearMonth.of(2026, 11))));
        verify(repo).refreshUser(user, start, end);
        verify(repo, never()).refreshAllUsers(any(), any());
    }

    @Test
    void refreshAllUsersCoversTheWholeMonthOnly() {
        var repo = mock(AiUsageLedgerRepository.class);
        when(repo.refreshAllUsers(any(), any())).thenReturn(7);
        var s = service(repo, UTC, "2026-12-14T10:00:00Z");
        assertEquals(7, s.refreshAllUsers(YearMonth.of(2026, 12)));
        verify(repo).refreshAllUsers(Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2027-01-01T00:00:00Z"));
    }

    @Test
    void unknownTimeZoneFallsBackToUtc() {
        assertEquals(UTC, new AiUsageLedgerService(mock(AiUsageLedgerRepository.class), "Not/AZone").zone());
    }
}
