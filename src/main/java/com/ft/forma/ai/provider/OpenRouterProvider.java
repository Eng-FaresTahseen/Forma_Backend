package com.ft.forma.ai.provider;

import com.ft.forma.ai.AiProviderType;
import com.fasterxml.jackson.databind.JsonNode;
import com.ft.forma.ai.HttpTransport;
import com.ft.forma.ai.TokenUsage;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** OpenRouter (OpenAI-compatible). Key: OPENROUTER_API. */
public class OpenRouterProvider extends OpenAiCompatibleProvider {

    private final String referer;
    private final String title;

    public OpenRouterProvider(HttpTransport http, String apiKey, String baseUrl, Duration timeout,
                              String referer, String title) {
        super(AiProviderType.OPENROUTER, http, apiKey, baseUrl, timeout);
        this.referer = referer == null ? "" : referer.trim();
        this.title = title == null ? "" : title.trim();
    }

    @Override
    protected Map<String, String> extraHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        if (!referer.isEmpty()) h.put("http-referer", referer);
        if (!title.isEmpty()) h.put("x-title", title);
        return h;
    }

    @Override
    protected TokenUsage parseUsage(JsonNode root) { return UsageParsers.openRouter(root); }
}
