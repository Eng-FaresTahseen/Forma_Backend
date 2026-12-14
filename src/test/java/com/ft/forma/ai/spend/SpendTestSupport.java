package com.ft.forma.ai.spend;

import com.ft.forma.ai.AiCapability;
import com.ft.forma.ai.AiMessage;
import com.ft.forma.ai.AiProviderType;
import com.ft.forma.ai.AiRequest;
import com.ft.forma.ai.cost.ModelPrice;
import com.ft.forma.ai.cost.PricingCatalogue;
import com.ft.forma.entity.identity.UserPlan;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Shared fixtures for the 3B-3 tests. Prices are chosen so exposures are exact round numbers. */
public final class SpendTestSupport {

    private SpendTestSupport() {}

    public static final Instant T0 = Instant.parse("2026-12-13T10:00:00Z");
    public static final ZoneId UTC = ZoneId.of("UTC");

    /** A mutable catalogue: output 1000 USD per 1M tokens, input free, so a 10-token cap = exactly 0.01 USD. */
    public static final class Catalogue implements PricingCatalogue {
        private final Map<String, ModelPrice> prices = new HashMap<>();
        public Catalogue price(AiProviderType p, String model, String in, String out) {
            prices.put(p.name() + ":" + model, new ModelPrice(p.name(), model, "v1", new BigDecimal(in), null, null,
                    new BigDecimal(out), "USD", Instant.parse("2026-01-01T00:00:00Z"), null, "test", LocalDate.of(2026, 12, 13), true));
            return this;
        }
        @Override public Optional<ModelPrice> find(String provider, String model, Instant at) {
            return Optional.ofNullable(prices.get(provider + ":" + model));
        }
    }

    public static Catalogue catalogue() {
        return new Catalogue()
                .price(AiProviderType.GEMINI, "paid", "0", "1000")
                .price(AiProviderType.GROQ, "paid", "0", "1000")
                .price(AiProviderType.OPENROUTER, "free", "0", "0");
    }

    /** Request whose maximum exposure on a "paid" model is exactly outputTokens x 0.001 USD. */
    public static AiRequest request(int outputTokens) {
        return new AiRequest("s", List.of(AiMessage.user("hi")), outputTokens, "", AiCapability.TEXT);
    }

    public static SpendSettings settings(String overallDaily, String overallMonthly) {
        return SpendSettings.of(SpendSettings.Mode.ENFORCE, overallDaily, overallMonthly);
    }

    /** Copy with overrides through a builder-ish helper. */
    public static SpendSettings with(SpendSettings s, ZoneId zone, Map<AiProviderType, BigDecimal> providerDaily,
                                     SpendSettings.UnknownPricePolicy unknown, BigDecimal flat, boolean freeFallback,
                                     SpendSettings.ExpiredNoEvent expired) {
        return new SpendSettings(s.mode(), zone, s.overallDaily(), s.overallMonthly(), providerDaily, s.providerMonthly(),
                s.warnPercents(), unknown, flat, s.charsPerToken(), s.tokensPerImage(), s.tokensPerMessage(), s.reservationTtl(),
                expired, s.freePlanMaxAttemptUsd(), freeFallback, s.reapBatch());
    }

    public static Map<AiProviderType, BigDecimal> providerCeiling(AiProviderType p, String usd) {
        Map<AiProviderType, BigDecimal> m = new EnumMap<>(AiProviderType.class);
        m.put(p, new BigDecimal(usd));
        return m;
    }

    public static SpendGuard.AdmitCommand admit(AiProviderType p, String model, int outTokens, UserPlan plan, int seq, Instant at) {
        return new SpendGuard.AdmitCommand(UUID.randomUUID(), seq, plan, p, model, request(outTokens), false, at);
    }

    public static Duration ttl() { return Duration.ofMinutes(2); }
}
