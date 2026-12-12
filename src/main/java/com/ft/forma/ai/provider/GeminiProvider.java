package com.ft.forma.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ft.forma.ai.*;
import com.ft.forma.config.JsonSupport;
import com.ft.forma.service.GeminiKeyPool;
import com.ft.forma.service.GeminiKeyPool.PoolKey;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;

/**
 * Adapter for Google Gemini (generateContent). This is the original CoachService call,
 * moved here unchanged in behaviour: it rotates over the key pool, rests keys that hit quota
 * or are invalid, and treats Google's "400 API_KEY_INVALID" as a key problem.
 * Everything Gemini-specific (URL, headers, body, roles, finishReason) stays in this class.
 */
public class GeminiProvider implements AiProvider {

    private static final Logger log = LoggerFactory.getLogger(GeminiProvider.class);

    /** At most this many keys are tried for one call. */
    private static final int MAX_KEYS = 3;

    private final HttpTransport http;
    private final GeminiKeyPool pool;
    private final String apiBase;
    private final Duration timeout;
    private final ObjectMapper mapper = JsonSupport.MAPPER;

    public GeminiProvider(HttpTransport http, GeminiKeyPool pool, String apiBase, Duration timeout) {
        this.http = http;
        this.pool = pool;
        this.apiBase = apiBase.endsWith("/") ? apiBase.substring(0, apiBase.length() - 1) : apiBase;
        this.timeout = timeout;
    }

    @Override public AiProviderType type() { return AiProviderType.GEMINI; }

    @Override public boolean isConfigured() { return !pool.isEmpty(); }

    @Override
    public AiResponse generate(AiRequest request, String model) {
        String payload;
        try {
            payload = mapper.writeValueAsString(buildBody(request));
        } catch (IOException e) {
            throw new AiProviderException(FailureKind.BAD_REQUEST, "could not build Gemini request");
        }

        boolean rateLimited = false;
        long retryAfter = 0;
        int tried = 0;
        int rejected = 0;

        for (PoolKey key : pool.attemptOrder()) {
            if (tried == MAX_KEYS) break;
            tried++;

            HttpTransport.Result res;
            try {
                res = http.post(apiBase + "/" + model + ":generateContent",
                        Map.of("content-type", "application/json", "x-goog-api-key", key.value()),
                        payload, timeout);
            } catch (IOException e) {
                // Never log the key or the message.
                log.warn("Gemini call with key #{} failed: {}", key.number(), e.getClass().getSimpleName());
                continue;
            }

            int status = res.status();
            if (status / 100 == 2) return parse(res.body(), model);

            if (status == 429) {
                pool.markRateLimited(key);
                rateLimited = true;
                retryAfter = Math.max(retryAfter, retryAfter(res));
                continue;
            }
            // Google answers a bad key with HTTP 400 (API_KEY_INVALID), not 401, so 400 is checked too.
            if (status == 401 || status == 403 || isKeyProblem(status, res.body())) {
                pool.markInvalid(key, status, providerMessage(res.body()));
                rejected++;
                continue;
            }
            if (status >= 500) {
                log.warn("Gemini key #{} got HTTP {} from the provider", key.number(), status);
                continue;
            }
            // 400 / 404 / ...: the request or the model name is wrong. Another key will not help.
            log.warn("Gemini answered HTTP {} for model '{}': {}", status, model, providerMessage(res.body()));
            throw new AiProviderException(FailureKind.BAD_REQUEST, "Gemini rejected the request", status, 0);
        }

        if (rateLimited) {
            throw new AiProviderException(FailureKind.RATE_LIMITED, "Gemini quota reached", 429, retryAfter);
        }
        if (rejected > 0 && rejected == tried) {
            log.error("Every Gemini key that was tried was rejected. Check GEMINI_API.");
            throw new AiProviderException(FailureKind.AUTH, "Gemini keys rejected");
        }
        throw new AiProviderException(FailureKind.TRANSIENT, "Gemini unreachable");
    }

