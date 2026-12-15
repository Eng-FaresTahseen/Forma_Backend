package com.ft.forma.service;

import com.ft.forma.entity.common.AiQuotaReservation;
import com.ft.forma.entity.common.AiUsageLedger;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.repository.common.AiQuotaReservationRepository;
import com.ft.forma.repository.common.AiUsageLedgerRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static com.ft.forma.service.AiQuotaException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Milestone 3C-2C, NO database. Covers the service decisions with mocks. The properties that need PostgreSQL (the atomic
 * UPDATE under concurrency, rollback of the reservation insert, the pending >= 0 CHECK, unique idempotency key, the status
 * gate) are in db/verification/3c2c_reservation_check.sql and the two-session steps of the checklist (NOT RUN).
 * The threaded test below only EMULATES the atomic statement in memory.
 */
class AiQuotaReservationTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final UUID USER = UUID.randomUUID(), OTHER = UUID.randomUUID(), LEDGER = UUID.randomUUID();

    private UserRepository users;
    private PlanEntitlementService entitlements;
    private AiUsageLedgerService ledgers;
    private AiUsageLedgerRepository ledgerRepo;
    private AiQuotaReservationRepository repo;
    private AiUsageLedger ledger;
    private AiQuotaReservationService service;

    private static PlanAiEntitlement ent(String plan, long tokens, String usd, FeatureAccess coach, FeatureAccess image) {
        return new PlanAiEntitlement(plan, true, tokens, null, null, new BigDecimal(usd), coach, FeatureAccess.LIMITED,
                FeatureAccess.LIMITED, image);
    }

    /**
     * A reservation double built WITHOUT any {@code when(...)} call: the getters are answered from a map by default-answer, so this
     * helper can be used inside another {@code when(...).thenReturn(...)} (nested stubbing raises UnfinishedStubbingException).
     */
    private static AiQuotaReservation res(UUID id, UUID user, AiQuotaReservation.Status st, long tokens, String usd, String key) {
        java.util.Map<String, Object> v = new java.util.HashMap<>();
        v.put("getId", id);
        v.put("getUserId", user);
        v.put("getLedgerId", LEDGER);
        v.put("getFeature", "COACH_CHAT");
        v.put("getReservedTokens", tokens);
        v.put("getReservedCostUsd", new BigDecimal(usd).setScale(10));
        v.put("getStatus", st);
        v.put("getIdempotencyKey", key);
        return mock(AiQuotaReservation.class, inv -> v.containsKey(inv.getMethod().getName())
                ? v.get(inv.getMethod().getName()) : RETURNS_DEFAULTS.answer(inv));
    }

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        entitlements = mock(PlanEntitlementService.class);
        ledgers = mock(AiUsageLedgerService.class);
        ledgerRepo = mock(AiUsageLedgerRepository.class);
        repo = mock(AiQuotaReservationRepository.class);
        ledger = mock(AiUsageLedger.class);
        when(ledger.getId()).thenReturn(LEDGER);
        when(ledgers.currentPeriod()).thenReturn(new AiUsageLedgerPeriods.Period(
                Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2027-01-01T00:00:00Z")));
        when(ledgers.getOrCreate(any(), any())).thenReturn(ledger);
        when(entitlements.findEffective("FREE")).thenReturn(Optional.of(ent("FREE", 60_000, "0.02", FeatureAccess.ENABLED, FeatureAccess.LIMITED)));
        when(entitlements.findEffective("PRO")).thenReturn(Optional.of(ent("PRO", 400_000, "0.35", FeatureAccess.ENABLED, FeatureAccess.LIMITED)));
        when(entitlements.findEffective("MAX")).thenReturn(Optional.empty());
        service = new AiQuotaReservationService(users, entitlements, ledgers, ledgerRepo, repo, mock(com.ft.forma.repository.common.AiUsageEventRepository.class), Duration.ofSeconds(300),
                null, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void insertOk(UUID id) {
        when(repo.insertReserved(any(), eq(USER), eq(LEDGER), anyString(), anyLong(), any(), any(), any())).thenReturn(1);
        when(repo.findById(any())).thenAnswer(i -> Optional.of(res(i.getArgument(0), USER, AiQuotaReservation.Status.RESERVED, 1000, "0.005", null)));
    }

    // 1
    @Test
    void successfulReservationChecksBothAllowancesAndReturnsTheReservation() {
        insertOk(null);
        when(ledgerRepo.addPending(eq(LEDGER), eq(1000L), any(), eq(60_000L), any())).thenReturn(1);
        var r = service.reserveForPlan(USER, "FREE", "COACH_CHAT", 1000, new BigDecimal("0.005"), "k1");
        assertEquals(AiQuotaReservation.Status.RESERVED, r.status());
        assertFalse(r.replayed());
        verify(repo).insertReserved(any(), eq(USER), eq(LEDGER), eq("COACH_CHAT"), eq(1000L),
                argThat(c -> c.compareTo(new BigDecimal("0.005")) == 0), eq("k1"), eq(NOW.plusSeconds(300)));
        verify(ledgers).refresh(eq(USER), any());   // settled usage recomputed before the check
        verify(ledgerRepo).addPending(eq(LEDGER), eq(1000L), argThat(c -> c.compareTo(new BigDecimal("0.005")) == 0),
                eq(60_000L), argThat(c -> c.compareTo(new BigDecimal("0.02")) == 0));
    }

    // 2, 3
    @Test
    void refusedWhenTokenCapacityIsInsufficient() {
        insertOk(null);
        when(ledgerRepo.addPending(any(), anyLong(), any(), anyLong(), any())).thenReturn(0);
        AiUsageLedger full = mock(AiUsageLedger.class);
        when(full.getTotalTokens()).thenReturn(59_500L);
        when(full.getPendingTokens()).thenReturn(0L);
        when(ledgerRepo.findById(LEDGER)).thenReturn(Optional.of(full));
        var e = assertThrows(AiQuotaException.class, () -> service.reserveForPlan(USER, "FREE", "COACH_CHAT", 1000, new BigDecimal("0.001"), null));
        assertEquals(TOKENS_EXHAUSTED, e.reason());
    }

    @Test
    void refusedWhenCostCapacityIsInsufficientEvenIfTokensFit() {
        insertOk(null);
        when(ledgerRepo.addPending(any(), anyLong(), any(), anyLong(), any())).thenReturn(0);
        AiUsageLedger tokensFree = mock(AiUsageLedger.class);
        when(tokensFree.getTotalTokens()).thenReturn(0L);
        when(tokensFree.getPendingTokens()).thenReturn(0L);
        when(ledgerRepo.findById(LEDGER)).thenReturn(Optional.of(tokensFree));
        var e = assertThrows(AiQuotaException.class, () -> service.reserveForPlan(USER, "FREE", "COACH_CHAT", 1000, new BigDecimal("0.05"), null));
        assertEquals(COST_EXHAUSTED, e.reason());
    }

    // 4
    @Test
    void disabledOrUnknownFeatureIsRefusedBeforeAnythingIsWritten() {
        when(entitlements.findEffective("FREE")).thenReturn(Optional.of(ent("FREE", 60_000, "0.02", FeatureAccess.DISABLED, FeatureAccess.LIMITED)));
        assertEquals(FEATURE_DISABLED, assertThrows(AiQuotaException.class,
                () -> service.reserveForPlan(USER, "FREE", "COACH_CHAT", 10, BigDecimal.ONE, null)).reason());
        assertEquals(UNKNOWN_FEATURE, assertThrows(AiQuotaException.class,
                () -> service.reserveForPlan(USER, "FREE", "SOMETHING_NEW", 10, BigDecimal.ONE, null)).reason());
        verifyNoInteractions(repo, ledgerRepo);
    }

    // 5
    @Test
    void duplicateIdempotencyKeyReturnsTheOriginalWithoutASecondPendingCharge() {
        UUID first = UUID.randomUUID();
        when(repo.insertReserved(any(), any(), any(), any(), anyLong(), any(), eq("k"), any())).thenReturn(0);
        when(repo.findByUserIdAndIdempotencyKey(USER, "k")).thenReturn(Optional.of(res(first, USER, AiQuotaReservation.Status.RESERVED, 1000, "0.005", "k")));
        var r = service.reserveForPlan(USER, "FREE", "COACH_CHAT", 1000, new BigDecimal("0.005"), "k");
        assertTrue(r.replayed());
        assertEquals(first, r.id());
        verify(ledgerRepo, never()).addPending(any(), anyLong(), any(), anyLong(), any());
    }

    @Test
    void sameKeyWithDifferentAmountsIsAConflict() {
        when(repo.insertReserved(any(), any(), any(), any(), anyLong(), any(), eq("k"), any())).thenReturn(0);
        when(repo.findByUserIdAndIdempotencyKey(USER, "k")).thenReturn(Optional.of(res(UUID.randomUUID(), USER, AiQuotaReservation.Status.RESERVED, 1000, "0.005", "k")));
        assertEquals(IDEMPOTENCY_CONFLICT, assertThrows(AiQuotaException.class,
                () -> service.reserveForPlan(USER, "FREE", "COACH_CHAT", 2000, new BigDecimal("0.005"), "k")).reason());
        verify(ledgerRepo, never()).addPending(any(), anyLong(), any(), anyLong(), any());
    }

    // 6, 7
    @Test
    void releaseIsIdempotentAndGivesPendingBackOnlyOnce() {
        UUID id = UUID.randomUUID();
        when(repo.markReleased(id, USER)).thenReturn(1, 0);
        when(repo.findById(id)).thenReturn(Optional.of(res(id, USER, AiQuotaReservation.Status.RELEASED, 1000, "0.005", null)));
        when(repo.findByIdAndUserId(id, USER)).thenReturn(Optional.of(res(id, USER, AiQuotaReservation.Status.RELEASED, 1000, "0.005", null)));
        when(ledgerRepo.subtractPending(eq(LEDGER), eq(1000L), any())).thenReturn(1);
        assertEquals(AiQuotaReservationService.ReleaseOutcome.RELEASED, service.release(USER, id));
        assertEquals(AiQuotaReservationService.ReleaseOutcome.ALREADY_RELEASED, service.release(USER, id));
        assertEquals(AiQuotaReservationService.ReleaseOutcome.ALREADY_RELEASED, service.release(USER, id));
        verify(ledgerRepo, times(1)).subtractPending(any(), anyLong(), any());
    }

    @Test
    void settledReservationIsNeverReleasedAndPendingCannotGoNegativeSilently() {
        UUID id = UUID.randomUUID();
        when(repo.markReleased(id, USER)).thenReturn(0);
        when(repo.findByIdAndUserId(id, USER)).thenReturn(Optional.of(res(id, USER, AiQuotaReservation.Status.SETTLED, 1, "0.001", null)));
        assertEquals(AiQuotaReservationService.ReleaseOutcome.SETTLED, service.release(USER, id));
        verify(ledgerRepo, never()).subtractPending(any(), anyLong(), any());

        // a release whose ledger row is gone fails loudly (rolls back) instead of being ignored
        UUID id2 = UUID.randomUUID();
        when(repo.markReleased(id2, USER)).thenReturn(1);
        when(repo.findById(id2)).thenReturn(Optional.of(res(id2, USER, AiQuotaReservation.Status.RELEASED, 5, "0.001", null)));
        when(ledgerRepo.subtractPending(any(), anyLong(), any())).thenReturn(0);
        assertThrows(IllegalStateException.class, () -> service.release(USER, id2));
    }

    // 10
    @Test
    void reservationsAreIsolatedBetweenUsers() {
        UUID id = UUID.randomUUID();
        when(repo.findByIdAndUserId(id, USER)).thenReturn(Optional.of(res(id, USER, AiQuotaReservation.Status.RESERVED, 1, "0.001", null)));
        when(repo.findByIdAndUserId(id, OTHER)).thenReturn(Optional.empty());
        when(repo.markReleased(id, OTHER)).thenReturn(0);
        assertTrue(service.find(USER, id).isPresent());
        assertTrue(service.find(OTHER, id).isEmpty());
        assertEquals(AiQuotaReservationService.ReleaseOutcome.NOT_FOUND, service.release(OTHER, id));
        verify(ledgerRepo, never()).subtractPending(any(), anyLong(), any());
    }

    // 9
    @Test
    void expiredReservationIsReleasedExactlyOnceAndOnlyWhenExpired() {
        UUID id = UUID.randomUUID();
        when(repo.markExpiredReleased(id, NOW)).thenReturn(1, 0);
        when(repo.findById(id)).thenReturn(Optional.of(res(id, USER, AiQuotaReservation.Status.RELEASED, 1000, "0.005", null)));
        when(ledgerRepo.subtractPending(eq(LEDGER), eq(1000L), any())).thenReturn(1);
        assertTrue(service.releaseExpired(id, NOW));
        assertFalse(service.releaseExpired(id, NOW), "a second pass (or a second instance) releases nothing");
        verify(ledgerRepo, times(1)).subtractPending(any(), anyLong(), any());
    }

    @Test
    void reaperCountsOnlyWhatItReleasedAndSurvivesOneFailure() {
        var svc = mock(AiQuotaReservationService.class);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        when(svc.findExpiredIds(NOW, 50)).thenReturn(List.of(a, b, c));
        when(svc.releaseExpired(a, NOW)).thenReturn(true);
        when(svc.releaseExpired(b, NOW)).thenThrow(new IllegalStateException("boom"));
        when(svc.releaseExpired(c, NOW)).thenReturn(false);   // another instance got there first
        assertEquals(1, new AiQuotaReservationReaper(svc, true, 50).reapOnce(NOW));
    }

    // 11 (the rollback itself is a database property: see the SQL check)
    @Test
    void refusalsRollBackBecauseTheyAreRuntimeExceptionsInsideATransaction() throws Exception {
        assertTrue(RuntimeException.class.isAssignableFrom(AiQuotaException.class));
        assertNotNull(AiQuotaReservationService.class.getMethod("reserve", UUID.class, String.class, long.class, BigDecimal.class, String.class)
                .getAnnotation(Transactional.class));
        assertNotNull(AiQuotaReservationService.class.getMethod("release", UUID.class, UUID.class).getAnnotation(Transactional.class));
        // the insert happens BEFORE the capacity check, so a refusal must undo it: verify that order
        insertOk(null);
        when(ledgerRepo.addPending(any(), anyLong(), any(), anyLong(), any())).thenReturn(0);
        when(ledgerRepo.findById(LEDGER)).thenReturn(Optional.of(ledger));
        assertThrows(AiQuotaException.class, () -> service.reserveForPlan(USER, "FREE", "COACH_CHAT", 10, new BigDecimal("0.001"), null));
        var order = inOrder(repo, ledgerRepo);
        order.verify(repo).insertReserved(any(), any(), any(), any(), anyLong(), any(), any(), any());
        order.verify(ledgerRepo).addPending(any(), anyLong(), any(), anyLong(), any());
    }

    // 12  (MAX entitlement present = see MaxPlanTest; here the fixture gives MAX NO effective entitlement, e.g. switched off)
    @Test
    void aMaxPlanWithoutAnEffectiveEntitlementIsDeniedAndAnExpiredMaxUserFallsBackToFree() {
        assertEquals(PLAN_NOT_ENTITLED, assertThrows(AiQuotaException.class,
                () -> service.reserveForPlan(USER, "MAX", "COACH_CHAT", 10, BigDecimal.ONE, null)).reason());
        verifyNoInteractions(repo, ledgerRepo);

        User u = new User("ab12cd34", "Sam", "hash", "sam@example.com");
        ReflectionTestUtils.setField(u, "subscriptionPlan", "MAX");
        ReflectionTestUtils.setField(u, "subscriptionExpiresAt", Instant.now().minusSeconds(3600));   // expired
        when(users.findById(USER)).thenReturn(Optional.of(u));
        insertOk(null);
        when(ledgerRepo.addPending(any(), anyLong(), any(), anyLong(), any())).thenReturn(1);
        service.reserve(USER, "COACH_CHAT", 10, new BigDecimal("0.001"), null);
        verify(entitlements).findEffective("FREE");
        // MAX is looked up exactly once: by the direct reserveForPlan("MAX") call above. The expired MAX user resolved to FREE.
        verify(entitlements, times(1)).findEffective("MAX");
    }

    // cost policy
    @Test
    void unknownCostIsRejectedWithoutAFallbackAndZeroIsNeverReserved() {
        assertEquals(COST_UNKNOWN, assertThrows(AiQuotaException.class,
                () -> service.reserveForPlan(USER, "FREE", "COACH_CHAT", 10, null, null)).reason());
        assertEquals(INVALID_REQUEST, assertThrows(AiQuotaException.class,
                () -> service.reserveForPlan(USER, "FREE", "COACH_CHAT", 10, BigDecimal.ZERO, null)).reason());
        assertEquals(INVALID_REQUEST, assertThrows(AiQuotaException.class,
                () -> service.reserveForPlan(USER, "FREE", "COACH_CHAT", 0, BigDecimal.ONE, null)).reason());
        verifyNoInteractions(repo, ledgerRepo);
    }

    @Test
    void configuredFallbackIsUsedForUnknownCostAndAmountsRoundUp() {
        var withFallback = new AiQuotaReservationService(users, entitlements, ledgers, ledgerRepo, repo, mock(com.ft.forma.repository.common.AiUsageEventRepository.class), Duration.ofSeconds(300),
                new BigDecimal("0.01"), Clock.fixed(NOW, ZoneOffset.UTC));
        insertOk(null);
        when(ledgerRepo.addPending(any(), anyLong(), any(), anyLong(), any())).thenReturn(1);
        withFallback.reserveForPlan(USER, "PRO", "COACH_CHAT", 10, null, null);
        verify(repo).insertReserved(any(), any(), any(), any(), eq(10L), argThat(c -> c.compareTo(new BigDecimal("0.01")) == 0), any(), any());
        service.reserveForPlan(USER, "PRO", "COACH_CHAT", 10, new BigDecimal("0.00000000001"), null);   // 1e-11 -> rounds UP to 1e-10
        verify(repo).insertReserved(any(), any(), any(), any(), eq(10L), argThat(c -> c.compareTo(new BigDecimal("0.0000000001")) == 0), any(), any());
    }

    // 8 (EMULATION of the atomic UPDATE; the real guarantee is PostgreSQL's row lock: see the SQL/manual checks)
    @Test
    void emulatedAtomicCheckNeverGrantsMoreThanTheAllowanceUnderThreads() throws Exception {
        insertOk(null);
        final long limit = 5_000;
        final long[] pending = {0};
        when(ledgerRepo.addPending(any(), anyLong(), any(), anyLong(), any())).thenAnswer(i -> {
            long t = i.getArgument(1);
            synchronized (pending) {          // stands in for the row lock + WHERE re-check of the SQL statement
                if (pending[0] + t > limit) return 0;
                pending[0] += t;
                return 1;
            }
        });
        when(ledgerRepo.findById(LEDGER)).thenReturn(Optional.of(ledger));
        ExecutorService pool = Executors.newFixedThreadPool(16);
        AtomicInteger ok = new AtomicInteger(), refused = new AtomicInteger();
        List<Future<?>> fs = new java.util.ArrayList<>();
        for (int n = 0; n < 40; n++) {
            fs.add(pool.submit(() -> {
                try {
                    service.reserveForPlan(USER, "FREE", "COACH_CHAT", 1000, new BigDecimal("0.001"), null);
                    ok.incrementAndGet();
                } catch (AiQuotaException e) {
                    refused.incrementAndGet();
                }
            }));
        }
        for (Future<?> f : fs) f.get(10, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(5, ok.get());
        assertEquals(35, refused.get());
        assertEquals(5_000, pending[0]);
    }
}
