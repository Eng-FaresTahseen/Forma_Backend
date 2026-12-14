package com.ft.forma.ai.spend;

import com.ft.forma.ai.AiProviderType;
import com.ft.forma.ai.TokenUsage;
import com.ft.forma.ai.spend.SpendGuard.Admission;
import com.ft.forma.ai.spend.SpendGuard.DenyReason;
import com.ft.forma.entity.identity.UserPlan;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static com.ft.forma.ai.spend.SpendTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** The 3B-3 reservation lifecycle on the guard + store contract. No Spring, no database, no network. */
class SpendGuardTest {

    private final InMemorySpendStore store = new InMemorySpendStore();
    private final Map<String, UsageLookup.RecordedCost> events = new ConcurrentHashMap<>();

    private DefaultSpendGuard guard(SpendSettings s) {
        return new DefaultSpendGuard(store, catalogue(), s, (op, seq) -> Optional.ofNullable(events.get(op + "#" + seq)));
    }

    private static BigDecimal usd(String v) { return new BigDecimal(v); }

    private static void assertUsd(String expected, BigDecimal actual) {
        assertEquals(0, usd(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    // ------------------------------------------------------------ concurrency

    @Test
    void concurrentReservationsCanNeverExceedTheBudget() throws Exception {
        // overall daily 0.10, each reservation exactly 0.01 -> at most 10 may succeed, however many race.
        DefaultSpendGuard g = guard(settings("0.10", "1.00"));
        int threads = 64;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger granted = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int n = i;
            fs.add(pool.submit(() -> {
                go.await();
                // alternate providers: the OVERALL row is the shared bottleneck
                AiProviderType p = n % 2 == 0 ? AiProviderType.GEMINI : AiProviderType.GROQ;
                if (g.admit(admit(p, "paid", 10, UserPlan.PRO, 1, T0)).granted()) granted.incrementAndGet();
                return null;
            }));
        }
        go.countDown();
        for (Future<?> f : fs) f.get();
        pool.shutdown();

        assertEquals(10, granted.get());
        var overall = store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13));
        assertUsd("0.10", overall.committed());
        assertUsd("0.10", store.row("GEMINI", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).committed()
                .add(store.row("GROQ", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).committed()));
    }

