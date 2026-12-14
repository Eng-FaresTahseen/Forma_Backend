package com.ft.forma.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.ft.forma.ai.TokenUsage;

/**
 * Vendor-specific token-usage parsing (3B-1). Owned by the adapters; the neutral interface only
 * sees {@link TokenUsage}. Reads numbers and two ids; never touches prompt or answer text.
 *
 * Rules (a missing field is null, never 0):
 *
 * OpenAI-compatible (Groq, OpenRouter): usage.prompt_tokens, usage.completion_tokens,
 *   usage.total_tokens, usage.prompt_tokens_details.cached_tokens; request id = root.id;
 *   resolved model = root.model. Reasoning tokens are already inside completion_tokens. The
 *   provider's total is kept as reported (not recomputed).
 *
 * Gemini: usageMetadata.promptTokenCount (input, includes cached), candidatesTokenCount,
 *   thoughtsTokenCount, totalTokenCount, cachedContentTokenCount; request id = responseId;
 *   resolved model = modelVersion. Reconciliation: Gemini bills thinking tokens as output but
 *   reports them apart, so output = candidates + thoughts. Gemini omits zero-valued fields, so a
 *   missing candidatesTokenCount/thoughtsTokenCount counts as 0 ONLY when promptTokenCount and
 *   (candidatesTokenCount or totalTokenCount) are present; otherwise output stays null (UNKNOWN).
 *   totalTokenCount is kept as reported.
 */
final class UsageParsers {

    private UsageParsers() {}

    static TokenUsage openAiCompatible(JsonNode root) {
        String id = text(root, "id");
        String model = text(root, "model");
        JsonNode u = root.path("usage");
        if (!u.isObject()) return new TokenUsage(null, null, null, null, TokenUsage.Accuracy.UNKNOWN, id, model);
        return TokenUsage.reported(
                num(u, "prompt_tokens"),
                num(u, "completion_tokens"),
                num(u, "total_tokens"),
                num(u.path("prompt_tokens_details"), "cached_tokens"),
                id, model);
    }

    /**
     * OpenRouter = OpenAI-compatible + documented billing fields (usage accounting docs):
     * usage.cost = "total amount charged to your account" in credits (1 credit = 1 USD, assumed);
     * when usage.is_byok is true the provider's own charge is usage.cost_details.upstream_inference_cost.
     */
    static TokenUsage openRouter(JsonNode root) {
        TokenUsage base = openAiCompatible(root);
        JsonNode u = root.path("usage");
        if (!u.isObject()) return base;
        JsonNode cost = u.path("is_byok").asBoolean(false) ? u.path("cost_details").path("upstream_inference_cost") : u.path("cost");
        return cost.isNumber() ? base.withProviderCostUsd(new java.math.BigDecimal(cost.asText())) : base;
    }

    static TokenUsage gemini(JsonNode root) {
        String id = text(root, "responseId");
        String model = text(root, "modelVersion");
        JsonNode u = root.path("usageMetadata");
        if (!u.isObject()) return new TokenUsage(null, null, null, null, TokenUsage.Accuracy.UNKNOWN, id, model);

        Integer prompt = num(u, "promptTokenCount");
        Integer candidates = num(u, "candidatesTokenCount");
        Integer thoughts = num(u, "thoughtsTokenCount");
        Integer total = num(u, "totalTokenCount");

        Integer output = null;
        if (prompt != null && (candidates != null || total != null)) {
            output = (candidates == null ? 0 : candidates) + (thoughts == null ? 0 : thoughts);
        }
        return TokenUsage.reported(prompt, output, total, num(u, "cachedContentTokenCount"), id, model);
    }

    private static Integer num(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isIntegralNumber() && v.canConvertToInt() ? v.asInt() : null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isTextual() ? v.asText() : null;
    }
}
