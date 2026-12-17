package com.ft.forma.ai.provider;

import com.ft.forma.ai.*;
import com.ft.forma.service.GeminiKeyPool;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Adapter tests with a scripted HttpTransport: no network, no keys. */
class ProviderAdaptersTest {

    /** Returns queued results (or throws a queued IOException) and records every call. */
    static final class FakeTransport implements HttpTransport {
        record Call(String url, Map<String, String> headers, String body) {}
        final LinkedList<Object> queue = new LinkedList<>();
        final List<Call> calls = new ArrayList<>();

        FakeTransport reply(int status, String body) {
            queue.add(new Result(status, body, Map.of())); return this;
        }
        FakeTransport reply(int status, String body, Map<String, String> headers) {
            queue.add(new Result(status, body, headers)); return this;
        }
        FakeTransport fail() { queue.add(new IOException("timeout")); return this; }

        @Override
        public Result post(String url, Map<String, String> headers, String body, Duration timeout) throws IOException {
            calls.add(new Call(url, headers, body));
            Object next = queue.poll();
            if (next instanceof IOException e) throw e;
            return (Result) next;
        }
    }

    private static final AiRequest REQ = new AiRequest("SYSTEM", List.of(
            AiMessage.user("hello"), AiMessage.assistant("hi"), AiMessage.user("again")),
            300, "LOW", AiCapability.TEXT);

