package com.ft.forma.ai;

import com.ft.forma.ai.TestSupport.FakeProvider;
import com.ft.forma.ai.TestSupport.MutableClock;
import com.ft.forma.ai.TestSupport.RecordingUsage;
import com.ft.forma.entity.identity.UserPlan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 3B-1: one operation id, one numbered record per provider attempt. */
class AttemptTrackingTest {

    private final MutableClock clock = new MutableClock();
    private final ProviderHealthTracker health = new ProviderHealthTracker(clock);
    private final RecordingUsage usage = new RecordingUsage();
    private final FakeProvider groq = new FakeProvider(AiProviderType.GROQ, true, clock);
    private final FakeProvider gemini = new FakeProvider(AiProviderType.GEMINI, true, clock);

    private AiRouter router(AiProvider... extra) {
        RoutingTable table = new RoutingTable("groq:g-small,gemini:gem-flash", "gemini:gem-pro", "", "", TestSupport.detector());
        List<AiProvider> all = new java.util.ArrayList<>(List.of(groq, gemini));
        all.addAll(List.of(extra));
        return new AiRouter(all, table, health, AiRouter.Settings.defaults(), usage, clock);
    }

    private static AiRouter.CallContext ctx() {
        return new AiRouter.CallContext(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT");
    }

    @Test
    void retryAndFallbackAreSeparateNumberedAttemptsOfOneOperation() {
        groq.thenFail(FailureKind.TRANSIENT).thenFail(FailureKind.TRANSIENT); // try + 1 retry, then move on
        router().generate(ctx(), TestSupport.request());

        assertEquals(3, usage.records.size());
        UUID op = usage.records.get(0).operationId();
        assertNotNull(op);
        for (int i = 0; i < 3; i++) {
            assertEquals(op, usage.records.get(i).operationId());
            assertEquals(i + 1, usage.records.get(i).attemptSeq());
        }
        assertEquals(AiUsageRecorder.AttemptStatus.FAILED, usage.records.get(0).attemptStatus());
        assertEquals(AiUsageRecorder.AttemptStatus.SUCCESS, usage.records.get(2).attemptStatus());
        assertEquals(AiProviderType.GEMINI, usage.records.get(2).provider());
    }

    @Test
    void rateLimitedAttemptHasItsOwnStatusAndUnknownUsage() {
        groq.thenRateLimit(0);
        router().generate(ctx(), TestSupport.request());
        AiUsageRecorder.UsageRecord failed = usage.records.get(0);
        assertEquals(AiUsageRecorder.AttemptStatus.RATE_LIMITED, failed.attemptStatus());
        assertEquals(TokenUsage.Accuracy.UNKNOWN, failed.usage().accuracy());
        assertNull(failed.usage().inputTokens()); // unknown, not 0
    }

    @Test
    void eachLogicalCallGetsItsOwnOperationId() {
        AiRouter r = router();
        r.generate(ctx(), TestSupport.request());
        r.generate(ctx(), TestSupport.request());
        assertNotEquals(usage.records.get(0).operationId(), usage.records.get(1).operationId());
        assertEquals(1, usage.records.get(1).attemptSeq()); // numbering restarts per operation
    }

    @Test
    void successUsageFlowsFromTheProviderResponseIntoTheRecord() {
        AiProvider reporting = new AiProvider() {
            public AiProviderType type() { return AiProviderType.OPENROUTER; }
            public boolean isConfigured() { return true; }
            public AiResponse generate(AiRequest r, String model) {
                return AiResponse.of("x", type(), model,
                        TokenUsage.reported(11, 6, 17, 4, "gen-1", "served/model"));
            }
        };
        RoutingTable table = new RoutingTable("openrouter:or/m", "openrouter:or/m", "", "", TestSupport.detector());
        new AiRouter(List.of(reporting), table, health, AiRouter.Settings.defaults(), usage, clock)
                .generate(ctx(), TestSupport.request());
        TokenUsage u = usage.records.get(0).usage();
        assertTrue(u.isActual());
        assertEquals(17, u.totalTokens());
        assertEquals(4, u.cachedInputTokens());
        assertEquals("gen-1", u.providerRequestId());
        assertEquals("served/model", u.resolvedModel());
    }

    @Test
    void aProviderThatReportsNothingIsRecordedUnknownNeverEstimated() {
        AiProvider silent = new AiProvider() {
            public AiProviderType type() { return AiProviderType.GROQ; }
            public boolean isConfigured() { return true; }
            public AiResponse generate(AiRequest r, String model) {
                return AiResponse.of("x", type(), model, TokenUsage.UNKNOWN);
            }
        };
        RoutingTable table = new RoutingTable("groq:g", "groq:g", "", "", TestSupport.detector());
        AiResponse resp = new AiRouter(List.of(silent), table, health, AiRouter.Settings.defaults(), usage, clock)
                .generate(ctx(), TestSupport.request());
        assertEquals(TokenUsage.Accuracy.UNKNOWN, usage.records.get(0).usage().accuracy());
        assertEquals(TokenUsage.Accuracy.UNKNOWN, resp.usage().accuracy()); // survives withLatency
    }
}
