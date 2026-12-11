package com.ft.forma.ai.provider;

import com.ft.forma.ai.AiProviderType;
import com.ft.forma.ai.HttpTransport;

import java.time.Duration;

/** Groq (OpenAI-compatible). Key: GROQ_API. */
public class GroqProvider extends OpenAiCompatibleProvider {

    public GroqProvider(HttpTransport http, String apiKey, String baseUrl, Duration timeout) {
        super(AiProviderType.GROQ, http, apiKey, baseUrl, timeout);
    }
}
