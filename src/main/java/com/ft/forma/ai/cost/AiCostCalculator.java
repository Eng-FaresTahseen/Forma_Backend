package com.ft.forma.ai.cost;

import com.ft.forma.ai.AiCapability;
import com.ft.forma.ai.AiProviderType;
import com.ft.forma.ai.TokenUsage;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

/**
 * Pure, exact (BigDecimal) per-attempt cost. No Spring, no I/O beyond the catalogue lookup.
 *
 *   uncachedInput = input - cached          (cached is a SUBSET of input for Groq, OpenRouter, Gemini)
 *   cost = uncachedInput x inputRate/1e6 + cached x cachedRate/1e6 + output x outputRate/1e6
 *   - no cachedRate  -> cached tokens are billed at the input rate (no discount invented)
 *   - VISION and a visionInputRate -> that rate replaces the input rate for uncached input
 *   - output already includes thinking/reasoning tokens (see 3B-1 parsing rules)
 *
 * Decision order: provider-reported cost > calculated > UNKNOWN / NO_USAGE. A missing price is
 * UNKNOWN, never zero. Only USD price rows are used (no FX here).
 */
public final class AiCostCalculator {

    private static final int SCALE = 10;
    private final PricingCatalogue catalogue;

    public AiCostCalculator(PricingCatalogue catalogue) {
        this.catalogue = catalogue;
    }

    public CostResult cost(AiProviderType provider, String requestedModel, AiCapability capability,
                           boolean success, TokenUsage usage, Instant at) {
        TokenUsage u = usage == null ? TokenUsage.UNKNOWN : usage;
        BigDecimal reported = u.providerCostUsd();

        // Price version: the resolved model first (exact model that served), then the requested one.
        Optional<ModelPrice> price = Optional.empty();
        if (u.resolvedModel() != null) price = lookup(provider, u.resolvedModel(), at);
        if (price.isEmpty()) price = lookup(provider, requestedModel, at);

        BigDecimal calculated = null;
        Integer billedIn = null, billedCached = null, billedOut = null;
        if (price.isPresent() && u.isActual()) {
            ModelPrice p = price.get();
            int in = u.inputOrZero();
            int cached = Math.min(u.cachedInputTokens() == null ? 0 : u.cachedInputTokens(), in);
            int uncached = in - cached;
            int out = u.outputOrZero();
            BigDecimal inRate = capability == AiCapability.VISION && p.visionInputPer1m() != null
                    ? p.visionInputPer1m() : p.inputPer1m();
            BigDecimal cachedRate = p.cachedInputPer1m() == null ? inRate : p.cachedInputPer1m();
            calculated = per1m(uncached, inRate).add(per1m(cached, cachedRate)).add(per1m(out, p.outputPer1m()))
                    .setScale(SCALE, java.math.RoundingMode.HALF_UP);
            billedIn = uncached;
            billedCached = cached;
            billedOut = out;
        }

        ModelPrice p = price.orElse(null);
        String version = p == null ? null : p.version();
        BigDecimal rIn = p == null ? null : p.inputPer1m();
        BigDecimal rCached = p == null ? null : p.cachedInputPer1m();
        BigDecimal rOut = p == null ? null : p.outputPer1m();

        if (reported != null) {
            return new CostResult(CostResult.Status.PROVIDER_REPORTED, reported.setScale(SCALE, java.math.RoundingMode.HALF_UP),
                    reported, calculated, version, rIn, rCached, rOut, billedIn, billedCached, billedOut, at);
        }
        if (calculated != null) {
            return new CostResult(CostResult.Status.CALCULATED, calculated, null, calculated,
                    version, rIn, rCached, rOut, billedIn, billedCached, billedOut, at);
        }
        // No usable number. A failed attempt that never reported usage is presumed unbilled;
        // everything else (success without usage, estimated usage, actual usage without a price) is UNKNOWN.
        boolean noUsage = !success && u.accuracy() == TokenUsage.Accuracy.UNKNOWN && u.inputTokens() == null;
        return new CostResult(noUsage ? CostResult.Status.NO_USAGE : CostResult.Status.UNKNOWN, null, null, null,
                version, rIn, rCached, rOut, null, null, null, at);
    }

    private Optional<ModelPrice> lookup(AiProviderType provider, String model, Instant at) {
        if (model == null) return Optional.empty();
        return catalogue.find(provider.name(), model, at).filter(p -> "USD".equals(p.currency()) && p.activeAt(at));
    }

    /** tokens x rate / 1,000,000, exact. */
    static BigDecimal per1m(int tokens, BigDecimal ratePer1m) {
        return BigDecimal.valueOf(tokens).multiply(ratePer1m).movePointLeft(6);
    }
}
