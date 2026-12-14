package com.ft.forma.ai;

/**
 * Token metadata of ONE provider attempt, exactly as the vendor reported it (3B-1).
 *
 * A {@code null} count means "the vendor did not report it". It is never the same as 0.
 *
 * Accuracy:
 *  - ACTUAL    the vendor reported BOTH input and output tokens for this attempt;
 *  - ESTIMATED counts were computed locally (no adapter produces this today; the value exists so a
 *              future estimate can never be mistaken for a vendor number);
 *  - UNKNOWN   the vendor did not report a complete input/output pair (counts that WERE reported
 *              are still kept, but must not be summed as actual usage).
 *
 * No prompt text, no response text, no keys: numbers and two opaque ids only.
 */
public record TokenUsage(
        Integer inputTokens,
        Integer outputTokens,
        Integer totalTokens,
        Integer cachedInputTokens,
        Accuracy accuracy,
        String providerRequestId,
        String resolvedModel,
        java.math.BigDecimal providerCostUsd
) {
    public enum Accuracy { ACTUAL, ESTIMATED, UNKNOWN }

    public static final TokenUsage UNKNOWN = new TokenUsage(null, null, null, null, Accuracy.UNKNOWN, null, null);

    /** The 3B-1 shape (no provider-reported cost). */
    public TokenUsage(Integer inputTokens, Integer outputTokens, Integer totalTokens, Integer cachedInputTokens,
                      Accuracy accuracy, String providerRequestId, String resolvedModel) {
        this(inputTokens, outputTokens, totalTokens, cachedInputTokens, accuracy, providerRequestId, resolvedModel, null);
    }

    public TokenUsage {
        inputTokens = nonNegative(inputTokens);
        outputTokens = nonNegative(outputTokens);
        totalTokens = nonNegative(totalTokens);
        cachedInputTokens = nonNegative(cachedInputTokens);
        accuracy = accuracy == null ? Accuracy.UNKNOWN : accuracy;
        providerRequestId = clip(providerRequestId, 100);
        resolvedModel = clip(resolvedModel, 120);
        providerCostUsd = providerCostUsd != null && providerCostUsd.signum() >= 0 ? providerCostUsd : null;
    }

    /** Adds a provider-reported billed cost in USD (3B-2). Only for a documented provider field. */
    public TokenUsage withProviderCostUsd(java.math.BigDecimal cost) {
        return new TokenUsage(inputTokens, outputTokens, totalTokens, cachedInputTokens, accuracy,
                providerRequestId, resolvedModel, cost);
    }

    /** Builds usage from vendor-reported numbers: ACTUAL only when input AND output are both present. */
    public static TokenUsage reported(Integer in, Integer out, Integer total, Integer cached,
                                      String providerRequestId, String resolvedModel) {
        boolean complete = nonNegative(in) != null && nonNegative(out) != null;
        return new TokenUsage(in, out, total, cached, complete ? Accuracy.ACTUAL : Accuracy.UNKNOWN,
                providerRequestId, resolvedModel);
    }

    /** A local estimate. Always labelled ESTIMATED. */
    public static TokenUsage estimated(int in, int out) {
        return new TokenUsage(in, out, in + out, null, Accuracy.ESTIMATED, null, null);
    }

    /** Wraps the pre-3B-1 int pair. 0/0 was the old "not reported" marker, so it maps to UNKNOWN. */
    public static TokenUsage fromLegacy(int in, int out) {
        if (in <= 0 && out <= 0) return UNKNOWN;
        return reported(Math.max(0, in), Math.max(0, out), null, null, null, null);
    }

    public boolean isActual() { return accuracy == Accuracy.ACTUAL; }

    /** Legacy int views: 0 when not reported. Check {@link #accuracy()} before treating them as usage. */
    public int inputOrZero() { return inputTokens == null ? 0 : inputTokens; }
    public int outputOrZero() { return outputTokens == null ? 0 : outputTokens; }

    private static Integer nonNegative(Integer v) { return v == null || v < 0 ? null : v; }

    private static String clip(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
