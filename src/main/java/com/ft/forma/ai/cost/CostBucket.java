package com.ft.forma.ai.cost;

import java.math.BigDecimal;

/**
 * One aggregate row. {@code knownCostUsd} = providerReported + calculated. Attempts whose cost is
 * UNKNOWN are counted separately and are NOT part of the USD total: the total is a floor, not an
 * estimate. Provider inference spend only (no fees, taxes, FX, hosting). Admin/internal use.
 */
public record CostBucket(
        String key,
        long attempts,
        BigDecimal providerReportedUsd,
        BigDecimal calculatedUsd,
        long unknownCostAttempts,
        long noUsageAttempts,
        long actualInputTokens,
        long actualOutputTokens
) {
    public BigDecimal knownCostUsd() { return providerReportedUsd.add(calculatedUsd); }

    public static CostBucket fromRow(Object[] r) {
        return new CostBucket(String.valueOf(r[0]), lng(r[1]), dec(r[2]), dec(r[3]), lng(r[4]), lng(r[5]), lng(r[6]), lng(r[7]));
    }

    private static long lng(Object o) { return o == null ? 0 : ((Number) o).longValue(); }
    private static BigDecimal dec(Object o) {
        if (o == null) return BigDecimal.ZERO;
        return o instanceof BigDecimal b ? b : new BigDecimal(o.toString());
    }
}
