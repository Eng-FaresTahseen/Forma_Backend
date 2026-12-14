package com.ft.forma.ai.cost;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * One immutable price version of a provider model, in USD per 1,000,000 tokens.
 * To change a price: close the old version (effectiveTo) and insert a NEW version. Never edit
 * rates in place; past events keep their own rate snapshot anyway.
 *
 * @param cachedInputPer1m  null = no cache discount: cached tokens are billed as ordinary input
 * @param visionInputPer1m  null = images are billed inside the ordinary input rate
 */
public record ModelPrice(
        String provider,
        String model,
        String version,
        BigDecimal inputPer1m,
        BigDecimal cachedInputPer1m,
        BigDecimal visionInputPer1m,
        BigDecimal outputPer1m,
        String currency,
        Instant effectiveFrom,
        Instant effectiveTo,
        String sourceUrl,
        LocalDate verifiedOn,
        boolean enabled
) {
    public boolean activeAt(Instant at) {
        return enabled && !at.isBefore(effectiveFrom) && (effectiveTo == null || at.isBefore(effectiveTo));
    }
}
