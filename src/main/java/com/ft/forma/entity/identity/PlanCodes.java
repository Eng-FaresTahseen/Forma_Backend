package com.ft.forma.entity.identity;

import java.util.Locale;

/**
 * Stable plan codes and the single place that understands the legacy {@code PREMIUM} spelling
 * (renamed to {@code PRO} in Milestone 3C-1). Stored values written before migration 013 may still say
 * PREMIUM, so every reader goes through this class instead of comparing strings.
 */
public final class PlanCodes {
    public static final String FREE = "FREE";
    public static final String PRO = "PRO";
    public static final String MAX = "MAX";
    /** Old internal identifier of Forma Pro. Accepted on input and in stored rows; never written. */
    public static final String LEGACY_PREMIUM = "PREMIUM";

    private PlanCodes() {}

    /** Upper-cased code with the legacy alias mapped to PRO; null for null/blank. */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String code = raw.trim().toUpperCase(Locale.ROOT);
        return LEGACY_PREMIUM.equals(code) ? PRO : code;
    }

    /** True for a stored PRO or legacy PREMIUM value. */
    public static boolean isPro(String stored) {
        return PRO.equals(normalize(stored));
    }

    /** True for a stored MAX value. */
    public static boolean isMax(String stored) {
        return MAX.equals(normalize(stored));
    }

    /** True for a stored plan above FREE (PRO, legacy PREMIUM or MAX), whether or not it has expired. */
    public static boolean isPaidTier(String stored) {
        return toUserPlan(stored).isPaid();
    }

    /**
     * Entitlement tier for a stored plan code: PRO (and legacy PREMIUM) -> PRO, MAX -> MAX. Anything else, including
     * an unknown value, fails safe to FREE.
     */
    public static UserPlan toUserPlan(String stored) {
        String code = normalize(stored);
        if (PRO.equals(code)) return UserPlan.PRO;
        if (MAX.equals(code)) return UserPlan.MAX;
        return UserPlan.FREE;
    }
}
