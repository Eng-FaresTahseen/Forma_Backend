package com.ft.forma.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ft.forma.ai.*;
import com.ft.forma.config.JsonSupport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Base adapter for vendors that speak the OpenAI "chat/completions" protocol (Groq and
 * OpenRouter). Subclasses only supply the vendor, base URL, key and extra headers.
 */
public abstract class OpenAiCompatibleProvider implements AiProvider {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleProvider.class);

    private final AiProviderType type;
    private final HttpTransport http;
    private final String apiKey;
    private final String baseUrl;
    private final Duration timeout;
    private final ObjectMapper mapper = JsonSupport.MAPPER;

    protected OpenAiCompatibleProvider(AiProviderType type, HttpTransport http, String apiKey,
                                       String baseUrl, Duration timeout) {
        this.type = type;
        this.http = http;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.timeout = timeout;
    }

    /** Vendor usage parsing; OpenRouter overrides it to also read its documented cost field. */
    protected TokenUsage parseUsage(JsonNode root) { return UsageParsers.openAiCompatible(root); }

    /** Extra vendor headers (lower-case names). */
    protected Map<String, String> extraHeaders() { return Map.of(); }

    @Override public AiProviderType type() { return type; }

    @Override public boolean isConfigured() { return !apiKey.isEmpty(); }

    @Override
    public AiResponse generate(AiRequest request, String model) {
        String payload;
        try {
            payload = mapper.writeValueAsString(buildBody(request, model));
        } catch (IOException e) {
            throw new AiProviderException(FailureKind.BAD_REQUEST, "could not build request");
        }

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("content-type", "application/json");
        headers.put("authorization", "Bearer " + apiKey);
        headers.putAll(extraHeaders());

        HttpTransport.Result res;
        try {
            res = http.post(baseUrl + "/chat/completions", headers, payload, timeout);
        } catch (IOException e) {
            log.warn("{} call failed: {}", type.id(), e.getClass().getSimpleName()); // never the key
            throw new AiProviderException(FailureKind.TRANSIENT, type.id() + " unreachable");
        }

        int status = res.status();
        if (status / 100 == 2) return parse(res.body(), model);

        String detail = providerMessage(res.body());
        if (status == 429) {
            throw new AiProviderException(FailureKind.RATE_LIMITED, type.id() + " rate limited", status, retryAfter(res));
        }
        if (status == 401 || status == 403 || status == 402) { // 402 = out of credit (OpenRouter)
            log.warn("{} rejected the key (HTTP {}): {}", type.id(), status, detail);
            throw new AiProviderException(FailureKind.AUTH, type.id() + " rejected the key", status, 0);
        }
        if (status == 408 || status >= 500) {
            log.warn("{} HTTP {}", type.id(), status);
            throw new AiProviderException(FailureKind.TRANSIENT, type.id() + " server error", status, 0);
        }
        log.warn("{} answered HTTP {} for model '{}': {}", type.id(), status, model, detail);
        throw new AiProviderException(FailureKind.BAD_REQUEST, type.id() + " rejected the request", status, 0);
    }

    private ObjectNode buildBody(AiRequest request, String model) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", model);
        ArrayNode messages = body.putArray("messages");
        if (!request.systemPrompt().isBlank()) {
            messages.addObject().put("role", "system").put("content", request.systemPrompt());
        }
        int imageAt = request.imageMessageIndex();
        for (int i = 0; i < request.messages().size(); i++) {
            AiMessage m = request.messages().get(i);
            ObjectNode msg = messages.addObject();
            msg.put("role", m.role() == AiMessage.Role.ASSISTANT ? "assistant" : "user");
            if (i == imageAt) {
                // OpenAI-style multimodal content: text part + one image_url part per image (data URL).
                ArrayNode parts = msg.putArray("content");
                parts.addObject().put("type", "text").put("text", m.text());
                for (ImageInput img : request.images()) {
                    parts.addObject().put("type", "image_url")
                            .putObject("image_url").put("url", img.dataUrl());
                }
            } else {
                msg.put("content", m.text());
            }
        }
        body.put("max_completion_tokens", request.maxOutputTokens());
        return body;
    }

    private AiResponse parse(String raw, String model) {
        JsonNode root;
        try {
            root = mapper.readTree(raw);
        } catch (IOException e) {
            throw new AiProviderException(FailureKind.INVALID_RESPONSE, "unreadable answer");
        }

        JsonNode choice = root.path("choices").path(0);
        if (choice.isMissingNode() && root.has("error")) {
            // OpenRouter can answer HTTP 200 with an error body.
            int code = root.path("error").path("code").asInt(0);
            if (code == 429) throw new AiProviderException(FailureKind.RATE_LIMITED, "rate limited", 429, 0);
            if (code == 401 || code == 402 || code == 403) {
                throw new AiProviderException(FailureKind.AUTH, "key rejected", code, 0);
            }
            throw new AiProviderException(FailureKind.TRANSIENT, "provider error " + code, code, 0);
        }

        TokenUsage usage = parseUsage(root);
        String text = choice.path("message").path("content").asText("").trim();
        if (text.isEmpty()) {
            String finish = choice.path("finish_reason").asText("");
            if ("content_filter".equals(finish)) {
                throw new AiProviderException(FailureKind.BLOCKED, "answer blocked", usage);
            }
            throw new AiProviderException(FailureKind.INVALID_RESPONSE, "empty answer", usage);
        }
        if ("content_filter".equals(choice.path("finish_reason").asText(""))) {
            throw new AiProviderException(FailureKind.BLOCKED, "answer blocked", usage);
        }
        return AiResponse.of(text, type, model, usage);
    }

    private static long retryAfter(HttpTransport.Result res) {
        String v = res.header("retry-after");
        if (v == null) return 0;
        try { return Long.parseLong(v.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private String providerMessage(String body) {
        try {
            JsonNode err = mapper.readTree(body).path("error");
            String m = err.isTextual() ? err.asText("") : err.path("message").asText("");
            if (m.isBlank()) return "(no message)";
            return m.length() > 300 ? m.substring(0, 300) : m;
        } catch (Exception e) {
            return "(unreadable response)";
        }
    }
}
