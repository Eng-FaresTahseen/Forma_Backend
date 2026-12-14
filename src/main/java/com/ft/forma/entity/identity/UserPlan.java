package com.ft.forma.entity.identity;

/**
 * Which entitlement tier a user is on right now. Customer names: FREE = Forma Free, PRO = Forma Pro
 * (formerly the internal identifier PREMIUM). MAX (Forma Max) exists only in the plan catalogue and is
 * reserved: it is deliberately NOT an enum value until 3C defines its entitlements, so no code path can
 * accidentally grant or branch on it. Limits per plan live in application.properties (coach.*).
 */
public enum UserPlan {
    FREE,
    PRO
}
