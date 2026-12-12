package com.ft.forma.support;

import com.ft.forma.entity.support.SupportCategory;
import com.ft.forma.entity.support.SupportTicket;
import com.ft.forma.entity.support.SupportTicketStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Per-side unread / awaiting-admin definitions (the SQL in SupportQueryRepository must say the same). */
class SupportReadTrackingTest {

    private static final Instant T0 = Instant.parse("2026-12-12T10:00:00Z");

    private static SupportTicket newTicket() {
        SupportTicket t = new SupportTicket(UUID.randomUUID(), "Subject", SupportCategory.OTHER, T0);
        t.recordUserMessage(T0); // the first message
        return t;
    }

    @Test
    void newTicketIsUnreadByAdminAndAwaitingButNotUnreadForTheAuthor() {
        SupportTicket t = newTicket();
        assertTrue(t.hasUnreadForAdmin());
        assertTrue(t.isAwaitingAdminResponse());
        assertFalse(t.hasUnreadForUser());
    }

    @Test
    void adminReplyMakesItUnreadForTheUserAndNoLongerAwaiting() {
        SupportTicket t = newTicket();
        t.recordAdminMessage(T0.plusSeconds(60));
        assertTrue(t.hasUnreadForUser());
        assertFalse(t.isAwaitingAdminResponse());
        assertFalse(t.hasUnreadForAdmin()); // the replying side has read the thread
    }

    @Test
    void userMarkReadClearsOnlyTheUserSide() {
        SupportTicket t = newTicket();
        t.recordAdminMessage(T0.plusSeconds(60));
        t.markReadByUser(T0.plusSeconds(120));
        assertFalse(t.hasUnreadForUser());
        t.recordUserMessage(T0.plusSeconds(180));
        assertTrue(t.isAwaitingAdminResponse());
        assertTrue(t.hasUnreadForAdmin());
        assertFalse(t.hasUnreadForUser()); // own message counts as read
    }

    @Test
    void adminMarkReadClearsTheAdminSideOnly() {
        SupportTicket t = newTicket();
        t.markReadByAdmin(T0.plusSeconds(10));
        assertFalse(t.hasUnreadForAdmin());
        assertTrue(t.isAwaitingAdminResponse()); // read is not answered
    }

    @Test
    void readMarkerIsNeverOlderThanTheNewestMessageOfTheOtherSide() {
        SupportTicket t = newTicket();
        t.recordAdminMessage(T0.plusSeconds(100));
        t.markReadByUser(T0.plusSeconds(50)); // a clock that is behind the admin's instance
        assertFalse(t.hasUnreadForUser());
    }

    @Test
    void readMarkersDoNotMoveTheListOrder() {
        SupportTicket t = newTicket();
        Instant before = t.getLastActivityAt();
        t.markReadByAdmin(T0.plusSeconds(500));
        t.markReadByUser(T0.plusSeconds(600));
        assertEquals(before, t.getLastActivityAt());
    }

    @Test
    void closedTicketIsNeverAwaitingAdminResponse() {
        SupportTicket t = newTicket();
        t.changeStatus(SupportTicketStatus.CLOSED, T0.plusSeconds(5));
        assertFalse(t.isAwaitingAdminResponse());
        assertNotNull(t.getClosedAt());
    }

    @Test
    void reopeningResolvedClearsNothingAboutReadState() {
        SupportTicket t = newTicket();
        t.recordAdminMessage(T0.plusSeconds(10));
        t.changeStatus(SupportTicketStatus.RESOLVED, T0.plusSeconds(20));
        t.changeStatus(SupportTicketStatus.IN_PROGRESS, T0.plusSeconds(30));
        assertNull(t.getClosedAt());
        assertTrue(t.hasUnreadForUser());
    }

    @Test
    void statusChangeAndAssignmentMoveActivityButNotMessageTimestamps() {
        SupportTicket t = newTicket();
        t.changeStatus(SupportTicketStatus.IN_PROGRESS, T0.plusSeconds(40));
        t.assignTo(UUID.randomUUID(), T0.plusSeconds(50));
        assertEquals(T0.plusSeconds(50), t.getLastActivityAt());
        assertEquals(T0, t.getLastUserMessageAt());
        assertNull(t.getLastAdminMessageAt());
    }
}
