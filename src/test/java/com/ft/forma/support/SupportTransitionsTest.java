package com.ft.forma.support;

import com.ft.forma.entity.support.SupportAuthorSide;
import com.ft.forma.entity.support.SupportTicketStatus;
import com.ft.forma.entity.support.SupportTransitions;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static com.ft.forma.entity.support.SupportAuthorSide.ADMIN;
import static com.ft.forma.entity.support.SupportAuthorSide.USER;
import static com.ft.forma.entity.support.SupportTicketStatus.*;
import static org.junit.jupiter.api.Assertions.*;

/** The status table of docs/SUPPORT_API.md, checked exhaustively (every actor x from x to). */
class SupportTransitionsTest {

    private record T(SupportAuthorSide actor, SupportTicketStatus from, SupportTicketStatus to) {}

    private static final Set<T> ALLOWED = Set.of(
            new T(ADMIN, OPEN, IN_PROGRESS), new T(ADMIN, OPEN, RESOLVED), new T(ADMIN, IN_PROGRESS, RESOLVED),
            new T(ADMIN, RESOLVED, IN_PROGRESS),
            new T(ADMIN, OPEN, CLOSED), new T(ADMIN, IN_PROGRESS, CLOSED), new T(ADMIN, RESOLVED, CLOSED),
            new T(USER, OPEN, CLOSED), new T(USER, IN_PROGRESS, CLOSED), new T(USER, RESOLVED, CLOSED));

    @Test
    void everyCombinationMatchesTheDocumentedTable() {
        for (SupportAuthorSide actor : SupportAuthorSide.values()) {
            for (SupportTicketStatus from : SupportTicketStatus.values()) {
                for (SupportTicketStatus to : SupportTicketStatus.values()) {
                    assertEquals(ALLOWED.contains(new T(actor, from, to)),
                            SupportTransitions.allowed(actor, from, to), actor + " " + from + "->" + to);
                }
            }
        }
    }

    @Test
    void closedIsTerminalForEveryone() {
        for (SupportAuthorSide actor : SupportAuthorSide.values()) {
            for (SupportTicketStatus to : SupportTicketStatus.values()) {
                assertFalse(SupportTransitions.allowed(actor, CLOSED, to));
            }
        }
    }

    @Test
    void aUserCanNeverMoveATicketToInProgressOrResolved() {
        for (SupportTicketStatus from : SupportTicketStatus.values()) {
            assertFalse(SupportTransitions.allowed(USER, from, IN_PROGRESS));
            assertFalse(SupportTransitions.allowed(USER, from, RESOLVED));
            assertFalse(SupportTransitions.allowed(USER, from, OPEN));
        }
    }

    @Test
    void nullInputsAreRefused() {
        assertFalse(SupportTransitions.allowed(null, OPEN, CLOSED));
        assertFalse(SupportTransitions.allowed(USER, null, CLOSED));
        assertFalse(SupportTransitions.allowed(USER, OPEN, null));
    }
}
