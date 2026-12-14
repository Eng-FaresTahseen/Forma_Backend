package com.ft.forma.ai.provider;

import com.ft.forma.ai.*;
import com.ft.forma.ai.provider.ProviderAdaptersTest.FakeTransport;
import com.ft.forma.service.GeminiKeyPool;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 3B-1: per-vendor token parsing through the real adapters with a scripted transport. */
class UsageParsingTest {

    private static final AiRequest REQ = new AiRequest("S", List.of(AiMessage.user("hi")), 100, "", AiCapability.TEXT);

    private static String openAi(String id, String model, String usageJson) {
        return "{\"id\":\"" + id + "\",\"model\":\"" + model + "\",\"choices\":[{\"message\":{\"content\":\"ok\"},"
                + "\"finish_reason\":\"stop\"}]" + (usageJson == null ? "" : ",\"usage\":" + usageJson) + "}";
    }

    private static AiResponse groq(String body) {
        return new GroqProvider(new FakeTransport().reply(200, body), "k", "https://g.test/v1", Duration.ofSeconds(5))
                .generate(REQ, "req-model");
    }

    private static AiResponse openRouter(String body) {
        return new OpenRouterProvider(new FakeTransport().reply(200, body), "k", "https://o.test/v1", Duration.ofSeconds(5), "", "")
                .generate(REQ, "req-model");
    }

    private static GeminiProvider gemini(String body) {
        return new GeminiProvider(new FakeTransport().reply(200, body), new GeminiKeyPool("key1", 60, 600),
                "https://gem.test/v1beta/models/", Duration.ofSeconds(5));
    }

    private static String geminiBody(String usageJson) {
        return "{\"responseId\":\"resp-9\",\"modelVersion\":\"gemini-served\",\"candidates\":[{\"content\":{\"parts\":"
                + "[{\"text\":\"hello\"}]}}]" + (usageJson == null ? "" : ",\"usageMetadata\":" + usageJson) + "}";
    }

    @Test
    void groqUsageIsActualWithIdsAndCachedTokens() {
        TokenUsage u = groq(openAi("chatcmpl-1", "llama-served",
                "{\"prompt_tokens\":100,\"completion_tokens\":20,\"total_tokens\":120,"
                        + "\"prompt_tokens_details\":{\"cached_tokens\":64}}")).usage();
        assertEquals(TokenUsage.Accuracy.ACTUAL, u.accuracy());
        assertEquals(100, u.inputTokens());
        assertEquals(20, u.outputTokens());
        assertEquals(120, u.totalTokens());
        assertEquals(64, u.cachedInputTokens());
        assertEquals("chatcmpl-1", u.providerRequestId());
        assertEquals("llama-served", u.resolvedModel());
    }

    @Test
    void openRouterUsageIsActualAndKeepsTheResolvedModel() {
        AiResponse r = openRouter(openAi("gen-77", "vendor/served-model:free",
                "{\"prompt_tokens\":10,\"completion_tokens\":3,\"total_tokens\":13,\"cost\":0.0002}"));
        assertEquals("req-model", r.model());                              // what we asked for
        assertEquals("vendor/served-model:free", r.usage().resolvedModel()); // what served it
        assertEquals("gen-77", r.usage().providerRequestId());
        assertEquals(10, r.inputTokens());
        assertNull(r.usage().cachedInputTokens());                         // not reported -> null, not 0
        assertTrue(r.usage().isActual());
    }

    @Test
    void geminiOutputIncludesThinkingTokensAndKeepsReportedTotal() {
        TokenUsage u = gemini(geminiBody(
                "{\"promptTokenCount\":50,\"candidatesTokenCount\":10,\"thoughtsTokenCount\":30,"
                        + "\"totalTokenCount\":90,\"cachedContentTokenCount\":8}"))
                .generate(REQ, "gem-model").usage();
        assertEquals(50, u.inputTokens());
        assertEquals(40, u.outputTokens()); // 10 + 30 thinking (billed as output)
        assertEquals(90, u.totalTokens());
        assertEquals(8, u.cachedInputTokens());
        assertEquals("resp-9", u.providerRequestId());
        assertEquals("gemini-served", u.resolvedModel());
        assertTrue(u.isActual());
    }

    @Test
    void geminiMissingCandidatesCountIsZeroOnlyWhenTotalProvesTheShape() {
        TokenUsage withTotal = gemini(geminiBody("{\"promptTokenCount\":5,\"totalTokenCount\":5}"))
                .generate(REQ, "m").usage();
        assertEquals(0, withTotal.outputTokens());
        assertTrue(withTotal.isActual());

        TokenUsage promptOnly = gemini(geminiBody("{\"promptTokenCount\":5}")).generate(REQ, "m").usage();
        assertNull(promptOnly.outputTokens());
        assertEquals(TokenUsage.Accuracy.UNKNOWN, promptOnly.accuracy());
        assertEquals(5, promptOnly.inputTokens()); // what WAS reported is preserved
    }

