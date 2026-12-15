package com.ft.forma.entity.identity;

/**
 * Which entitlement tier a user is on right now. Customer names: FREE = Forma Free, PRO = Forma Pro
 * (formerly the internal identifier PREMIUM), MAX = Forma Max (internal top tier, assigned by administrators only;
 * it is not purchasable and not shown publicly). Limits per plan live in application.properties (coach.*) and in the
 * plan_ai_entitlement table. Code asks {@link #isPaid()} instead of comparing against a particular paid tier.
 */
public enum UserPlan {
    FREE,
    PRO,
    MAX;

    /** True for every tier above FREE (PRO and MAX): paid routing, paid queue priority, no free-plan spend policy. */
    public boolean isPaid() {
        return this != FREE;
    }
}
