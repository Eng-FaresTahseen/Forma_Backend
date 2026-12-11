package com.ft.forma.ai;

import com.ft.forma.ai.TestSupport.FakeProvider;
import com.ft.forma.ai.TestSupport.MutableClock;
import com.ft.forma.ai.TestSupport.RecordingUsage;
import com.ft.forma.entity.identity.UserPlan;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Provider selection, fallback, retry and cooldown, all with mocks (no network). */
class AiRouterTest {

    private static final String FREE_ROUTE = "groq:g-small,gemini:gem-flash,openrouter:or/model:free";
    private static final String PREMIUM_ROUTE = "gemini:gem-pro,groq:g-big,openrouter:or/model:free";

    private final MutableClock clock = new MutableClock();
    private final ProviderHealthTracker health = new ProviderHealthTracker(clock);
    private final RecordingUsage usage = new RecordingUsage();

    private FakeProvider groq = new FakeProvider(AiProviderType.GROQ, true, clock);
    private FakeProvider gemini = new FakeProvider(AiProviderType.GEMINI, true, clock);
    private FakeProvider openrouter = new FakeProvider(AiProviderType.OPENROUTER, true, clock);

    private AiRouter router() { return router(AiRouter.Settings.defaults()); }

    private AiRouter router(AiRouter.Settings s) {
        RoutingTable table = new RoutingTable(FREE_ROUTE, PREMIUM_ROUTE, "", "", TestSupport.detector());
        return new AiRouter(List.of(groq, gemini, openrouter), table, health, s, usage, clock);
    }

    private static AiRouter.CallContext ctx(UserPlan plan) {
        return new AiRouter.CallContext(UUID.randomUUID(), plan, "COACH_CHAT");
    }

    @Test
    void freeUsersStartOnTheFirstFreeModel() {
        AiResponse r = router().generate(ctx(UserPlan.FREE), TestSupport.request());
        assertEquals(AiProviderType.GROQ, r.provider());
        assertEquals("g-small", r.model());
        assertEquals(List.of("g-small"), groq.modelsCalled);
        assertTrue(gemini.modelsCalled.isEmpty());
    }

    @Test
    void premiumUsersStartOnTheirOwnFirstModel() {
        AiResponse r = router().generate(ctx(UserPlan.PREMIUM), TestSupport.request());
        assertEquals(AiProviderType.GEMINI, r.provider());
        assertEquals("gem-pro", r.model());
    }

    @Test
    void rateLimitFallsBackToTheNextProviderAndRestsTheModel() {
        groq.thenRateLimit(0);
        AiRouter router = router();
        AiResponse r = router.generate(ctx(UserPlan.FREE), TestSupport.request());
        assertEquals(AiProviderType.GEMINI, r.provider());

        // the next request skips the resting model entirely (it is moved to the end)
        List<ModelSpec> order = router.plannedOrder(UserPlan.FREE, AiCapability.TEXT);
        assertEquals("gem-flash", order.get(0).model());
        assertEquals("g-small", order.get(order.size() - 1).model());

        groq.modelsCalled.clear();
        router.generate(ctx(UserPlan.FREE), TestSupport.request());
        assertTrue(groq.modelsCalled.isEmpty());
    }

    @Test
    void aRestingModelComesBackAfterItsCooldown() {
        groq.thenRateLimit(0);
        AiRouter router = router();
        router.generate(ctx(UserPlan.FREE), TestSupport.request());

        clock.advance(61_000); // default rate-limit rest is 60 s
        assertEquals("g-small", router.plannedOrder(UserPlan.FREE, AiCapability.TEXT).get(0).model());
    }

    @Test
    void retryAfterHeaderCanExtendTheRest() {
        groq.thenRateLimit(300); // 5 minutes > the 60 s default
        AiRouter router = router();
        router.generate(ctx(UserPlan.FREE), TestSupport.request());
        clock.advance(120_000);
        assertNotEquals("g-small", router.plannedOrder(UserPlan.FREE, AiCapability.TEXT).get(0).model());
    }

