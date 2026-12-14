package com.ft.forma.ai;

/**
 * What came back. {@code inputTokens}/{@code outputTokens} are the legacy int views (0 when the
 * vendor did not report them); {@code usage} is the authoritative per-attempt record (3B-1).
 */
public record AiResponse(
        String text,
        AiProviderType provider,
        String model,
        int inputTokens,
        int outputTokens,
        long latencyMs,
        TokenUsage usage
) {
    public AiResponse {
        usage = usage == null ? TokenUsage.fromLegacy(inputTokens, outputTokens) : usage;
    }

    /** The pre-3B-1 shape; every existing caller keeps compiling. */
    public AiResponse(String text, AiProviderType provider, String model,
                      int inputTokens, int outputTokens, long latencyMs) {
        this(text, provider, model, inputTokens, outputTokens, latencyMs, null);
    }

    /** Adapter shape: the int views are derived from the reported usage. */
    public static AiResponse of(String text, AiProviderType provider, String model, TokenUsage usage) {
        return new AiResponse(text, provider, model, usage.inputOrZero(), usage.outputOrZero(), 0, usage);
    }

    public AiResponse withLatency(long ms) {
        return new AiResponse(text, provider, model, inputTokens, outputTokens, ms, usage);
    }
}
