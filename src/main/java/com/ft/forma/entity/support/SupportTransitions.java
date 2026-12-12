package com.ft.forma.entity.support;

import static com.ft.forma.entity.support.SupportTicketStatus.*;

/**
 * The single status policy (Milestone 2C-4A). Pure function; the services call it while holding the ticket row lock.
 *
 * <pre>
 * ADMIN: OPEN->IN_PROGRESS, OPEN->RESOLVED, IN_PROGRESS->RESOLVED, RESOLVED->IN_PROGRESS (reopen), any active->CLOSED
 * USER : any active->CLOSED (own ticket only; ownership is checked by the service)
 * CLOSED is terminal for everyone; a transition to the same status is refused.
 * </pre>
 */
public final class SupportTransitions {
    private SupportTransitions() {}

    public static boolean allowed(SupportAuthorSide actor, SupportTicketStatus from, SupportTicketStatus to) {
        if (actor == null || from == null || to == null) return false;
        if (from == CLOSED || from == to) return false;
        if (to == CLOSED) return true; // user (own ticket) or admin
        if (actor != SupportAuthorSide.ADMIN) return false; // only ADMIN moves a ticket to IN_PROGRESS / RESOLVED
        return (from == OPEN && (to == IN_PROGRESS || to == RESOLVED))
                || (from == IN_PROGRESS && to == RESOLVED)
                || (from == RESOLVED && to == IN_PROGRESS);
    }
}
