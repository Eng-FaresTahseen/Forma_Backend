package com.ft.forma.ai.spend;

import com.ft.forma.ai.AiProviderType;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Budget configuration (3B-3). Amounts are USD (the 3B-2 cost currency). A blank ceiling is "not
 * configured"; an unparsable or negative ceiling is treated as 0 (blocks paid spend) so that a typo can
 * never mean "unlimited".
 *
 * @param mode ENFORCE (production default): both OVERALL ceilings are required, otherwise every paid
 *             attempt is denied (fail closed). DEV_UNLIMITED: missing ceilings mean "no limit" but spend is still
 *             tracked and the startup log says so loudly.
 */
public record SpendSettings(
        Mode mode,
        ZoneId zone,
        BigDecimal overallDaily,
        BigDecimal overallMonthly,
        Map<AiProviderType, BigDecimal> providerDaily,
        Map<AiProviderType, BigDecimal> providerMonthly,
        List<Integer> warnPercents,
        UnknownPricePolicy unknownPolicy,
        BigDecimal unknownReserveUsd,
        double charsPerToken,
        int tokensPerImage,
        int tokensPerMessage,
        Duration reservationTtl,
        ExpiredNoEvent expiredNoEvent,
        BigDecimal freePlanMaxAttemptUsd,
        boolean freePaidFallbackAfterThrottle,
        int reapBatch
) {
    public enum Mode { ENFORCE, DEV_UNLIMITED }

    /** What to do with a paid model that has no price version. */
    public enum UnknownPricePolicy { FAIL_CLOSED, RESERVE_FLAT }

    /** An expired reservation whose attempt left no usage event: assume it was spent, or give it back. */
    public enum ExpiredNoEvent { ASSUME_SPENT, RELEASE }

    public SpendSettings {
        providerDaily = providerDaily == null ? Map.of() : Map.copyOf(providerDaily);
        providerMonthly = providerMonthly == null ? Map.of() : Map.copyOf(providerMonthly);
        warnPercents = normalizeWarn(warnPercents);
        if (charsPerToken <= 0) charsPerToken = 2.0;
        if (reservationTtl == null || reservationTtl.isNegative() || reservationTtl.isZero()) reservationTtl = Duration.ofMinutes(2);
        if (reapBatch < 1) reapBatch = 20;
    }

    /** Ceiling for a scope, empty = none configured. {@code provider == null} is the OVERALL scope. */
    public Optional<BigDecimal> ceiling(AiProviderType provider, PeriodType type) {
        BigDecimal v;
        if (provider == null) v = type == PeriodType.DAILY ? overallDaily : overallMonthly;
        else v = (type == PeriodType.DAILY ? providerDaily : providerMonthly).get(provider);
        return Optional.ofNullable(v);
    }

    /** True when ENFORCE mode lacks a required overall ceiling. */
    public boolean overallMissing() {
        return mode == Mode.ENFORCE && (overallDaily == null || overallMonthly == null);
    }

    // ---------------------------------------------------------------- parsing helpers

    public static BigDecimal parseUsd(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            BigDecimal v = new BigDecimal(raw.trim());
            return v.signum() < 0 ? BigDecimal.ZERO : v;
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO; // a typo must never become "unlimited"
        }
    }

    public static List<Integer> parsePercents(String raw) {
        List<Integer> out = new ArrayList<>();
        if (raw != null) {
            for (String part : raw.split("[,;\\s]+")) {
                if (part.isBlank()) continue;
                try {
                    out.add(Integer.parseInt(part.trim()));
                } catch (NumberFormatException ignored) {
                    // a bad entry is ignored; defaults apply when nothing valid remains
                }
            }
        }
        return out;
    }

    private static List<Integer> normalizeWarn(List<Integer> in) {
        List<Integer> out = new ArrayList<>();
        if (in != null) {
            for (Integer p : in) if (p != null && p >= 1 && p <= 99 && !out.contains(p)) out.add(p);
        }
        if (out.isEmpty()) out.addAll(List.of(70, 85, 95));
        out.sort(Integer::compare);
        return List.copyOf(out);
    }

    public static Mode parseMode(String raw) {
        if (raw != null && raw.trim().toUpperCase(Locale.ROOT).equals("DEV_UNLIMITED")) return Mode.DEV_UNLIMITED;
        return Mode.ENFORCE; // anything else, including a typo, is the safe mode
    }

    public static UnknownPricePolicy parseUnknown(String raw) {
        if (raw != null && raw.trim().toUpperCase(Locale.ROOT).equals("RESERVE_FLAT")) return UnknownPricePolicy.RESERVE_FLAT;
        return UnknownPricePolicy.FAIL_CLOSED;
    }

    public static ExpiredNoEvent parseExpired(String raw) {
        if (raw != null && raw.trim().toUpperCase(Locale.ROOT).equals("RELEASE")) return ExpiredNoEvent.RELEASE;
        return ExpiredNoEvent.ASSUME_SPENT;
    }

    /** Test/dev convenience. */
    public static SpendSettings of(Mode mode, String overallDaily, String overallMonthly) {
        return new SpendSettings(mode, ZoneId.of("UTC"), parseUsd(overallDaily), parseUsd(overallMonthly),
                new EnumMap<>(AiProviderType.class), new EnumMap<>(AiProviderType.class), List.of(70, 85, 95),
                UnknownPricePolicy.FAIL_CLOSED, BigDecimal.ZERO, 2.0, 2000, 16, Duration.ofMinutes(2),
                ExpiredNoEvent.ASSUME_SPENT, new BigDecimal("0.05"), false, 20);
    }
}
