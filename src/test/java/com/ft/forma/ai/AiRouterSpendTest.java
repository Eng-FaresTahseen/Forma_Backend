package com.ft.forma.ai;

import com.ft.forma.ai.TestSupport.FakeProvider;
import com.ft.forma.ai.TestSupport.MutableClock;
import com.ft.forma.ai.TestSupport.RecordingUsage;
import com.ft.forma.ai.spend.SpendGuard;
import com.ft.forma.entity.identity.UserPlan;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 3B-3 router behaviour: every attempt is guarded, denials never call a provider, Retry-After is honoured. */
class AiRouterSpendTest {

    private static final String ROUTE = "groq:g-small,gemini:gem-flash,openrouter:or/model:free";

    private final MutableClock clock = new MutableClock();
    private final ProviderHealthTracker health = new ProviderHealthTracker(clock);
    private final RecordingUsage usage = new RecordingUsage();
    private final FakeProvider groq = new FakeProvider(AiProviderType.GROQ, true, clock);
    private final FakeProvider gemini = new FakeProvider(AiProviderType.GEMINI, true, clock);
    private final FakeProvider openrouter = new FakeProvider(AiProviderType.OPENROUTER, true, clock);

    /** Records every call and denies the providers it is told to. */
    static final class ScriptedGuard implements SpendGuard {
        final List<String> admits = new ArrayList<>();
        final List<Integer> seqs = new ArrayList<>();
        final List<String> settles = new ArrayList<>();
        final Set<AiProviderType> deny;
        ScriptedGuard(AiProviderType... deny) { this.deny = Set.of(deny); }
        @Override public Admission admit(AdmitCommand c) {
            admits.add(c.provider().id());
            seqs.add(c.attemptSeq());
            if (deny.contains(c.provider())) return Admission.denied(DenyReason.OVERALL_DAILY);
            return Admission.granted(new Reservation(UUID.randomUUID(), c.operationId(), c.attemptSeq(), c.provider(), c.model(),
                    c.request().capability(), BigDecimal.ONE, true, null, null));
        }
        @Override public void settle(Reservation r, boolean success, TokenUsage u, Instant at) { settles.add(r.provider().id() + ":" + success); }
        @Override public void abandon(Reservation r, Instant at) { settles.add(r.provider().id() + ":abandoned"); }
    }

    private AiRouter router(SpendGuard guard) {
        RoutingTable table = new RoutingTable(ROUTE, ROUTE, "", "", TestSupport.detector());
        return new AiRouter(List.of(groq, gemini, openrouter), table, health, AiRouter.Settings.defaults(), usage, clock, guard);
    }

    private static AiRouter.CallContext ctx() { return new AiRouter.CallContext(UUID.randomUUID(), UserPlan.PRO, "COACH_CHAT"); }

    @Test
    void everyAttemptIncludingTheTransientRetryAndEachFallbackIsAdmittedAndSettled() {
        groq.thenFail(FailureKind.TRANSIENT).thenFail(FailureKind.TRANSIENT); // 1 try + 1 retry, then move on
        ScriptedGuard guard = new ScriptedGuard();
        AiResponse r = router(guard).generate(ctx(), TestSupport.request());
        assertEquals(AiProviderType.GEMINI, r.provider());
        assertEquals(List.of("groq", "groq", "gemini"), guard.admits);
        assertEquals(List.of(1, 2, 3), guard.seqs);
        assertEquals(List.of("groq:false", "groq:false", "gemini:true"), guard.settles);
        assertEquals(3, usage.records.size()); // still one usage record per attempt (3B-1/3B-2)
    }

    @Test
    void aDeniedCandidateIsSkippedWithoutAProviderCallOrAUsageRecord() {
        groq.thenRateLimit(0);
        ScriptedGuard guard = new ScriptedGuard(AiProviderType.GEMINI);
        AiResponse r = router(guard).generate(ctx(), TestSupport.request());
        assertEquals(AiProviderType.OPENROUTER, r.provider());
        assertTrue(gemini.modelsCalled.isEmpty());
        assertEquals(2, usage.records.size());
        assertEquals(List.of(1, 2), usage.records.stream().map(x -> x.attemptSeq()).toList()); // contiguous: a denial uses no number
    }