    private static long retryAfter(HttpTransport.Result res) {
        String v = res.header("retry-after");
        if (v == null) return 0;
        try { return Long.parseLong(v.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private boolean isKeyProblem(int status, String body) {
        if (status != 400) return false;
        try {
            JsonNode error = mapper.readTree(body).path("error");
            for (JsonNode detail : error.path("details")) {
                if (detail.path("reason").asText("").startsWith("API_KEY_")) return true;
            }
            if ("FAILED_PRECONDITION".equals(error.path("status").asText(""))) return true;
            String m = error.path("message").asText("").toLowerCase(Locale.ROOT);
            return m.contains("api key not valid") || m.contains("api key expired");
        } catch (Exception e) {
            return false;
        }
    }

    private String providerMessage(String body) {
        try {
            String m = mapper.readTree(body).path("error").path("message").asText("");
            if (m.isBlank()) return "(no message)";
            return m.length() > 300 ? m.substring(0, 300) : m;
        } catch (Exception e) {
            return "(unreadable response)";
        }
    }

    private ObjectNode buildBody(AiRequest request) {
        ObjectNode body = mapper.createObjectNode();
        body.putObject("systemInstruction").putArray("parts").addObject().put("text", request.systemPrompt());

        ArrayNode contents = body.putArray("contents");
        int imageAt = request.imageMessageIndex();
        for (int i = 0; i < request.messages().size(); i++) {
            AiMessage m = request.messages().get(i);
            ObjectNode c = contents.addObject();
            c.put("role", m.role() == AiMessage.Role.ASSISTANT ? "model" : "user");
            ArrayNode parts = c.putArray("parts");
            if (i == imageAt) {
                // Gemini inline image data: {"inline_data": {"mime_type": ..., "data": <base64>}} (snake_case, as in Google's REST docs, checked Dec 2026)
                for (ImageInput img : request.images()) {
                    parts.addObject().putObject("inline_data")
                            .put("mime_type", img.mediaType())
                            .put("data", img.base64());
                }
            }
            parts.addObject().put("text", m.text());
        }

        ObjectNode config = body.putObject("generationConfig");
        config.put("maxOutputTokens", request.maxOutputTokens());
        // Temperature stays at the model default: Google recommends that for Gemini 3.x.
        if (!request.thinkingLevel().isBlank()) {
            config.putObject("thinkingConfig")
                    .put("thinkingLevel", request.thinkingLevel().toUpperCase(Locale.ROOT));
        }
        return body;
    }

    private AiResponse parse(String raw, String model) {
        JsonNode root;
        try {
            root = mapper.readTree(raw);
        } catch (IOException e) {
            throw new AiProviderException(FailureKind.INVALID_RESPONSE, "unreadable Gemini answer");
        }
        if (root.path("promptFeedback").hasNonNull("blockReason")) {
            throw new AiProviderException(FailureKind.BLOCKED, "prompt blocked");
        }
        JsonNode candidate = root.path("candidates").path(0);
        StringBuilder reply = new StringBuilder();
        for (JsonNode part : candidate.path("content").path("parts")) {
            if (part.path("thought").asBoolean(false)) continue; // skip reasoning parts
            if (part.hasNonNull("text")) reply.append(part.get("text").asText());
        }
        String text = reply.toString().trim();
        if (text.isEmpty()) {
            String finish = candidate.path("finishReason").asText("");
            log.warn("Gemini returned no text (finishReason={})", finish);
            if ("SAFETY".equals(finish) || "PROHIBITED_CONTENT".equals(finish)) {
                throw new AiProviderException(FailureKind.BLOCKED, "answer blocked");
            }
            throw new AiProviderException(FailureKind.INVALID_RESPONSE, "empty Gemini answer");
        }
        JsonNode usage = root.path("usageMetadata");
        return new AiResponse(text, AiProviderType.GEMINI, model,
                usage.path("promptTokenCount").asInt(0), usage.path("candidatesTokenCount").asInt(0), 0);
    }
}
