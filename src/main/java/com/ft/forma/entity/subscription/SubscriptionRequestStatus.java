package com.ft.forma.entity.subscription;

/** Lifecycle of a manual Forma Pro request. PENDING is the only state that can change. */
public enum SubscriptionRequestStatus {
    PENDING, APPROVED, REJECTED, CANCELLED
}
