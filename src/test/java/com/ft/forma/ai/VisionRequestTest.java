package com.ft.forma.ai;

import com.ft.forma.entity.identity.UserPlan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Vision request invariants and vision-only routing/fallback. No network. */
class VisionRequestTest {

    private static final String CHAIN = "groq:llama-3.1-8b-instant,groq:llama-4-scout-x,gemini:gemini-x";
    private static final ImageInput IMG = new ImageInput(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1}, "image/jpeg");

    private static AiRequest visionRequest() {
        return AiRequest.withImages("sys", List.of(AiMessage.user("what is this")), 200, "", List.of(IMG));
    }

    @Test
    void imagesRequireVisionCapabilityAndViceVersa() {
        assertThrows(IllegalArgumentException.class, () ->
                new AiRequest("s", List.of(AiMessage.user("x")), 10, "", AiCapability.TEXT, List.of(IMG)));
        assertThrows(IllegalArgumentException.class, () ->
                new AiRequest("s", List.of(AiMessage.user("x")), 10, "", AiCapability.VISION, List.of()));
        assertThrows(IllegalArgumentException.class, () ->
                AiRequest.withImages("s", List.of(AiMessage.assistant("x")), 10, "", List.of(IMG)));
        assertDoesNotThrow(TestSupport::request); // legacy 5-arg shape still works
        assertFalse(TestSupport.request().hasImages());
    }

    @Test
    void imageRidesOnTheLastUserMessage() {
        AiRequest r = AiRequest.withImages("s",
                List.of(AiMessage.user("a"), AiMessage.assistant("b"), AiMessage.user("c")), 10, "", List.of(IMG));
        assertEquals(2, r.imageMessageIndex());
    }

    @Test
    void visionRoutingNeverSelectsTextOnlyModels() {
        var clock = new TestSupport.MutableClock();
        var det = TestSupport.detector();
        // llama-3.1-8b-instant is text only; llama-4-scout sees; gemini-* sees.
        var table = new RoutingTable(CHAIN, CHAIN, "", "", det);
        var groq = new TestSupport.FakeProvider(AiProviderType.GROQ, true, clock);
        var gem = new TestSupport.FakeProvider(AiProviderType.GEMINI, true, clock);
        var router = new AiRouter(List.of(groq, gem), table, new ProviderHealthTracker(clock),
                AiRouter.Settings.defaults(), AiUsageRecorder.NOOP, clock);

        var order = router.plannedOrder(UserPlan.FREE, AiCapability.VISION);
        assertFalse(order.isEmpty());
        assertTrue(order.stream().allMatch(s -> s.supports(AiCapability.VISION)));
        assertTrue(order.stream().noneMatch(s -> s.model().equals("llama-3.1-8b-instant")));
    }

    @Test
    void fallbackOnlyTriesVisionCapableCandidates() {
        var clock = new TestSupport.MutableClock();
        var table = new RoutingTable(CHAIN, CHAIN, "", "", TestSupport.detector());
        var groq = new TestSupport.FakeProvider(AiProviderType.GROQ, true, clock).thenRateLimit(0);
        var gem = new TestSupport.FakeProvider(AiProviderType.GEMINI, true, clock).thenText("ok");
        var router = new AiRouter(List.of(groq, gem), table, new ProviderHealthTracker(clock),
                AiRouter.Settings.defaults(), AiUsageRecorder.NOOP, clock);

        AiResponse r = router.generate(new AiRouter.CallContext(UUID.randomUUID(), UserPlan.PREMIUM, "FOOD_IMAGE_ANALYSIS"),
                visionRequest());
        assertEquals("ok", r.text());
        assertEquals(List.of("llama-4-scout-x"), groq.modelsCalled);   // never the 8b text model
        assertEquals(List.of("gemini-x"), gem.modelsCalled);
    }

    @Test
    void noVisionModelConfiguredMeansNotConfigured_neverATextFallback() {
        var clock = new TestSupport.MutableClock();
        var table = new RoutingTable("groq:llama-3.1-8b-instant", "groq:llama-3.1-8b-instant", "", "", TestSupport.detector());
        var groq = new TestSupport.FakeProvider(AiProviderType.GROQ, true, clock);
        var router = new AiRouter(List.of(groq), table, new ProviderHealthTracker(clock),
                AiRouter.Settings.defaults(), AiUsageRecorder.NOOP, clock);

        assertFalse(router.hasConfiguredProvider(UserPlan.PREMIUM, AiCapability.VISION));
        var ex = assertThrows(AiUnavailableException.class, () ->
                router.generate(new AiRouter.CallContext(UUID.randomUUID(), UserPlan.PREMIUM, "F"), visionRequest()));
        assertEquals(AiUnavailableException.Reason.NOT_CONFIGURED, ex.reason());
        assertTrue(groq.modelsCalled.isEmpty());
    }

    @Test
    void usageRecordsCarryVisionCapabilityButNoImageData() {
        var clock = new TestSupport.MutableClock();
        var table = new RoutingTable("gemini:gemini-x", "gemini:gemini-x", "", "", TestSupport.detector());
        var gem = new TestSupport.FakeProvider(AiProviderType.GEMINI, true, clock).thenText("ok");
        var usage = new TestSupport.RecordingUsage();
        var router = new AiRouter(List.of(gem), table, new ProviderHealthTracker(clock),
                AiRouter.Settings.defaults(), usage, clock);
        router.generate(new AiRouter.CallContext(UUID.randomUUID(), UserPlan.PREMIUM, "FOOD_IMAGE_ANALYSIS"), visionRequest());
        assertEquals(1, usage.records.size());
        assertEquals(AiCapability.VISION, usage.records.get(0).capability());
        assertFalse(usage.records.get(0).toString().contains("base64"));
    }
}
