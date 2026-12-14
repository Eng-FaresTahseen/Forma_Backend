package com.ft.forma.ai.cost;

import com.ft.forma.ai.*;
import com.ft.forma.ai.cost.CostResult.Status;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** 3B-2: exact money formulas and status semantics. No Spring, no DB. */
class AiCostCalculatorTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    private static final Instant PAST = Instant.parse("2026-01-01T00:00:00Z");

    private static BigDecimal d(String s) { return new BigDecimal(s); }

    private static ModelPrice price(String provider, String model, String version, String in, String cached,
                                    String vision, String out) {
        return new ModelPrice(provider, model, version, d(in), cached == null ? null : d(cached),
                vision == null ? null : d(vision), d(out), "USD", PAST, null, "src", null, true);
    }

    private static PricingCatalogue catalogue(ModelPrice... prices) {
        return (provider, model, at) -> java.util.Arrays.stream(prices)
                .filter(p -> p.provider().equals(provider) && p.model().equals(model) && p.activeAt(at)).findFirst();
    }

    private static AiCostCalculator calc(ModelPrice... prices) { return new AiCostCalculator(catalogue(prices)); }

    private static final ModelPrice GEM = price("GEMINI", "gem", "v1", "0.30", "0.03", null, "2.50");

    @Test
    void inputAndOutputUseExactDecimalFormula() {
        TokenUsage u = TokenUsage.reported(2000, 500, null, null, null, null);
        CostResult r = calc(GEM).cost(AiProviderType.GEMINI, "gem", AiCapability.TEXT, true, u, NOW);
        // 2000*0.30/1e6 + 500*2.50/1e6 = 0.0006 + 0.00125
        assertEquals(0, d("0.0018500000").compareTo(r.costUsd()));
        assertEquals(Status.CALCULATED, r.status());
        assertEquals("v1", r.priceVersion());
        assertEquals(2000, r.billedInputTokens());
        assertEquals(0, r.billedCachedTokens());
        assertEquals(500, r.billedOutputTokens());
    }

    @Test
    void identicalTokensCostDifferentlyOnDifferentModels() {
        ModelPrice cheap = price("GEMINI", "cheap", "v1", "0.10", null, null, "0.40");
        ModelPrice dear = price("GEMINI", "dear", "v1", "1.00", null, null, "5.00");
        TokenUsage u = TokenUsage.reported(1000, 1000, null, null, null, null);
        AiCostCalculator c = calc(cheap, dear);
        assertTrue(c.cost(AiProviderType.GEMINI, "dear", AiCapability.TEXT, true, u, NOW).costUsd()
                .compareTo(c.cost(AiProviderType.GEMINI, "cheap", AiCapability.TEXT, true, u, NOW).costUsd()) > 0);
    }

    @Test
    void cachedTokensAreBilledAtTheCachedRateAndNotAlsoAsInput() {
        TokenUsage u = TokenUsage.reported(1000, 0, null, 400, null, null);
        CostResult r = calc(GEM).cost(AiProviderType.GEMINI, "gem", AiCapability.TEXT, true, u, NOW);
        // 600*0.30/1e6 + 400*0.03/1e6 = 0.00018 + 0.000012
        assertEquals(0, d("0.000192").compareTo(r.costUsd()));
        assertEquals(600, r.billedInputTokens());
        assertEquals(400, r.billedCachedTokens());
    }

    @Test
    void withoutACachedRateCachedTokensAreOrdinaryInputNoInventedDiscount() {
        ModelPrice noCache = price("GROQ", "m", "v1", "1.00", null, null, "2.00");
        TokenUsage u = TokenUsage.reported(1000, 0, null, 400, null, null);
        CostResult r = calc(noCache).cost(AiProviderType.GROQ, "m", AiCapability.TEXT, true, u, NOW);
        assertEquals(0, d("0.001").compareTo(r.costUsd()));
    }

    @Test
    void cachedLargerThanInputIsClampedNotNegative() {
        TokenUsage u = TokenUsage.reported(100, 0, null, 500, null, null);
        CostResult r = calc(GEM).cost(AiProviderType.GEMINI, "gem", AiCapability.TEXT, true, u, NOW);
        assertEquals(0, r.billedInputTokens());
        assertEquals(100, r.billedCachedTokens());
    }

    @Test
    void visionRateAppliesOnlyToVisionRequestsWhenConfigured() {
        ModelPrice p = price("GEMINI", "vis", "v1", "1.00", null, "3.00", "0");
        TokenUsage u = TokenUsage.reported(1_000_000, 0, null, null, null, null);
        AiCostCalculator c = calc(p);
        assertEquals(0, d("3").compareTo(c.cost(AiProviderType.GEMINI, "vis", AiCapability.VISION, true, u, NOW).costUsd()));
        assertEquals(0, d("1").compareTo(c.cost(AiProviderType.GEMINI, "vis", AiCapability.TEXT, true, u, NOW).costUsd()));
    }

    @Test
    void providerReportedCostWinsAndTheCalculationIsStillKept() {
        TokenUsage u = TokenUsage.reported(1000, 1000, null, null, null, null).withProviderCostUsd(d("0.5"));
        CostResult r = calc(GEM).cost(AiProviderType.GEMINI, "gem", AiCapability.TEXT, true, u, NOW);
        assertEquals(Status.PROVIDER_REPORTED, r.status());
        assertEquals(0, d("0.5").compareTo(r.costUsd()));
        assertEquals(0, d("0.5").compareTo(r.providerCostUsd()));
        assertNotNull(r.calculatedCostUsd());
    }

    @Test
    void providerReportedCostWorksEvenWithoutAPriceEntry() {
        TokenUsage u = TokenUsage.reported(10, 10, null, null, null, null).withProviderCostUsd(d("0.0001"));
        CostResult r = calc().cost(AiProviderType.OPENROUTER, "x/y", AiCapability.TEXT, true, u, NOW);
        assertEquals(Status.PROVIDER_REPORTED, r.status());
        assertNull(r.calculatedCostUsd());
    }

    @Test
    void unknownModelPriceIsUnknownNeverZero() {
        TokenUsage u = TokenUsage.reported(1000, 1000, null, null, null, null);
        CostResult r = calc(GEM).cost(AiProviderType.GROQ, "llama-3.1-8b-instant", AiCapability.TEXT, true, u, NOW);
        assertEquals(Status.UNKNOWN, r.status());
        assertNull(r.costUsd());
        assertFalse(r.isKnown());
    }

    @Test
    void anExplicitZeroPriceIsCalculatedZeroNotUnknown() {
        ModelPrice free = price("OPENROUTER", "m:free", "v1", "0", null, null, "0");
        CostResult r = calc(free).cost(AiProviderType.OPENROUTER, "m:free", AiCapability.TEXT, true,
                TokenUsage.reported(5, 5, null, null, null, null), NOW);
        assertEquals(Status.CALCULATED, r.status());
        assertEquals(0, BigDecimal.ZERO.compareTo(r.costUsd()));
    }

    @Test
    void successWithoutUsageIsUnknownAndEstimatesAreNeverPromotedToCost() {
        assertEquals(Status.UNKNOWN, calc(GEM).cost(AiProviderType.GEMINI, "gem", AiCapability.TEXT, true, TokenUsage.UNKNOWN, NOW).status());
        assertEquals(Status.UNKNOWN, calc(GEM).cost(AiProviderType.GEMINI, "gem", AiCapability.TEXT, true, TokenUsage.estimated(100, 50), NOW).status());
    }

    @Test
    void failedAttemptWithoutUsageIsNoUsageButWithBillableUsageIsCosted() {
        assertEquals(Status.NO_USAGE, calc(GEM).cost(AiProviderType.GEMINI, "gem", AiCapability.TEXT, false, TokenUsage.UNKNOWN, NOW).status());
        // e.g. a blocked/empty 2xx answer: the provider reported tokens, so it is billable
        CostResult blocked = calc(GEM).cost(AiProviderType.GEMINI, "gem", AiCapability.TEXT, false,
                TokenUsage.reported(1000, 0, null, null, null, null), NOW);
        assertEquals(Status.CALCULATED, blocked.status());
        assertEquals(0, d("0.0003").compareTo(blocked.costUsd()));
    }

    @Test
    void resolvedModelIsPricedFirstThenTheRequestedModel() {
        ModelPrice resolved = price("OPENROUTER", "served/model", "v1", "2", null, null, "2");
        ModelPrice requested = price("OPENROUTER", "asked/model", "v1", "1", null, null, "1");
        TokenUsage u = TokenUsage.reported(1_000_000, 0, null, null, null, "served/model");
        AiCostCalculator c = calc(resolved, requested);
        assertEquals(0, d("2").compareTo(c.cost(AiProviderType.OPENROUTER, "asked/model", AiCapability.TEXT, true, u, NOW).costUsd()));
        TokenUsage noResolved = TokenUsage.reported(1_000_000, 0, null, null, null, null);
        assertEquals(0, d("1").compareTo(c.cost(AiProviderType.OPENROUTER, "asked/model", AiCapability.TEXT, true, noResolved, NOW).costUsd()));
    }

    @Test
    void nonUsdPriceRowsAreIgnoredNoFxIsApplied() {
        ModelPrice egp = new ModelPrice("GEMINI", "gem", "v1", d("1"), null, null, d("1"), "EGP", PAST, null, "s", null, true);
        CostResult r = calc(egp).cost(AiProviderType.GEMINI, "gem", AiCapability.TEXT, true,
                TokenUsage.reported(10, 10, null, null, null, null), NOW);
        assertEquals(Status.UNKNOWN, r.status());
    }

    @Test
    void costIsProviderInferenceOnlyNoFeeIsAdded() {
        TokenUsage u = TokenUsage.reported(1_000_000, 0, null, null, null, null);
        CostResult r = calc(price("GEMINI", "gem", "v1", "1.00", null, null, "1.00")).cost(AiProviderType.GEMINI, "gem", AiCapability.TEXT, true, u, NOW);
        assertEquals(0, d("1").compareTo(r.costUsd())); // exactly tokens x rate: no fee/tax/FX term
    }
}
