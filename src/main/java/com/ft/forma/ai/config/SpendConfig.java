package com.ft.forma.ai.config;

import com.ft.forma.ai.AiProviderType;
import com.ft.forma.ai.cost.PricingCatalogue;
import com.ft.forma.ai.spend.DefaultSpendGuard;
import com.ft.forma.ai.spend.PostgresSpendStore;
import com.ft.forma.ai.spend.SpendGuard;
import com.ft.forma.ai.spend.SpendSettings;
import com.ft.forma.ai.spend.SpendStore;
import com.ft.forma.ai.spend.UsageLookup;
import com.ft.forma.repository.common.AiUsageEventRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * Wires the shared spend guard (3B-3). Settings: application.properties prefix ai.budget.* (environment
 * names in docs/AI_SPEND_PROTECTION_3B3.md). Nothing here contains a secret.
 */
@Configuration
public class SpendConfig {

    private static final Logger log = LoggerFactory.getLogger(SpendConfig.class);

    @Bean
    public SpendSettings spendSettings(
            @Value("${ai.budget.mode:ENFORCE}") String mode,
            @Value("${ai.budget.timezone:UTC}") String timezone,
            @Value("${ai.budget.daily-usd:}") String overallDaily,
            @Value("${ai.budget.monthly-usd:}") String overallMonthly,
            @Value("${ai.budget.provider.groq.daily-usd:}") String groqDaily,
            @Value("${ai.budget.provider.groq.monthly-usd:}") String groqMonthly,
            @Value("${ai.budget.provider.openrouter.daily-usd:}") String openRouterDaily,
            @Value("${ai.budget.provider.openrouter.monthly-usd:}") String openRouterMonthly,
            @Value("${ai.budget.provider.gemini.daily-usd:}") String geminiDaily,
            @Value("${ai.budget.provider.gemini.monthly-usd:}") String geminiMonthly,
            @Value("${ai.budget.warn-percents:70,85,95}") String warnPercents,
            @Value("${ai.budget.unknown-price-policy:FAIL_CLOSED}") String unknownPolicy,
            @Value("${ai.budget.unknown-price-reserve-usd:}") String unknownReserve,
            @Value("${ai.budget.chars-per-token:2.0}") double charsPerToken,
            @Value("${ai.budget.image-tokens:2000}") int tokensPerImage,
            @Value("${ai.budget.message-tokens:16}") int tokensPerMessage,
            @Value("${ai.budget.reservation-ttl-seconds:120}") long ttlSeconds,
            @Value("${ai.budget.expired-no-event:ASSUME_SPENT}") String expiredNoEvent,
            @Value("${ai.budget.free-plan-max-attempt-usd:0.05}") String freeMaxAttempt,
            @Value("${ai.budget.free-paid-fallback-after-throttle:false}") boolean freePaidFallback,
            @Value("${ai.budget.reap-batch:20}") int reapBatch,
            @Value("${ai.total-budget-seconds:55}") long routerBudgetSeconds,
            @Value("${ai.attempt-timeout-seconds:20}") long attemptTimeoutSeconds
    ) {
        ZoneId zone;
        try {
            zone = ZoneId.of(timezone.trim());
        } catch (RuntimeException e) {
            log.warn("AI budget: unknown time zone '{}', using UTC.", timezone);
            zone = ZoneId.of("UTC");
        }
        Map<AiProviderType, BigDecimal> daily = new EnumMap<>(AiProviderType.class);
        Map<AiProviderType, BigDecimal> monthly = new EnumMap<>(AiProviderType.class);
        put(daily, AiProviderType.GROQ, groqDaily);
        put(monthly, AiProviderType.GROQ, groqMonthly);
        put(daily, AiProviderType.OPENROUTER, openRouterDaily);
        put(monthly, AiProviderType.OPENROUTER, openRouterMonthly);
        put(daily, AiProviderType.GEMINI, geminiDaily);
        put(monthly, AiProviderType.GEMINI, geminiMonthly);

        // A reservation must outlive the longest possible logical call, or recovery could close a live one.
        long minTtl = Math.max(5, routerBudgetSeconds) + Math.max(1, attemptTimeoutSeconds) + 15;
        BigDecimal freeCap = SpendSettings.parseUsd(freeMaxAttempt);

        SpendSettings s = new SpendSettings(SpendSettings.parseMode(mode), zone,
                SpendSettings.parseUsd(overallDaily), SpendSettings.parseUsd(overallMonthly), daily, monthly,
                SpendSettings.parsePercents(warnPercents), SpendSettings.parseUnknown(unknownPolicy),
                SpendSettings.parseUsd(unknownReserve), charsPerToken, Math.max(0, tokensPerImage), Math.max(0, tokensPerMessage),
                Duration.ofSeconds(Math.max(ttlSeconds, minTtl)), SpendSettings.parseExpired(expiredNoEvent),
                freeCap, freePaidFallback, reapBatch);
        logSummary(s);
        return s;
    }

    @Bean
    public SpendStore spendStore(NamedParameterJdbcTemplate jdbc, PlatformTransactionManager txManager) {
        return new PostgresSpendStore(jdbc, txManager);
    }

    @Bean
    public SpendGuard spendGuard(SpendStore store, PricingCatalogue catalogue, SpendSettings settings,
                                 AiUsageEventRepository events) {
        UsageLookup lookup = (op, seq) -> {
            var rows = events.costOfAttempt(op, seq);
            if (rows.isEmpty()) return Optional.empty();
            Object[] r = rows.get(0);
            return Optional.of(new UsageLookup.RecordedCost((String) r[0], (BigDecimal) r[1]));
        };
        return new DefaultSpendGuard(store, catalogue, settings, lookup);
    }

    private static void put(Map<AiProviderType, BigDecimal> m, AiProviderType p, String raw) {
        BigDecimal v = SpendSettings.parseUsd(raw);
        if (v != null) m.put(p, v);
    }

    private static void logSummary(SpendSettings s) {
        if (s.mode() == SpendSettings.Mode.DEV_UNLIMITED) {
            log.warn("AI budget: mode DEV_UNLIMITED. Missing ceilings mean NO LIMIT. Never use this mode in production.");
        } else if (s.overallMissing()) {
            log.warn("AI budget: mode ENFORCE but the overall daily/monthly ceiling is missing (AI_BUDGET_DAILY_USD / AI_BUDGET_MONTHLY_USD). "
                    + "Every PAID provider attempt will be denied until both are set. Zero-priced routes are not affected.");
        }
        log.info("AI budget: mode={} tz={} overallDailyUsd={} overallMonthlyUsd={} providerDaily={} providerMonthly={} warn={}% unknownPrice={}",
                s.mode(), s.zone(), s.overallDaily(), s.overallMonthly(), s.providerDaily(), s.providerMonthly(),
                s.warnPercents(), s.unknownPolicy());
    }
}