    @Test
    void rejectedCredentialsRestTheWholeProvider() {
        groq.thenFail(FailureKind.AUTH);
        AiRouter router = router();
        router.generate(ctx(UserPlan.FREE), TestSupport.request());
        // Premium chain also has groq: it must now be behind the healthy providers.
        List<ModelSpec> order = router.plannedOrder(UserPlan.PREMIUM, AiCapability.TEXT);
        assertEquals(AiProviderType.GEMINI, order.get(0).provider());
        assertEquals(AiProviderType.GROQ, order.get(order.size() - 1).provider());
    }

    @Test
    void transientErrorIsRetriedOnceOnTheSameModel() {
        groq.thenFail(FailureKind.TRANSIENT).thenText("second try");
        AiResponse r = router().generate(ctx(UserPlan.FREE), TestSupport.request());
        assertEquals("second try", r.text());
        assertEquals(List.of("g-small", "g-small"), groq.modelsCalled);
    }

    @Test
    void transientErrorTwiceMovesOn() {
        groq.thenFail(FailureKind.TRANSIENT).thenFail(FailureKind.TRANSIENT);
        AiResponse r = router().generate(ctx(UserPlan.FREE), TestSupport.request());
        assertEquals(AiProviderType.GEMINI, r.provider());
        assertEquals(2, groq.modelsCalled.size());
    }

    @Test
    void badRequestMovesOnWithoutRetrying() {
        groq.thenFail(FailureKind.BAD_REQUEST);
        AiResponse r = router().generate(ctx(UserPlan.FREE), TestSupport.request());
        assertEquals(AiProviderType.GEMINI, r.provider());
        assertEquals(1, groq.modelsCalled.size());
    }

    @Test
    void blockedContentIsNotSentToOtherProviders() {
        groq.thenFail(FailureKind.BLOCKED);
        AiProviderException e = assertThrows(AiProviderException.class,
                () -> router().generate(ctx(UserPlan.FREE), TestSupport.request()));
        assertEquals(FailureKind.BLOCKED, e.kind());
        assertTrue(gemini.modelsCalled.isEmpty());
    }

    @Test
    void unconfiguredProvidersAreSkipped() {
        groq = new FakeProvider(AiProviderType.GROQ, false, clock);
        openrouter = new FakeProvider(AiProviderType.OPENROUTER, false, clock);
        AiResponse r = router().generate(ctx(UserPlan.FREE), TestSupport.request());
        assertEquals(AiProviderType.GEMINI, r.provider());
        assertTrue(groq.modelsCalled.isEmpty());
    }

    @Test
    void noConfiguredProviderMeansNotConfigured() {
        groq = new FakeProvider(AiProviderType.GROQ, false, clock);
        gemini = new FakeProvider(AiProviderType.GEMINI, false, clock);
        openrouter = new FakeProvider(AiProviderType.OPENROUTER, false, clock);
        AiRouter router = router();
        assertFalse(router.hasConfiguredProvider(UserPlan.FREE, AiCapability.TEXT));
        AiUnavailableException e = assertThrows(AiUnavailableException.class,
                () -> router.generate(ctx(UserPlan.FREE), TestSupport.request()));
        assertEquals(AiUnavailableException.Reason.NOT_CONFIGURED, e.reason());
    }

    @Test
    void everyModelRateLimitedMeansBusy() {
        groq.thenRateLimit(0);
        gemini.thenRateLimit(0);
        openrouter.thenRateLimit(0);
        AiUnavailableException e = assertThrows(AiUnavailableException.class,
                () -> router().generate(ctx(UserPlan.FREE), TestSupport.request()));
        assertEquals(AiUnavailableException.Reason.BUSY, e.reason());
    }

