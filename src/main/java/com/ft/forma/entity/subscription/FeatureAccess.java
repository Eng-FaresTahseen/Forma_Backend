package com.ft.forma.entity.subscription;

/**
 * Access level of one AI feature for a plan (Milestone 3C-2A). Nothing enforces it yet.
 * DISABLED: no access. LIMITED: only inside the feature's existing quota. ENABLED: permitted; existing quotas and the
 * monthly allowances still apply, so ENABLED never means unlimited.
 */
public enum FeatureAccess {
    DISABLED, LIMITED, ENABLED;

    public boolean isAllowed() {
        return this != DISABLED;
    }
}