    private static final String OPENAI_OK =
            "{\"choices\":[{\"message\":{\"content\":\" Hello there \"},\"finish_reason\":\"stop\"}],"
                    + "\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":4}}";

    private static final String GEMINI_OK =
            "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Gem \"},{\"thought\":true,\"text\":\"hidden\"},"
                    + "{\"text\":\"answer\"}]}}],\"usageMetadata\":{\"promptTokenCount\":20,\"candidatesTokenCount\":7}}";

    private static GroqProvider groq(FakeTransport t, String key) {
        return new GroqProvider(t, key, "https://groq.test/openai/v1/", Duration.ofSeconds(5));
    }

    private static GeminiProvider gemini(FakeTransport t, String keys) {
        return new GeminiProvider(t, new GeminiKeyPool(keys, 60, 600), "https://gem.test/v1beta/models/", Duration.ofSeconds(5));
    }

    private static FailureKind kind(Runnable r) {
        return assertThrows(AiProviderException.class, r::run).kind();
    }

    // ------------------------------------------------------------ Groq / OpenAI-compatible

    @Test
    void groqBuildsAnOpenAiRequestAndParsesTheAnswer() {
        FakeTransport t = new FakeTransport().reply(200, OPENAI_OK);
        AiResponse r = groq(t, "secret-groq").generate(REQ, "llama-x");
        assertEquals("Hello there", r.text());
        assertEquals(AiProviderType.GROQ, r.provider());
        assertEquals(12, r.inputTokens());
        assertEquals(4, r.outputTokens());

        FakeTransport.Call c = t.calls.get(0);
        assertEquals("https://groq.test/openai/v1/chat/completions", c.url());
        assertEquals("Bearer secret-groq", c.headers().get("authorization"));
        assertTrue(c.body().contains("\"model\":\"llama-x\""));
        assertTrue(c.body().contains("\"role\":\"system\""));
        assertTrue(c.body().contains("\"max_completion_tokens\":300"));
        assertTrue(c.body().contains("\"role\":\"assistant\""));
    }

    @Test
    void noKeyMeansNotConfigured() {
        assertFalse(groq(new FakeTransport(), "  ").isConfigured());
        assertTrue(groq(new FakeTransport(), "k").isConfigured());
    }

    @Test
    void openAiStatusCodesMapToFailureKinds() {
        assertEquals(FailureKind.RATE_LIMITED, kind(() -> groq(new FakeTransport().reply(429, "{}"), "k").generate(REQ, "m")));
        assertEquals(FailureKind.AUTH, kind(() -> groq(new FakeTransport().reply(401, "{}"), "k").generate(REQ, "m")));
        assertEquals(FailureKind.AUTH, kind(() -> groq(new FakeTransport().reply(402, "{}"), "k").generate(REQ, "m")));
        assertEquals(FailureKind.TRANSIENT, kind(() -> groq(new FakeTransport().reply(503, "{}"), "k").generate(REQ, "m")));
        assertEquals(FailureKind.TRANSIENT, kind(() -> groq(new FakeTransport().fail(), "k").generate(REQ, "m")));
        assertEquals(FailureKind.BAD_REQUEST, kind(() -> groq(new FakeTransport().reply(404, "{}"), "k").generate(REQ, "m")));
    }

    @Test
    void retryAfterHeaderIsReported() {
        FakeTransport t = new FakeTransport().reply(429, "{}", Map.of("retry-after", "42"));
        AiProviderException e = assertThrows(AiProviderException.class, () -> groq(t, "k").generate(REQ, "m"));
        assertEquals(42, e.retryAfterSeconds());
    }

    @Test
    void emptyOrBlockedOpenAiAnswers() {
        String empty = "{\"choices\":[{\"message\":{\"content\":\"\"},\"finish_reason\":\"stop\"}]}";
        String filtered = "{\"choices\":[{\"message\":{\"content\":\"\"},\"finish_reason\":\"content_filter\"}]}";
        assertEquals(FailureKind.INVALID_RESPONSE, kind(() -> groq(new FakeTransport().reply(200, empty), "k").generate(REQ, "m")));
        assertEquals(FailureKind.BLOCKED, kind(() -> groq(new FakeTransport().reply(200, filtered), "k").generate(REQ, "m")));
        assertEquals(FailureKind.INVALID_RESPONSE, kind(() -> groq(new FakeTransport().reply(200, "not json"), "k").generate(REQ, "m")));
    }

    @Test
    void openRouterSendsAttributionHeadersAndHandlesErrorBodiesWith200() {
        FakeTransport t = new FakeTransport().reply(200, OPENAI_OK);
        OpenRouterProvider p = new OpenRouterProvider(t, "or-key", "https://or.test/api/v1", Duration.ofSeconds(5),
                "https://forma.example", "Forma");
        AiResponse r = p.generate(REQ, "meta-llama/llama-3.3-70b-instruct:free");
        assertEquals(AiProviderType.OPENROUTER, r.provider());
        assertEquals("https://forma.example", t.calls.get(0).headers().get("http-referer"));
        assertEquals("Forma", t.calls.get(0).headers().get("x-title"));
        assertEquals("https://or.test/api/v1/chat/completions", t.calls.get(0).url());

        FakeTransport limited = new FakeTransport().reply(200, "{\"error\":{\"code\":429,\"message\":\"slow down\"}}");
        OpenRouterProvider p2 = new OpenRouterProvider(limited, "k", "https://or.test/api/v1", Duration.ofSeconds(5), "", "");
        assertEquals(FailureKind.RATE_LIMITED, kind(() -> p2.generate(REQ, "m")));
    }

    // ------------------------------------------------------------ Gemini

    @Test
    void geminiBuildsItsOwnRequestAndSkipsThoughtParts() {
        FakeTransport t = new FakeTransport().reply(200, GEMINI_OK);
        AiResponse r = gemini(t, "gk1").generate(REQ, "gemini-test");
        assertEquals("Gem answer", r.text());
        assertEquals(20, r.inputTokens());
        assertEquals(7, r.outputTokens());

        FakeTransport.Call c = t.calls.get(0);
        assertEquals("https://gem.test/v1beta/models/gemini-test:generateContent", c.url());
        assertEquals("gk1", c.headers().get("x-goog-api-key"));
        assertTrue(c.body().contains("\"systemInstruction\""));
        assertTrue(c.body().contains("\"role\":\"model\""));
        assertTrue(c.body().contains("\"thinkingLevel\":\"LOW\""));
        assertTrue(c.body().contains("\"maxOutputTokens\":300"));
    }

    @Test
    void geminiRotatesToTheNextKeyOnQuota() {
        FakeTransport t = new FakeTransport().reply(429, "{}").reply(200, GEMINI_OK);
        AiResponse r = gemini(t, "k1,k2").generate(REQ, "m");
        assertEquals("Gem answer", r.text());
        assertEquals(2, t.calls.size());
        assertNotEquals(t.calls.get(0).headers().get("x-goog-api-key"), t.calls.get(1).headers().get("x-goog-api-key"));
    }

    @Test
    void geminiReportsRateLimitWhenEveryKeyIsOutOfQuota() {
        FakeTransport t = new FakeTransport().reply(429, "{}").reply(429, "{}");
        assertEquals(FailureKind.RATE_LIMITED, kind(() -> gemini(t, "k1,k2").generate(REQ, "m")));
    }

    @Test
    void geminiTreatsHttp400ApiKeyInvalidAsAKeyProblem() {
        String badKey = "{\"error\":{\"status\":\"INVALID_ARGUMENT\",\"message\":\"API key not valid\","
                + "\"details\":[{\"reason\":\"API_KEY_INVALID\"}]}}";
        FakeTransport t = new FakeTransport().reply(400, badKey).reply(200, GEMINI_OK);
        assertEquals("Gem answer", gemini(t, "bad,good").generate(REQ, "m").text());

        FakeTransport all = new FakeTransport().reply(400, badKey).reply(400, badKey);
        assertEquals(FailureKind.AUTH, kind(() -> gemini(all, "bad1,bad2").generate(REQ, "m")));
    }

    @Test
    void geminiOtherBadRequestIsNotRetriedOnAnotherKey() {
        FakeTransport t = new FakeTransport().reply(400, "{\"error\":{\"message\":\"bad json\"}}");
        assertEquals(FailureKind.BAD_REQUEST, kind(() -> gemini(t, "k1,k2").generate(REQ, "m")));
        assertEquals(1, t.calls.size());
    }

    @Test
    void geminiBlockedPromptAndEmptyAnswer() {
        String blocked = "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}";
        String empty = "{\"candidates\":[{\"finishReason\":\"STOP\"}]}";
        assertEquals(FailureKind.BLOCKED, kind(() -> gemini(new FakeTransport().reply(200, blocked), "k").generate(REQ, "m")));
        assertEquals(FailureKind.INVALID_RESPONSE, kind(() -> gemini(new FakeTransport().reply(200, empty), "k").generate(REQ, "m")));
    }

    @Test
    void geminiNetworkTroubleIsTransient() {
        FakeTransport t = new FakeTransport().fail().fail().fail();
        assertEquals(FailureKind.TRANSIENT, kind(() -> gemini(t, "k1,k2,k3").generate(REQ, "m")));
    }

    @Test
    void geminiWithoutKeysIsNotConfigured() {
        assertFalse(gemini(new FakeTransport(), "").isConfigured());
    }
}