    @Test
    void everyKeyRejectedMeansMisconfigured() {
        groq.thenFail(FailureKind.AUTH);
        gemini.thenFail(FailureKind.AUTH);
        openrouter.thenFail(FailureKind.AUTH);
        AiUnavailableException e = assertThrows(AiUnavailableException.class,
                () -> router().generate(ctx(UserPlan.FREE), TestSupport.request()));
        assertEquals(AiUnavailableException.Reason.MISCONFIGURED, e.reason());
    }

    @Test
    void anAllRestingChainIsStillAttempted() {
        AiRouter router = router();
        for (ModelSpec s : router.plannedOrder(UserPlan.FREE, AiCapability.TEXT)) {
            health.markRateLimited(s, Duration.ofMinutes(5));
        }
        AiResponse r = router.generate(ctx(UserPlan.FREE), TestSupport.request());
        assertEquals("default-answer", r.text());
    }

    @Test
    void atMostMaxCandidateAttemptsAreTried() {
        AiRouter.Settings s = new AiRouter.Settings(2, 0, Duration.ofSeconds(60), Duration.ofMinutes(10),
                Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofSeconds(55));
        groq.thenFail(FailureKind.BAD_REQUEST);
        gemini.thenFail(FailureKind.BAD_REQUEST);
        assertThrows(AiUnavailableException.class,
                () -> router(s).generate(ctx(UserPlan.FREE), TestSupport.request()));
        assertTrue(openrouter.modelsCalled.isEmpty());
    }

    @Test
    void theTimeBudgetStopsFurtherAttempts() {
        AiRouter.Settings s = new AiRouter.Settings(3, 0, Duration.ofSeconds(60), Duration.ofMinutes(10),
                Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofSeconds(10));
        groq.msPerCall = 11_000;
        groq.thenFail(FailureKind.TRANSIENT);
        AiUnavailableException e = assertThrows(AiUnavailableException.class,
                () -> router(s).generate(ctx(UserPlan.FREE), TestSupport.request()));
        assertEquals(AiUnavailableException.Reason.FAILED, e.reason());
        assertTrue(gemini.modelsCalled.isEmpty());
    }

    @Test
    void everyAttemptIsRecordedWithProviderModelAndOutcome() {
        groq.thenRateLimit(0);
        router().generate(ctx(UserPlan.FREE), TestSupport.request());
        assertEquals(2, usage.records.size());
        AiUsageRecorder.UsageRecord failed = usage.records.get(0);
        assertFalse(failed.success());
        assertEquals(FailureKind.RATE_LIMITED, failed.failure());
        assertEquals("g-small", failed.model());
        AiUsageRecorder.UsageRecord ok = usage.records.get(1);
        assertTrue(ok.success());
        assertEquals(AiProviderType.GEMINI, ok.provider());
        assertEquals(10, ok.inputTokens());
        assertEquals(5, ok.outputTokens());
        assertEquals("COACH_CHAT", ok.feature());
    }

    @Test
    void aBrokenRecorderNeverBreaksTheAnswer() {
        RoutingTable table = new RoutingTable(FREE_ROUTE, PREMIUM_ROUTE, "", "", TestSupport.detector());
        AiRouter r = new AiRouter(List.of(groq, gemini, openrouter), table, health,
                AiRouter.Settings.defaults(), rec -> { throw new IllegalStateException("db down"); }, clock);
        assertEquals("default-answer", r.generate(ctx(UserPlan.FREE), TestSupport.request()).text());
    }

    @Test
    void visionRequestsOnlyUseVisionCapableModels() {
        RoutingTable table = new RoutingTable(
                "groq:llama-3.1-8b-instant,gemini:gemini-3.5-flash-lite", "gemini:gemini-3.5-flash",
                "", "", TestSupport.detector());
        AiRouter router = new AiRouter(List.of(groq, gemini, openrouter), table, health,
                AiRouter.Settings.defaults(), usage, clock);
        List<ModelSpec> order = router.plannedOrder(UserPlan.FREE, AiCapability.VISION);
        assertEquals(1, order.size());
        assertEquals(AiProviderType.GEMINI, order.get(0).provider());
    }
}
