package com.ft.forma.entity.support;

/** OPEN -> IN_PROGRESS <-> RESOLVED -> CLOSED (terminal). Rules: {@link SupportTransitions}. */
public enum SupportTicketStatus {
    OPEN,
    IN_PROGRESS,
    RESOLVED,
    CLOSED;

    /** "Active" = not CLOSED. Active tickets count toward the per-user cap and can be answered. */
    public boolean isActive() {
        return this != CLOSED;
    }
}
