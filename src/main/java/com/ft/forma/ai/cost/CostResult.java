package com.ft.forma.ai.cost;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Cost of ONE provider attempt (provider inference spend only: no payment/store fees, taxes, FX,
 * hosting or support - those are deliberately not part of this number).
 *
 * @param costUsd           authoritative figure: provider-reported if present, else calculated; null when unknown
 * @param providerCostUsd   what the provider itself reported as billed (null if none)
 * @param calculatedCostUsd derived from the price version (null if no price or no usable usage)
 * @param billed*           token counts used in the calculation (uncached input / cached input / output)
 * @param rate*             snapshot of the USD-per-1M rates applied (null if no price version)
 */
public record CostResult(
        Status status,
        BigDecimal costUsd,
        BigDecimal providerCostUsd,
        BigDecimal calculatedCostUsd,
        String priceVersion,
        BigDecimal rateInputPer1m,
        BigDecimal rateCachedInputPer1m,
        BigDecimal rateOutputPer1m,
        Integer billedInputTokens,
        Integer billedCachedTokens,
        Integer billedOutputTokens,
        Instant costedAt
) {
    public enum Status {
        /** Cost taken from the provider's own billed-cost field. */
        PROVIDER_REPORTED,
        /** Cost computed from actual tokens and a price version. */
        CALCULATED,
        /** Billable (or possibly billable) attempt whose cost cannot be established: no price, no usage, or only estimated usage. Never treat as zero. */
        UNKNOWN,
        /** Failed attempt for which the provider reported no usage; presumed unbilled (unverified). */
        NO_USAGE
    }

    public boolean isKnown() { return costUsd != null; }
}
