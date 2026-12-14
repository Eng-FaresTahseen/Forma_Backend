package com.ft.forma.ai.spend;

import com.ft.forma.ai.AiCapability;
import com.ft.forma.ai.AiMessage;
import com.ft.forma.ai.AiProviderType;
import com.ft.forma.ai.AiRequest;
import com.ft.forma.ai.cost.ModelPrice;
import com.ft.forma.ai.cost.PricingCatalogue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Optional;

/**
 * Conservative MAXIMUM cost exposure of one provider attempt, from the 3B-2 price catalogue.
 *
 *   inputTokens  = ceil(chars / charsPerToken) + images x tokensPerImage + messages x tokensPerMessage
 *   outputTokens = request.maxOutputTokens()   (thinking tokens are inside the output cap)
 *   exposure     = input x max(inputRate, cachedRate, visionRate) + output x outputRate
 *
 * Over-estimating is safe (the unused part is released at settlement); under-estimating is covered by
 * the overrun accounting. A missing price is {@link Kind#UNKNOWN}, never zero. Prompt text is only
 * measured (length), never stored or logged.
 */
public final class SpendEstimator {

    public enum Kind {
        /** Explicit price, exposure > 0. */
        PRICED,
        /** Explicit price with zero input and output rates: no monetary exposure. */
        ZERO,
        /** No usable price version (or an unreadable catalogue). */
        UNKNOWN
    }

    public record Estimate(Kind kind, BigDecimal maxUsd, int inputTokens, int outputTokens, String priceVersion) {}

    private static final int SCALE = 10;
    private final PricingCatalogue catalogue;
    private final SpendSettings settings;

    public SpendEstimator(PricingCatalogue catalogue, SpendSettings settings) {
        this.catalogue = catalogue;
        this.settings = settings;
    }

    public Estimate estimate(AiProviderType provider, String model, AiRequest request, Instant at) {
        int in = inputTokens(request);
        int out = Math.max(1, request.maxOutputTokens());
        Optional<ModelPrice> price;
        try {
            price = catalogue.find(provider.name(), model, at)
                    .filter(p -> "USD".equals(p.currency()) && p.activeAt(at));
        } catch (RuntimeException e) {
            price = Optional.empty();
        }
        if (price.isEmpty()) return new Estimate(Kind.UNKNOWN, null, in, out, null);

        ModelPrice p = price.get();
        BigDecimal inRate = p.inputPer1m();
        if (p.cachedInputPer1m() != null) inRate = inRate.max(p.cachedInputPer1m());
        if (request.capability() == AiCapability.VISION && p.visionInputPer1m() != null) {
            inRate = inRate.max(p.visionInputPer1m());
        }
        BigDecimal cost = per1m(in, inRate).add(per1m(out, p.outputPer1m()));
        if (cost.signum() == 0) return new Estimate(Kind.ZERO, BigDecimal.ZERO, in, out, p.version());
        // Round UP at the 10th decimal: never round exposure down.
        cost = cost.setScale(SCALE, RoundingMode.UP);
        return new Estimate(Kind.PRICED, cost, in, out, p.version());
    }

    int inputTokens(AiRequest r) {
        long chars = r.systemPrompt().length();
        for (AiMessage m : r.messages()) chars += m.text().length();
        long tokens = (long) Math.ceil(chars / settings.charsPerToken());
        tokens += (long) r.images().size() * settings.tokensPerImage();
        tokens += (long) r.messages().size() * settings.tokensPerMessage();
        return (int) Math.min(Integer.MAX_VALUE, Math.max(1, tokens));
    }

    private static BigDecimal per1m(int tokens, BigDecimal ratePer1m) {
        return BigDecimal.valueOf(tokens).multiply(ratePer1m).movePointLeft(6);
    }
}
