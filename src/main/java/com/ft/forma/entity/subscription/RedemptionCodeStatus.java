package com.ft.forma.entity.subscription;

/**
 * Persisted lifecycle of a Forma Pro redemption code. EXPIRED is NOT stored: it is derived in the API
 * from {@code redeemBefore} for a code that is still ACTIVE (see {@link RedemptionCode#displayStatus}).
 */
public enum RedemptionCodeStatus { ACTIVE, REDEEMED, REVOKED }