    @Test
    void providerAndOverallCeilingsAreBothEnforced() {
        SpendSettings base = settings("0.05", "1.00");
        SpendSettings s = with(base, UTC, providerCeiling(AiProviderType.GROQ, "0.02"), SpendSettings.UnknownPricePolicy.FAIL_CLOSED,
                null, false, SpendSettings.ExpiredNoEvent.ASSUME_SPENT);
        DefaultSpendGuard g = guard(s);
        LocalDate day = LocalDate.of(2026, 12, 13);

        assertTrue(g.admit(admit(AiProviderType.GROQ, "paid", 10, UserPlan.PRO, 1, T0)).granted());
        assertTrue(g.admit(admit(AiProviderType.GROQ, "paid", 10, UserPlan.PRO, 1, T0)).granted());
        Admission third = g.admit(admit(AiProviderType.GROQ, "paid", 10, UserPlan.PRO, 1, T0));
        assertEquals(DenyReason.PROVIDER_DAILY, third.denial()); // provider ceiling 0.02 hit first

        // Gemini has no own ceiling but shares the overall 0.05: 0.02 used -> 3 more fit, the 4th does not.
        for (int i = 0; i < 3; i++) assertTrue(g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0)).granted());
        assertEquals(DenyReason.OVERALL_DAILY, g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0)).denial());

        // A denial leaves nothing behind (all-or-nothing): no partial reservation on the provider rows.
        assertUsd("0.05", store.row("ALL", PeriodType.DAILY, day).committed());
        assertUsd("0.03", store.row("GEMINI", PeriodType.DAILY, day).committed());
        assertUsd("0.02", store.row("GROQ", PeriodType.DAILY, day).committed());
        assertTrue(store.row("ALL", PeriodType.DAILY, day).denied >= 1);
    }

    @Test
    void monthlyCeilingBlocksEvenWhenTheDayIsFree() {
        DefaultSpendGuard g = guard(settings("1.00", "0.02"));
        assertTrue(g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0)).granted());
        assertTrue(g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0)).granted());
        assertEquals(DenyReason.OVERALL_MONTHLY, g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0)).denial());
    }

    // ------------------------------------------------------------ periods and time zone

    @Test
    void dailyAndMonthlyBoundariesFollowTheConfiguredTimeZone() {
        var cairo = java.time.ZoneId.of("Africa/Cairo"); // UTC+2 in winter
        Instant lateUtc = Instant.parse("2026-12-13T22:30:00Z"); // 00:30 on the 14th in Cairo
        assertEquals(LocalDate.of(2026, 12, 13), SpendPeriods.day(lateUtc, UTC));
        assertEquals(LocalDate.of(2026, 12, 14), SpendPeriods.day(lateUtc, cairo));
        Instant newYearUtc = Instant.parse("2026-12-31T22:30:00Z");
        assertEquals(LocalDate.of(2026, 12, 1), SpendPeriods.month(newYearUtc, UTC));
        assertEquals(LocalDate.of(2027, 1, 1), SpendPeriods.month(newYearUtc, cairo));
        assertEquals(Instant.parse("2026-12-13T22:00:00Z"), SpendPeriods.endExclusive(PeriodType.DAILY, LocalDate.of(2026, 12, 13), cairo));
        assertEquals(Instant.parse("2027-01-31T22:00:00Z"), SpendPeriods.endExclusive(PeriodType.MONTHLY, LocalDate.of(2027, 1, 1), cairo));
    }

    @Test
    void aNewDayStartsAFreshDailyBudgetButTheMonthKeepsCounting() {
        SpendSettings s = with(settings("0.02", "0.03"), java.time.ZoneId.of("Africa/Cairo"), Map.of(),
                SpendSettings.UnknownPricePolicy.FAIL_CLOSED, null, false, SpendSettings.ExpiredNoEvent.ASSUME_SPENT);
        DefaultSpendGuard g = guard(s);
        Instant before = Instant.parse("2026-12-13T21:59:00Z"); // 23:59 Cairo on the 13th
        Instant after = Instant.parse("2026-12-13T22:01:00Z");  // 00:01 Cairo on the 14th
        assertTrue(g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, before)).granted());
        assertTrue(g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, before)).granted());
        assertEquals(DenyReason.OVERALL_DAILY, g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, before)).denial());
        // next local day: daily window is empty again, the month (0.03) already has 0.02
        assertTrue(g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, after)).granted());
        assertEquals(DenyReason.OVERALL_MONTHLY, g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, after)).denial());
    }

    @Test
    void aReservationSettlesInTheWindowItWasMadeInEvenAfterMidnight() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        Instant before = Instant.parse("2026-12-13T23:59:50Z");
        Admission a = g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, before));
        g.settle(a.reservation(), true, TokenUsage.reported(0, 4, null, null, null, null), Instant.parse("2026-12-14T00:00:05Z"));
        assertUsd("0.004", store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).settled);
        assertUsd("0", store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).reserved);
        assertNull(store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 14)));
    }

    // ------------------------------------------------------------ idempotency

    @Test
    void reserveSettleAndReleaseAreIdempotent() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        LocalDate day = LocalDate.of(2026, 12, 13);
        UUID op = UUID.randomUUID();
        SpendGuard.AdmitCommand cmd = new SpendGuard.AdmitCommand(op, 1, UserPlan.PRO, AiProviderType.GEMINI, "paid", request(10), false, T0);

        Admission first = g.admit(cmd);
        Admission replay = g.admit(cmd); // same (operation, attempt): must not reserve twice
        assertEquals(first.reservation().id(), replay.reservation().id());
        assertUsd("0.01", store.row("ALL", PeriodType.DAILY, day).reserved);

        TokenUsage usage = TokenUsage.reported(0, 4, null, null, null, null);
        g.settle(first.reservation(), true, usage, T0);
        g.settle(first.reservation(), true, usage, T0);      // double settle
        g.abandon(first.reservation(), T0);                    // late abandon after settle
        var row = store.row("ALL", PeriodType.DAILY, day);
        assertUsd("0.004", row.settled);
        assertUsd("0", row.reserved);
        assertEquals("SETTLED", store.reservation(first.reservation().id()).status);

        // an attempt that is already closed can never be admitted again
        assertEquals(DenyReason.STORE_UNAVAILABLE, g.admit(cmd).denial());
    }

    @Test
    void aFailedAttemptWithoutUsageReleasesTheWholeReservation() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        Admission a = g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0));
        g.settle(a.reservation(), false, TokenUsage.UNKNOWN, T0);
        var row = store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13));
        assertUsd("0", row.committed());
        assertEquals("RELEASED", store.reservation(a.reservation().id()).status);
    }

    @Test
    void aFailedAttemptThatReportedUsageKeepsItsBillableSpend() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        Admission a = g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0));
        // e.g. a 2xx answer that was blocked/empty: the vendor still billed 7 output tokens
        g.settle(a.reservation(), false, TokenUsage.reported(0, 7, null, null, null, null), T0);
        assertUsd("0.007", store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).settled);
    }

    // ------------------------------------------------------------ reconciliation and overrun

    @Test
    void actualCostReplacesTheReservationAndTheUnusedPartIsReleased() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        Admission a = g.admit(admit(AiProviderType.GEMINI, "paid", 100, UserPlan.PRO, 1, T0));
        assertUsd("0.1", a.reservation().amountUsd());
        g.settle(a.reservation(), true, TokenUsage.reported(0, 30, null, null, null, null), T0);
        var row = store.row("GEMINI", PeriodType.DAILY, LocalDate.of(2026, 12, 13));
        assertUsd("0.03", row.settled);
        assertUsd("0", row.reserved);
        assertUsd("0", row.overrun);
    }

    @Test
    void providerReportedCostWinsOverTheCalculation() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        Admission a = g.admit(admit(AiProviderType.GEMINI, "paid", 100, UserPlan.PRO, 1, T0));
        TokenUsage u = TokenUsage.reported(0, 30, null, null, null, null).withProviderCostUsd(usd("0.05"));
        g.settle(a.reservation(), true, u, T0);
        assertUsd("0.05", store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).settled);
    }

    @Test
    void anOverrunIsRecordedAndBlocksTheNextRequest() {
        DefaultSpendGuard g = guard(settings("0.05", "10.00"));
        LocalDate day = LocalDate.of(2026, 12, 13);
        Admission a = g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0)); // reserved 0.01
        g.settle(a.reservation(), true, TokenUsage.reported(0, 60, null, null, null, null), T0);   // really 0.06
        var row = store.row("ALL", PeriodType.DAILY, day);
        assertUsd("0.06", row.settled);
        assertUsd("0.05", row.overrun);          // 0.06 - 0.01 reserved
        assertEquals(100, row.warnLevel);        // hard stop
        assertNotNull(row.firstHardStop);
        assertEquals(DenyReason.OVERALL_DAILY, g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0)).denial());
    }

    // ------------------------------------------------------------ unknown price / configuration

    @Test
    void unknownPriceOnAPaidModelFailsClosed() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        assertEquals(DenyReason.UNKNOWN_PRICE, g.admit(admit(AiProviderType.GROQ, "no-price-model", 10, UserPlan.PRO, 1, T0)).denial());
        assertNull(store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13)));
    }

    @Test
    void anExplicitFlatReserveAllowsUnknownPricesAndAssumesTheMaximumWasSpent() {
        SpendSettings s = with(settings("1.00", "10.00"), UTC, Map.of(), SpendSettings.UnknownPricePolicy.RESERVE_FLAT, usd("0.002"),
                false, SpendSettings.ExpiredNoEvent.ASSUME_SPENT);
        DefaultSpendGuard g = guard(s);
        Admission a = g.admit(admit(AiProviderType.GROQ, "no-price-model", 10, UserPlan.PRO, 1, T0));
        assertTrue(a.granted());
        assertUsd("0.002", a.reservation().amountUsd());
        g.settle(a.reservation(), true, TokenUsage.UNKNOWN, T0); // success, no usage, no price: cost UNKNOWN, never zero
        var row = store.row("GROQ", PeriodType.DAILY, LocalDate.of(2026, 12, 13));
        assertUsd("0.002", row.settled);
        assertEquals(1, row.unknown);
        assertTrue(store.reservation(a.reservation().id()).unknown);
    }

    @Test
    void aFlatReserveOfZeroIsNotAcceptedAsAPrice() {
        SpendSettings s = with(settings("1.00", "10.00"), UTC, Map.of(), SpendSettings.UnknownPricePolicy.RESERVE_FLAT, BigDecimal.ZERO,
                false, SpendSettings.ExpiredNoEvent.ASSUME_SPENT);
        assertEquals(DenyReason.UNKNOWN_PRICE, guard(s).admit(admit(AiProviderType.GROQ, "no-price-model", 10, UserPlan.PRO, 1, T0)).denial());
    }

    @Test
    void successWithoutUsageOnAPricedModelAssumesTheReservedMaximum() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        Admission a = g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0));
        g.settle(a.reservation(), true, TokenUsage.UNKNOWN, T0);
        assertUsd("0.01", store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).settled);
    }

    @Test
    void enforceModeWithoutOverallCeilingsDeniesPaidButNotZeroPricedRoutes() {
        SpendSettings none = SpendSettings.of(SpendSettings.Mode.ENFORCE, null, null);
        DefaultSpendGuard g = guard(none);
        assertEquals(DenyReason.NOT_CONFIGURED, g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0)).denial());
        Admission free = g.admit(admit(AiProviderType.OPENROUTER, "free", 10, UserPlan.FREE, 1, T0));
        assertTrue(free.granted());
        assertFalse(free.reservation().tracked());
    }

    @Test
    void devModeWithoutCeilingsTracksSpendButDoesNotBlock() {
        DefaultSpendGuard g = guard(SpendSettings.of(SpendSettings.Mode.DEV_UNLIMITED, null, null));
        for (int i = 0; i < 5; i++) assertTrue(g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0)).granted());
        assertUsd("0.05", store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).committed());
    }

    @Test
    void aTypoInACeilingBlocksInsteadOfMeaningUnlimited() {
        assertEquals(0, SpendSettings.parseUsd("five dollars").signum());
        assertEquals(0, SpendSettings.parseUsd("-3").signum());
        assertNull(SpendSettings.parseUsd("  "));
        assertEquals(SpendSettings.Mode.ENFORCE, SpendSettings.parseMode("devv_unlimitedd")); // a typo is the SAFE mode
        DefaultSpendGuard g = guard(settings("oops", "10.00"));
        assertEquals(DenyReason.OVERALL_DAILY, g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0)).denial());
    }

    // ------------------------------------------------------------ zero-priced routes

    @Test
    void aZeroPricedRouteNeedsNoReservationButABilledCostIsRecordedOnce() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        UUID op = UUID.randomUUID();
        Admission a = g.admit(new SpendGuard.AdmitCommand(op, 1, UserPlan.FREE, AiProviderType.OPENROUTER, "free", request(10), false, T0));
        assertTrue(a.granted());
        assertFalse(a.reservation().tracked());
        assertTrue(store.all().isEmpty());

        TokenUsage billed = TokenUsage.reported(5, 5, null, null, null, null).withProviderCostUsd(usd("0.003"));
        g.settle(a.reservation(), true, billed, T0);
        g.settle(a.reservation(), true, billed, T0); // idempotent per (operation, attempt)
        var row = store.row("OPENROUTER", PeriodType.DAILY, LocalDate.of(2026, 12, 13));
        assertUsd("0.003", row.settled);
        assertUsd("0.003", row.overrun);
        // a genuinely free answer writes nothing
        Admission b = g.admit(admit(AiProviderType.OPENROUTER, "free", 10, UserPlan.FREE, 1, T0));
        g.settle(b.reservation(), true, TokenUsage.reported(5, 5, null, null, null, null), T0);
        assertEquals(1, store.all().size());
    }

    // ------------------------------------------------------------ plan rules

    @Test
    void freePlanIsCappedAndDoesNotFallBackToPaidAfterAThrottleByDefault() {
        DefaultSpendGuard g = guard(settings("100", "1000"));
        // cap 0.05: a 60-token attempt (0.06) is too expensive for the Free plan, but fine for Premium
        assertEquals(DenyReason.PLAN_POLICY, g.admit(admit(AiProviderType.GEMINI, "paid", 60, UserPlan.FREE, 1, T0)).denial());
        assertTrue(g.admit(admit(AiProviderType.GEMINI, "paid", 60, UserPlan.PRO, 1, T0)).granted());

        SpendGuard.AdmitCommand afterThrottle = new SpendGuard.AdmitCommand(UUID.randomUUID(), 2, UserPlan.FREE, AiProviderType.GEMINI,
                "paid", request(10), true, T0);
        assertEquals(DenyReason.PLAN_POLICY, g.admit(afterThrottle).denial());
        // ...but a zero-priced fallback is still allowed
        assertTrue(g.admit(new SpendGuard.AdmitCommand(UUID.randomUUID(), 2, UserPlan.FREE, AiProviderType.OPENROUTER, "free",
                request(10), true, T0)).granted());
        // the operator can opt in explicitly
        SpendSettings opt = with(settings("100", "1000"), UTC, Map.of(), SpendSettings.UnknownPricePolicy.FAIL_CLOSED, null, true,
                SpendSettings.ExpiredNoEvent.ASSUME_SPENT);
        assertTrue(guard(opt).admit(new SpendGuard.AdmitCommand(UUID.randomUUID(), 2, UserPlan.FREE, AiProviderType.GEMINI, "paid",
                request(10), true, T0)).granted());
        assertTrue(guard(opt).admit(new SpendGuard.AdmitCommand(UUID.randomUUID(), 2, UserPlan.FREE, AiProviderType.GEMINI, "paid",
                request(10), true, T0)).granted());
    }

    @Test
    void anUnreachableLedgerFailsPaidAttemptsClosed() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        store.failing = true;
        assertEquals(DenyReason.STORE_UNAVAILABLE, g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0)).denial());
        assertTrue(g.admit(admit(AiProviderType.OPENROUTER, "free", 10, UserPlan.FREE, 1, T0)).granted());
        // settle on a dead ledger must not throw into the answer path
        store.failing = false;
        Admission a = g.admit(admit(AiProviderType.GEMINI, "paid", 10, UserPlan.PRO, 1, T0));
        store.failing = true;
        assertDoesNotThrow(() -> g.settle(a.reservation(), true, TokenUsage.UNKNOWN, T0));
    }

    // ------------------------------------------------------------ recovery of abandoned reservations

    private Admission openReservation(DefaultSpendGuard g, UUID op) {
        return g.admit(new SpendGuard.AdmitCommand(op, 1, UserPlan.PRO, AiProviderType.GEMINI, "paid", request(10), false, T0));
    }

    @Test
    void anAbandonedReservationIsNotTouchedBeforeItExpires() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        openReservation(g, UUID.randomUUID());
        assertEquals(0, g.reapExpired(T0.plusSeconds(60)));
        assertUsd("0.01", store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).reserved);
    }

    @Test
    void anExpiredReservationIsReconciledFromTheStoredUsageEventSoKnownSpendIsKept() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        UUID op = UUID.randomUUID();
        openReservation(g, op);
        events.put(op + "#1", new UsageLookup.RecordedCost("CALCULATED", usd("0.004"))); // process died after recording, before settling
        assertEquals(1, g.reapExpired(T0.plus(ttl()).plusSeconds(1)));
        var row = store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13));
        assertUsd("0.004", row.settled);
        assertUsd("0", row.reserved);
        assertEquals(0, g.reapExpired(T0.plus(ttl()).plusSeconds(5))); // exactly once
        assertUsd("0.004", store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).settled);
    }

    @Test
    void anExpiredReservationWithANoUsageEventIsReleased() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        UUID op = UUID.randomUUID();
        openReservation(g, op);
        events.put(op + "#1", new UsageLookup.RecordedCost("NO_USAGE", null));
        g.reapExpired(T0.plus(ttl()).plusSeconds(1));
        assertUsd("0", store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).committed());
    }

    @Test
    void anExpiredReservationWithUnknownCostOrNoEventAssumesTheMaximumWasSpent() {
        DefaultSpendGuard g = guard(settings("1.00", "10.00"));
        UUID unknownOp = UUID.randomUUID();
        UUID noEventOp = UUID.randomUUID();
        openReservation(g, unknownOp);
        openReservation(g, noEventOp);
        events.put(unknownOp + "#1", new UsageLookup.RecordedCost("UNKNOWN", null));
        assertEquals(2, g.reapExpired(T0.plus(ttl()).plusSeconds(1)));
        var row = store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13));
        assertUsd("0.02", row.settled);
        assertEquals(2, row.unknown);
        assertUsd("0", row.reserved);
    }

    @Test
    void theOperatorCanChooseToReleaseExpiredReservationsWithoutAnyEvent() {
        SpendSettings s = with(settings("1.00", "10.00"), UTC, Map.of(), SpendSettings.UnknownPricePolicy.FAIL_CLOSED, null, false,
                SpendSettings.ExpiredNoEvent.RELEASE);
        DefaultSpendGuard g = guard(s);
        openReservation(g, UUID.randomUUID());
        g.reapExpired(T0.plus(ttl()).plusSeconds(1));
        assertUsd("0", store.row("ALL", PeriodType.DAILY, LocalDate.of(2026, 12, 13)).committed());
    }

    // ------------------------------------------------------------ alerts fire once per threshold

    @Test
    void eachWarningThresholdAndTheHardStopAreReportedExactlyOnce() {
        SpendSettings s = settings("1.00", "100");
        List<Integer> seen = new ArrayList<>();
        Instant now = T0;
        // 0.10 per reservation against a 1.00 ceiling: 10 reservations reach 100%
        for (int i = 0; i < 12; i++) {
            SpendStore.ReserveResult r = store.reserve(new SpendStore.ReserveCommand(UUID.randomUUID(), 1, "GEMINI", "paid", usd("0.10"),
                    LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 1), now, now.plusSeconds(120),
                    new SpendStore.Ceilings(null, null, usd("1.00"), usd("100")), s.warnPercents()));
            if (r.status() == SpendStore.ReserveStatus.GRANTED) {
                r.crossings().stream().filter(c -> c.scope().equals("ALL") && c.type() == PeriodType.DAILY).forEach(c -> seen.add(c.percent()));
            }
        }
        // steps of 0.10: 70% at 0.70, 85% at 0.90 (95% is skipped, the jump goes 90%->100%), hard stop at 1.00; each exactly once
        assertEquals(List.of(70, 85, 100), seen);
    }
}