    @Test
    void whenEveryCandidateIsDeniedNothingIsCalledAndTheReasonIsBudgetExhausted() {
        ScriptedGuard guard = new ScriptedGuard(AiProviderType.GROQ, AiProviderType.GEMINI, AiProviderType.OPENROUTER);
        AiUnavailableException e = assertThrows(AiUnavailableException.class, () -> router(guard).generate(ctx(), TestSupport.request()));
        assertEquals(AiUnavailableException.Reason.BUDGET_EXHAUSTED, e.reason());
        assertTrue(groq.modelsCalled.isEmpty() && gemini.modelsCalled.isEmpty() && openrouter.modelsCalled.isEmpty());
        assertTrue(usage.records.isEmpty());
    }

    @Test
    void aThrottleStillReportsBusyEvenIfALaterCandidateWasDenied() {
        groq.thenRateLimit(0);
        ScriptedGuard guard = new ScriptedGuard(AiProviderType.GEMINI, AiProviderType.OPENROUTER);
        AiUnavailableException e = assertThrows(AiUnavailableException.class, () -> router(guard).generate(ctx(), TestSupport.request()));
        assertEquals(AiUnavailableException.Reason.BUSY, e.reason());
    }

    @Test
    void anUnexpectedProviderErrorClosesTheReservationConservatively() {
        AiProvider boom = new AiProvider() {
            @Override public AiProviderType type() { return AiProviderType.GROQ; }
            @Override public boolean isConfigured() { return true; }
            @Override public AiResponse generate(AiRequest request, String model) { throw new IllegalStateException("bug"); }
        };
        RoutingTable table = new RoutingTable(ROUTE, ROUTE, "", "", TestSupport.detector());
        ScriptedGuard guard = new ScriptedGuard();
        AiRouter router = new AiRouter(List.of(boom, gemini, openrouter), table, health, AiRouter.Settings.defaults(), usage, clock, guard);
        assertThrows(IllegalStateException.class, () -> router.generate(ctx(), TestSupport.request()));
        assertEquals(List.of("groq:abandoned"), guard.settles);
    }

    @Test
    void retryAfterPutsTheModelOnAHardRestUntilTheProvidersTimeHasPassed() {
        groq.thenRateLimit(120);        // provider says: not before 120 s
        gemini.thenRateLimit(0);        // no hint: soft rest only
        openrouter.thenRateLimit(0);
        AiRouter router = router(SpendGuard.NOOP);
        assertEquals(AiUnavailableException.Reason.BUSY,
                assertThrows(AiUnavailableException.class, () -> router.generate(ctx(), TestSupport.request())).reason());
        assertEquals(1, groq.modelsCalled.size());

        // chain is fully resting: soft-rested models are still tried (existing rule), the hard-rested one is NOT
        router.generate(ctx(), TestSupport.request());
        assertEquals(1, groq.modelsCalled.size());
        assertEquals(2, gemini.modelsCalled.size());

        clock.advance(121_000);
        router.generate(ctx(), TestSupport.request());
        assertEquals(2, groq.modelsCalled.size()); // allowed again once the provider's time has passed
    }

    @Test
    void aHugeRetryAfterIsBounded() {
        groq.thenRateLimit(86_400);
        AiRouter router = router(SpendGuard.NOOP);
        router.generate(ctx(), TestSupport.request()); // groq 429 -> gemini answers
        clock.advance(16 * 60_000L);                    // beyond the 15-minute cap
        assertFalse(health.isHardResting(new ModelSpec(AiProviderType.GROQ, "g-small", Set.of(AiCapability.TEXT))));
    }

    @Test
    void aRateLimitedModelIsNeverRetriedInTheSameCall() {
        groq.thenRateLimit(0).thenRateLimit(0);
        router(SpendGuard.NOOP).generate(ctx(), TestSupport.request());
        assertEquals(1, groq.modelsCalled.size()); // no rapid retry loop on 429
    }
}
