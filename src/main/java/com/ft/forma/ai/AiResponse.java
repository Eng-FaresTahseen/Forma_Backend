package com.ft.forma.ai;

/** What came back. Token counts are 0 when the vendor did not report them. */
public record AiResponse(
        String text,
        AiProviderType provider,
        String model,
        int inputTokens,
        int outputTokens,
        long latencyMs
) {
    public AiResponse withLatency(long ms) {
        return new AiResponse(text, provider, model, inputTokens, outputTokens, ms);
    }
}
