package com.ft.forma.service;

import com.ft.forma.ai.TokenUsage.Accuracy;
import com.ft.forma.entity.common.AiQuotaReservation;
import com.ft.forma.entity.common.AiQuotaReservation.Status;
import com.ft.forma.entity.common.AiUsageLedger;
import com.ft.forma.repository.common.AiQuotaReservationRepository;
import com.ft.forma.repository.common.AiUsageEventRepository;
import com.ft.forma.repository.common.AiUsageLedgerRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.service.AiQuotaReservationService.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static com.ft.forma.service.AiQuotaException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Milestone 3C-2D, NO database: service decisions with mocks. What needs PostgreSQL (the status-gated UPDATE under real
 * concurrency, the unique (user, operation) constraint, real rollback, the ledger re-derivation SQL) is in
 * db/verification/3c2d_settlement_check.sql and the checklist (NOT RUN). The threaded test only EMULATES the gate with a
 * compare-and-set; the "rollback" test proves the service stops and gives nothing back, not that PostgreSQL rolls back.
 */
class AiQuotaSettlementTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final UUID USER = UUID.randomUUID(), OTHER = UUID.randomUUID(), LEDGER = UUID.randomUUID(),
            RID = UUID.randomUUID(), OP = UUID.randomUUID();
    private static final Instant P_START = Instant.parse("2026-12-01T00:00:00Z"), P_END = Instant.parse("2027-01-01T00:00:00Z");

    private AiQuotaReservationRepository repo;
    private AiUsageLedgerRepository ledgerRepo;
    private AiUsageLedgerService ledgers;
    private AiUsageEventRepository events;
    private AiQuotaReservationService service;
    private final AtomicReference<Object[]> captured = new AtomicReference<>();

    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    private static org.mockito.ArgumentMatcher<BigDecimal> eqBd(String s) {
        return c -> c != null && c.compareTo(bd(s)) == 0;
    }

    /** Built WITHOUT any {@code when(...)}: usable inside another stubbing or inside an Answer (nested stubbing is illegal in Mockito). */
    private static AiQuotaReservation reservation(java.util.Map<String, Object> v) {
        return mock(AiQuotaReservation.class, inv -> v.containsKey(inv.getMethod().getName())
                ? v.get(inv.getMethod().getName()) : RETURNS_DEFAULTS.answer(inv));
    }

    private static java.util.Map<String, Object> openValues(Status st, long tokens, String usd) {
        java.util.Map<String, Object> v = new java.util.HashMap<>();
        v.put("getId", RID);
        v.put("getUserId", USER);
        v.put("getLedgerId", LEDGER);
        v.put("getFeature", "COACH_CHAT");
        v.put("getReservedTokens", tokens);
        v.put("getReservedCostUsd", bd(usd).setScale(10));
        v.put("getStatus", st);
        return v;
    }

    private static AiQuotaReservation open(Status st, long tokens, String usd) {
        return reservation(openValues(st, tokens, usd));
    }

    /** A SETTLED row reflecting exactly what the service passed to markSettled. */
    private static AiQuotaReservation settledFrom(Object[] a, long reservedTokens, String reservedUsd) {
        java.util.Map<String, Object> v = openValues(Status.SETTLED, reservedTokens, reservedUsd);
        v.put("getOperationId", (UUID) a[2]);
        v.put("getOutcome", (String) a[3]);
        v.put("getUsageAccuracy", (String) a[4]);
        v.put("getCostStatus", (String) a[5]);
        v.put("getActualInputTokens", (Long) a[6]);
        v.put("getActualOutputTokens", (Long) a[7]);
        v.put("getActualTotalTokens", (Long) a[8]);
        v.put("getActualCostUsd", (BigDecimal) a[9]);
        v.put("getTokenDelta", (Long) a[10]);
        v.put("getCostDeltaUsd", (BigDecimal) a[11]);
        v.put("getReleasedTokens", (Long) a[12]);
        v.put("getReleasedCostUsd", (BigDecimal) a[13]);
        v.put("getOverageTokens", (Long) a[14]);
        v.put("getOverageCostUsd", (BigDecimal) a[15]);
        v.put("getProviderAttempts", (Integer) a[16]);
        v.put("getClosedAt", NOW);
        return reservation(v);
    }

    @BeforeEach
    void setUp() {
        repo = mock(AiQuotaReservationRepository.class);
        ledgerRepo = mock(AiUsageLedgerRepository.class);
        ledgers = mock(AiUsageLedgerService.class);
        events = mock(AiUsageEventRepository.class);
        AiUsageLedger ledger = mock(AiUsageLedger.class);
        when(ledger.getPeriodStart()).thenReturn(P_START);
        when(ledger.getPeriodEnd()).thenReturn(P_END);
        when(ledgerRepo.findById(LEDGER)).thenReturn(Optional.of(ledger));
        when(ledgerRepo.subtractPending(any(), anyLong(), any())).thenReturn(1);
        service = new AiQuotaReservationService(mock(UserRepository.class), mock(PlanEntitlementService.class), ledgers,
                ledgerRepo, repo, events, Duration.ofSeconds(300), null, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    /** Reservation open with the given amounts; markSettled succeeds and findById then returns the settled row. */
    private void openReservation(long tokens, String usd, long attempts, boolean hasSuccess) {
        AiQuotaReservation open = open(Status.RESERVED, tokens, usd);
        when(repo.findByIdAndUserId(RID, USER)).thenReturn(Optional.of(open));
        when(events.countByUserIdAndOperationId(USER, OP)).thenReturn(attempts);
        when(events.existsByUserIdAndOperationIdAndAttemptStatus(USER, OP, "SUCCESS")).thenReturn(hasSuccess);
        when(repo.markSettled(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                anyLong(), any(), any())).thenAnswer(i -> { captured.set(i.getArguments()); return 1; });
        when(repo.findById(RID)).thenAnswer(i -> Optional.of(captured.get() == null ? open : settledFrom(captured.get(), tokens, usd)));
    }

    private static SettlementRequest ok(long in, long out, String usd) {
        return new SettlementRequest(OP, in, out, in + out, usd == null ? null : bd(usd), Accuracy.ACTUAL, false);
    }

    private void verifyPendingGivenBackOnce(long tokens, String usd) {
        verify(ledgerRepo, times(1)).subtractPending(eq(LEDGER), eq(tokens), argThat(eqBd(usd)));
        verifyNoMoreInteractions(ignoreStubs(ledgerRepo)); // nothing else touched the ledger counters
    }

    // 1 + 5
    @Test
    void successfulSettlementRefreshesTheReservationsOwnMonthThenGivesAllPendingBackOnce() {
        openReservation(2000, "0.002", 1, true);
        Settlement s = service.settle(USER, RID, ok(300, 500, "0.001"));
        assertEquals(SettlementOutcome.SUCCESS, s.outcome());
        assertFalse(s.replayed());
        assertEquals(800L, s.chargedTokens());
        InOrder o = inOrder(repo, ledgers, ledgerRepo);
        o.verify(repo).markSettled(eq(RID), eq(USER), eq(OP), eq("SUCCESS"), eq("ACTUAL"), eq("KNOWN"), eq(300L), eq(500L), eq(800L),
                argThat(eqBd("0.001")), eq(-1200L), argThat(eqBd("-0.001")), eq(1200L), argThat(eqBd("0.001")), eq(0L),
                argThat(eqBd("0")), eq(1));
        o.verify(ledgers).refresh(USER, new AiUsageLedgerPeriods.Period(P_START, P_END));   // ledger of the reservation's month
        o.verify(ledgerRepo).subtractPending(eq(LEDGER), eq(2000L), argThat(eqBd("0.002")));
        verifyPendingGivenBackOnce(2000, "0.002");
    }

    // 2
    @Test
    void lowerActualUsageChargesActualAndReleasesTheUnusedRest() {
        openReservation(2000, "0.002", 1, true);
        Settlement s = service.settle(USER, RID, ok(100, 200, "0.0005"));
        assertEquals(-1700L, s.tokenDelta());
        assertEquals(0, s.costDeltaUsd().compareTo(bd("-0.0015")));
        assertEquals(1700L, s.releasedTokens());
        assertEquals(0, s.releasedCostUsd().compareTo(bd("0.0015")));
        assertEquals(0L, s.overageTokens());
        assertEquals(0, s.overageCostUsd().signum());
    }

    // 3
    @Test
    void equalActualUsageHasZeroDeltaAndNothingToRelease() {
        openReservation(1000, "0.001", 1, true);
        Settlement s = service.settle(USER, RID, ok(400, 600, "0.001"));
        assertEquals(0L, s.tokenDelta());
        assertEquals(0, s.costDeltaUsd().signum());
        assertEquals(0L, s.releasedTokens());
        assertEquals(0, s.releasedCostUsd().signum());
        assertEquals(0L, s.overageTokens());
        verifyPendingGivenBackOnce(1000, "0.001");
    }

    // 4
    @Test
    void usageAboveTheReservationIsRecordedAsOverageNeverTruncatedOrRejected() {
        openReservation(1000, "0.001", 1, true);
        Settlement s = service.settle(USER, RID, ok(1500, 1500, "0.004"));
        assertEquals(3000L, s.chargedTokens());
        assertEquals(2000L, s.tokenDelta());
        assertEquals(2000L, s.overageTokens());
        assertEquals(0, s.overageCostUsd().compareTo(bd("0.003")));
        assertEquals(0L, s.releasedTokens());
        verifyPendingGivenBackOnce(1000, "0.001");   // exactly what was reserved: pending can never go below zero
        verify(ledgers).refresh(eq(USER), any());   // the full actual usage reaches the ledger through the events
    }

    // 6
    @Test
    void settlingTwiceReturnsTheStoredResultWithoutTouchingBalances() {
        openReservation(2000, "0.002", 1, true);
        service.settle(USER, RID, ok(300, 500, "0.001"));
        AiQuotaReservation done = settledFrom(captured.get(), 2000, "0.002");
        when(repo.findByIdAndUserId(RID, USER)).thenReturn(Optional.of(done));
        Settlement again = service.settle(USER, RID, ok(300, 500, "0.001"));
        assertTrue(again.replayed());
        assertEquals(800L, again.chargedTokens());
        verify(repo, times(1)).markSettled(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyLong(), any(), any());
        verify(ledgerRepo, times(1)).subtractPending(any(), anyLong(), any());
        verify(ledgers, times(1)).refresh(any(), any());
        // a different operation against a settled reservation is a conflict, not a second settlement
        var e = assertThrows(AiQuotaException.class, () -> service.settle(USER, RID,
                new SettlementRequest(UUID.randomUUID(), 1L, 1L, 2L, bd("0.001"), Accuracy.ACTUAL, false)));
        assertEquals(SETTLEMENT_CONFLICT, e.reason());
    }

    // 7
    @Test
    void releaseIsIdempotentAndGivesPendingBackOnlyOnce() {
        when(repo.markReleased(RID, USER)).thenReturn(1).thenReturn(0);
        when(repo.findById(RID)).thenReturn(Optional.of(open(Status.RELEASED, 500, "0.0004")));
        when(repo.findByIdAndUserId(RID, USER)).thenReturn(Optional.of(open(Status.RELEASED, 500, "0.0004")));
        assertEquals(ReleaseOutcome.RELEASED, service.releaseUnused(USER, RID));
        assertEquals(ReleaseOutcome.ALREADY_RELEASED, service.releaseUnused(USER, RID));
        verify(ledgerRepo, times(1)).subtractPending(eq(LEDGER), eq(500L), argThat(eqBd("0.0004")));
    }

    // 8 (emulation of the status gate with a compare-and-set; the real gate is the SQL WHERE status='RESERVED')
    @Test
    void concurrentSettlementsOfOneReservationApplyExactlyOnce() throws Exception {
        AtomicReference<Status> state = new AtomicReference<>(Status.RESERVED);
        AiQuotaReservation open = open(Status.RESERVED, 2000, "0.002");
        when(events.countByUserIdAndOperationId(USER, OP)).thenReturn(1L);
        when(events.existsByUserIdAndOperationIdAndAttemptStatus(USER, OP, "SUCCESS")).thenReturn(true);
        when(repo.findByIdAndUserId(RID, USER)).thenAnswer(i ->
                Optional.of(state.get() == Status.RESERVED ? open : settledFrom(captured.get(), 2000, "0.002")));
        java.util.concurrent.atomic.AtomicBoolean claimed = new java.util.concurrent.atomic.AtomicBoolean();
        CountDownLatch committed = new CountDownLatch(1);
        when(repo.markSettled(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                anyLong(), any(), any())).thenAnswer(i -> {
            if (!claimed.compareAndSet(false, true)) {   // like the row lock: losers wait for the winner's commit, then match 0 rows
                committed.await(10, TimeUnit.SECONDS);
                return 0;
            }
            captured.set(i.getArguments());
            state.set(Status.SETTLED);
            committed.countDown();
            return 1;
        });
        when(repo.findById(RID)).thenAnswer(i -> Optional.of(settledFrom(captured.get(), 2000, "0.002")));

        int n = 8;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Settlement>> fs = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) fs.add(pool.submit(() -> { go.await(); return service.settle(USER, RID, ok(300, 500, "0.001")); }));
        go.countDown();
        int fresh = 0, replays = 0;
        for (Future<Settlement> f : fs) { if (f.get(10, TimeUnit.SECONDS).replayed()) replays++; else fresh++; }
        pool.shutdownNow();
        assertEquals(1, fresh);
        assertEquals(n - 1, replays);
        verify(ledgerRepo, times(1)).subtractPending(eq(LEDGER), eq(2000L), any());
        verify(ledgers, times(1)).refresh(any(), any());
    }

    // 9
    @Test
    void failureWhileRederivingTheLedgerPropagatesAndGivesNothingBack() {
        openReservation(2000, "0.002", 1, true);
        doThrow(new IllegalStateException("db down")).when(ledgers).refresh(any(), any());
        assertThrows(IllegalStateException.class, () -> service.settle(USER, RID, ok(300, 500, "0.001")));
        verify(ledgerRepo, never()).subtractPending(any(), anyLong(), any());   // @Transactional then rolls markSettled back (PostgreSQL check)
    }

    @Test
    void failureWhileGivingPendingBackPropagatesSoTheStatusChangeRollsBack() {
        openReservation(2000, "0.002", 1, true);
        when(ledgerRepo.subtractPending(any(), anyLong(), any())).thenReturn(0);   // ledger row missing
        assertThrows(IllegalStateException.class, () -> service.settle(USER, RID, ok(300, 500, "0.001")));
    }

    // 10
    @Test
    void failedOperationWithBillableAttemptsKeepsTheCostAndChargesNoUserTokens() {
        openReservation(2000, "0.002", 2, false);   // two failed attempts, no SUCCESS
        Settlement s = service.settle(USER, RID, new SettlementRequest(OP, null, null, null, bd("0.0003"), Accuracy.UNKNOWN, true));
        assertEquals(SettlementOutcome.FAILED_BILLABLE, s.outcome());
        assertEquals(0L, s.chargedTokens());                   // no successful user-visible output: 0 by the 3C-2B policy
        assertNull(s.actualTotalTokens());                      // provider tokens unknown stay unknown
        assertEquals(0, s.actualCostUsd().compareTo(bd("0.0003")));
        assertTrue(s.costKnown());
        verify(ledgers).refresh(eq(USER), any());               // failed attempts' cost enters the ledger through the events
        verifyPendingGivenBackOnce(2000, "0.002");
    }

    @Test
    void failedSettlementWithASuccessfulAttemptOrWithoutStoredEventsIsRefused() {
        openReservation(2000, "0.002", 2, true);
        assertEquals(INVALID_SETTLEMENT, assertThrows(AiQuotaException.class, () -> service.settle(USER, RID,
                new SettlementRequest(OP, null, null, null, bd("0.0003"), Accuracy.UNKNOWN, true))).reason());
        openReservation(2000, "0.002", 0, false);
        assertEquals(USAGE_NOT_RECORDED, assertThrows(AiQuotaException.class, () -> service.settle(USER, RID,
                new SettlementRequest(OP, null, null, null, bd("0.0003"), Accuracy.UNKNOWN, true))).reason());
        verify(repo, never()).markSettled(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyLong(), any(), any());
    }

    // 11
    @Test
    void unknownUsageAndCostStayUnknownNotZero() {
        openReservation(2000, "0.002", 1, true);
        Settlement s = service.settle(USER, RID, new SettlementRequest(OP, null, null, null, null, null, false));
        assertEquals(Accuracy.UNKNOWN, s.usageAccuracy());
        assertNull(s.chargedTokens());
        assertNull(s.tokenDelta());
        assertNull(s.actualCostUsd());
        assertNull(s.costDeltaUsd());
        assertFalse(s.costKnown());
        assertEquals(0L, s.overageTokens());
        assertEquals(2000L, s.releasedTokens());                // documented floor policy: nothing else can be held
        verify(repo).markSettled(any(), any(), any(), eq("SUCCESS"), eq("UNKNOWN"), eq("UNKNOWN"), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), any(), any(), anyLong(), any(), any());
        verifyPendingGivenBackOnce(2000, "0.002");              // pending is never left behind
    }

    @Test
    void estimatedTokensAreNotTreatedAsActualCharge() {
        openReservation(2000, "0.002", 1, true);
        Settlement s = service.settle(USER, RID, new SettlementRequest(OP, 100L, 100L, 200L, bd("0.0002"), Accuracy.ESTIMATED, false));
        assertNull(s.chargedTokens());   // the 3C-2B ledger counts ACTUAL tokens only
        assertEquals(200L, s.actualTotalTokens());
    }

    // 12
    @Test
    void retryAndFallbackAreOneLogicalOperationChargedOnceToTheUser() {
        openReservation(2000, "0.002", 3, true);   // 3 provider attempts, one SUCCESS
        Settlement s = service.settle(USER, RID, ok(300, 500, "0.0015"));   // cost = all attempts (3B), tokens = the successful one
        assertEquals(800L, s.chargedTokens());
        verify(repo).markSettled(any(), any(), eq(OP), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                anyLong(), any(), eq(3));
        // the same logical operation can never settle a second reservation
        UUID second = UUID.randomUUID();
        AiQuotaReservation other = mock(AiQuotaReservation.class);
        when(other.getStatus()).thenReturn(Status.RESERVED);
        when(other.getReservedTokens()).thenReturn(1000L);
        when(other.getReservedCostUsd()).thenReturn(bd("0.001").setScale(10));
        when(repo.findByIdAndUserId(second, USER)).thenReturn(Optional.of(other));
        when(repo.markSettled(eq(second), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                anyLong(), any(), any())).thenThrow(new DataIntegrityViolationException("uk_ai_quota_res_user_operation"));
        assertEquals(DUPLICATE_OPERATION, assertThrows(AiQuotaException.class, () -> service.settle(USER, second, ok(300, 500, "0.0015"))).reason());
        verify(ledgerRepo, times(1)).subtractPending(any(), anyLong(), any());
    }

    // 13
    @Test
    void releasedOrExpiredReservationCannotBeSettledAndExpiryNeverRunsTwice() {
        when(repo.findByIdAndUserId(RID, USER)).thenReturn(Optional.of(open(Status.RELEASED, 2000, "0.002")));
        assertEquals(RESERVATION_RELEASED, assertThrows(AiQuotaException.class, () -> service.settle(USER, RID, ok(1, 1, "0.0001"))).reason());
        verify(ledgerRepo, never()).subtractPending(any(), anyLong(), any());
        // reaper twice: only the call that changed the row gives pending back
        when(repo.markExpiredReleased(RID, NOW)).thenReturn(1).thenReturn(0);
        when(repo.findById(RID)).thenReturn(Optional.of(open(Status.RELEASED, 2000, "0.002")));
        assertTrue(service.releaseExpired(RID, NOW));
        assertFalse(service.releaseExpired(RID, NOW));
        verify(ledgerRepo, times(1)).subtractPending(any(), anyLong(), any());
    }

    @Test
    void expiredButNotYetReapedReservationCanStillBeSettledBecauseTheUsageIsReal() {
        openReservation(2000, "0.002", 1, true);   // RESERVED (expires_at in the past is irrelevant to the settle gate)
        assertEquals(SettlementOutcome.SUCCESS, service.settle(USER, RID, ok(300, 500, "0.001")).outcome());
    }

    // 14
    @Test
    void settledReservationCannotBeReleasedOrExpired() {
        when(repo.markReleased(RID, USER)).thenReturn(0);
        when(repo.findByIdAndUserId(RID, USER)).thenReturn(Optional.of(open(Status.SETTLED, 2000, "0.002")));
        assertEquals(ReleaseOutcome.SETTLED, service.release(USER, RID));
        when(repo.markExpiredReleased(RID, NOW)).thenReturn(0);
        assertFalse(service.releaseExpired(RID, NOW));
        verify(ledgerRepo, never()).subtractPending(any(), anyLong(), any());
    }

    // ownership / validation
    @Test
    void anotherUsersReservationLooksUnknownAndInvalidRequestsChangeNothing() {
        when(repo.findByIdAndUserId(RID, OTHER)).thenReturn(Optional.empty());
        assertEquals(RESERVATION_NOT_FOUND, assertThrows(AiQuotaException.class, () -> service.settle(OTHER, RID, ok(1, 1, "0.0001"))).reason());
        assertEquals(INVALID_SETTLEMENT, assertThrows(AiQuotaException.class, () -> service.settle(USER, RID,
                new SettlementRequest(null, 1L, 1L, 2L, bd("0.1"), Accuracy.ACTUAL, false))).reason());
        assertEquals(INVALID_SETTLEMENT, assertThrows(AiQuotaException.class, () -> service.settle(USER, RID,
                new SettlementRequest(OP, -1L, 1L, 0L, bd("0.1"), Accuracy.ACTUAL, false))).reason());
        assertEquals(INVALID_SETTLEMENT, assertThrows(AiQuotaException.class, () -> service.settle(USER, RID,
                new SettlementRequest(OP, 1L, 1L, 2L, bd("-0.1"), Accuracy.ACTUAL, false))).reason());
        verifyNoInteractions(ledgers);
    }
}