    @Test
    void missingUsageIsUnknownNotZeroOrActual() {
        TokenUsage g = groq(openAi("id", "m", null)).usage();
        assertEquals(TokenUsage.Accuracy.UNKNOWN, g.accuracy());
        assertNull(g.inputTokens());
        assertNull(g.outputTokens());
        assertEquals("id", g.providerRequestId());

        TokenUsage gem = gemini(geminiBody(null)).generate(REQ, "m").usage();
        assertEquals(TokenUsage.Accuracy.UNKNOWN, gem.accuracy());
        assertNull(gem.inputTokens());
    }

    @Test
    void partialOpenAiUsageIsUnknownButKeepsWhatWasReported() {
        TokenUsage u = groq(openAi("id", "m", "{\"prompt_tokens\":7}")).usage();
        assertEquals(TokenUsage.Accuracy.UNKNOWN, u.accuracy());
        assertEquals(7, u.inputTokens());
        assertNull(u.outputTokens());
    }

    @Test
    void inconsistentTotalIsKeptAsReportedNotRecomputed() {
        TokenUsage u = groq(openAi("id", "m", "{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":99}")).usage();
        assertEquals(99, u.totalTokens());
        assertEquals(10, u.inputTokens());
        assertEquals(5, u.outputTokens());
    }

    @Test
    void aBlockedAnswerStillCarriesTheUsageTheVendorReported() {
        String body = "{\"id\":\"b1\",\"choices\":[{\"message\":{\"content\":\"\"},\"finish_reason\":\"content_filter\"}],"
                + "\"usage\":{\"prompt_tokens\":30,\"completion_tokens\":0}}";
        AiProviderException e = assertThrows(AiProviderException.class, () -> groq(body));
        assertEquals(FailureKind.BLOCKED, e.kind());
        assertEquals(30, e.usage().inputTokens());
        assertEquals(0, e.usage().outputTokens());
        assertTrue(e.usage().isActual());
    }

    @Test
    void httpFailuresCarryUnknownUsage() {
        AiProviderException e = assertThrows(AiProviderException.class, () ->
                new GroqProvider(new FakeTransport().reply(429, "{}"), "k", "https://g.test/v1", Duration.ofSeconds(5))
                        .generate(REQ, "m"));
        assertEquals(TokenUsage.Accuracy.UNKNOWN, e.usage().accuracy());
    }

    @Test
    void estimatedIsNeverActualAndLegacyZeroIsUnknown() {
        TokenUsage est = TokenUsage.estimated(100, 20);
        assertEquals(TokenUsage.Accuracy.ESTIMATED, est.accuracy());
        assertFalse(est.isActual());
        assertEquals(TokenUsage.Accuracy.UNKNOWN, TokenUsage.fromLegacy(0, 0).accuracy());
        assertEquals(TokenUsage.Accuracy.ACTUAL, TokenUsage.fromLegacy(3, 2).accuracy());
        assertNull(new TokenUsage(-5, 1, null, null, null, null, null).inputTokens()); // negatives are not data
    }

    @Test
    void openRouterReportedCostIsReadFromItsDocumentedField() {
        TokenUsage u = openRouter(openAi("gen-1", "m", "{\"prompt_tokens\":10,\"completion_tokens\":3,\"cost\":0.00042}")).usage();
        assertEquals(0, new java.math.BigDecimal("0.00042").compareTo(u.providerCostUsd()));
    }

    @Test
    void openRouterByokUsesTheUpstreamCostAndGroqNeverReadsACostField() {
        TokenUsage byok = openRouter(openAi("g", "m", "{\"prompt_tokens\":1,\"completion_tokens\":1,\"is_byok\":true,\"cost\":0,"
                + "\"cost_details\":{\"upstream_inference_cost\":0.01}}")).usage();
        assertEquals(0, new java.math.BigDecimal("0.01").compareTo(byok.providerCostUsd()));

        TokenUsage groqU = groq(openAi("g", "m", "{\"prompt_tokens\":1,\"completion_tokens\":1,\"cost\":99}")).usage();
        assertNull(groqU.providerCostUsd()); // another provider's schema is never assumed
        assertNull(openRouter(openAi("g", "m", "{\"prompt_tokens\":1,\"completion_tokens\":1}")).usage().providerCostUsd());
    }
}
