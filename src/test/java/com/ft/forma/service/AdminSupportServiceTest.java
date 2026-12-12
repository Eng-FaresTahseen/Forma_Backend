package com.ft.forma.service;

import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.dto.SupportDtos.*;
import com.ft.forma.entity.support.*;
import com.ft.forma.repository.admin.AdminQueryRepository;
import com.ft.forma.repository.admin.AdminQueryRepository.UserRow;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.support.*;
import com.ft.forma.repository.support.SupportQueryRepository.AdminTicketFilter;
import com.ft.forma.repository.support.SupportQueryRepository.IdPage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

/** Admin-side support rules with mocked repositories. */
class AdminSupportServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

    private final UserRepository users = mock(UserRepository.class);
    private final SupportTicketRepository tickets = mock(SupportTicketRepository.class);
    private final SupportMessageRepository messages = mock(SupportMessageRepository.class);
    private final SupportInternalNoteRepository notes = mock(SupportInternalNoteRepository.class);
    private final SupportEventRepository events = mock(SupportEventRepository.class);
    private final SupportQueryRepository queries = mock(SupportQueryRepository.class);
    private final AdminQueryRepository userQueries = mock(AdminQueryRepository.class);
    private final AdminSupportService service = new AdminSupportService(users, tickets, messages, notes, events,
            queries, userQueries, Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID admin = UUID.randomUUID();
    private final UUID otherAdmin = UUID.randomUUID();
    private final UUID normalUser = UUID.randomUUID();
    private final UUID requester = UUID.randomUUID();

    AdminSupportServiceTest() {
        when(users.findRoleNameById(admin)).thenReturn(Optional.of("ADMIN"));
        when(users.findRoleNameById(otherAdmin)).thenReturn(Optional.of("ADMIN"));
        when(users.findRoleNameById(normalUser)).thenReturn(Optional.of("USER"));
        when(messages.save(any())).thenAnswer(inv -> {
            SupportMessage m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
            return m;
        });
        when(notes.save(any())).thenAnswer(inv -> {
            SupportInternalNote n = inv.getArgument(0);
            ReflectionTestUtils.setField(n, "id", UUID.randomUUID());
            return n;
        });
        when(tickets.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userQueries.users(anyCollection())).thenReturn(Map.of(
                requester, new UserRow(requester, "ab12cd34", "Sam", "sam@example.com", "USER", "PREMIUM", null, NOW.minusSeconds(86400)),
                admin, new UserRow(admin, "ef56gh78", "Ada", "ada@example.com", "ADMIN", null, null, NOW.minusSeconds(86400))));
    }

    private SupportTicket ticket(UUID owner, SupportTicketStatus status) {
        SupportTicket t = new SupportTicket(owner, "Subject", SupportCategory.AI_COACH, NOW.minusSeconds(600));
        ReflectionTestUtils.setField(t, "id", UUID.randomUUID());
        t.recordUserMessage(NOW.minusSeconds(600));
        if (status != SupportTicketStatus.OPEN) {
            ReflectionTestUtils.setField(t, "status", status);
            if (status == SupportTicketStatus.CLOSED) ReflectionTestUtils.setField(t, "closedAt", NOW.minusSeconds(100));
        }
        when(tickets.findByIdForUpdate(t.getId())).thenReturn(Optional.of(t));
        when(tickets.findById(t.getId())).thenReturn(Optional.of(t));
        when(tickets.existsById(t.getId())).thenReturn(true);
        return t;
    }

    private static int status(Runnable r) {
        try {
            r.run();
        } catch (ResponseStatusException e) {
            return e.getStatusCode().value();
        }
        return fail("expected a ResponseStatusException");
    }

    // ---------------------------------------------------------------- a non-admin is refused everywhere

    @Test
    void aUserWhoIsNotAdminInTheDatabaseIsRefusedOnEveryOperation() {
        SupportTicket t = ticket(requester, SupportTicketStatus.OPEN);
        UUID id = t.getId();
        List<Runnable> calls = List.of(
                () -> service.list(normalUser, null, null, null, null, null, null, null, null, null, 0, 20),
                () -> service.get(normalUser, id),
                () -> service.messages(normalUser, id, 0, 20),
                () -> service.notes(normalUser, id, 0, 20),
                () -> service.summary(normalUser),
                () -> service.reply(normalUser, id, new SendMessageRequest("hi")),
                () -> service.changeStatus(normalUser, id, new AdminStatusRequest(SupportTicketStatus.RESOLVED)),
                () -> service.assign(normalUser, id, new AssignRequest(admin)),
                () -> service.addNote(normalUser, id, new NoteRequest("secret")),
                () -> service.markRead(normalUser, id));
        for (Runnable c : calls) assertEquals(403, status(c));
        verify(messages, never()).save(any());
        verify(notes, never()).save(any());
        verify(tickets, never()).save(any());
        verifyNoInteractions(queries);
    }

    @Test
    void aDeletedAccountIsRefused() {
        UUID ghost = UUID.randomUUID();
        when(users.findRoleNameById(ghost)).thenReturn(Optional.empty());
        assertEquals(403, status(() -> service.summary(ghost)));
    }

    // ---------------------------------------------------------------- public reply

    @Test
    void anAdminReplyIsAnAdminSideMessageByTheCallerAndMakesTheTicketUnreadForTheUser() {
        SupportTicket t = ticket(requester, SupportTicketStatus.OPEN);
        AdminMessageView v = service.reply(admin, t.getId(), new SendMessageRequest("  Try resting  "));

        assertEquals("ADMIN", v.authorSide());
        assertEquals(admin.toString(), v.authorUserId());
        assertEquals("Try resting", v.body());
        assertTrue(t.hasUnreadForUser());
        assertFalse(t.isAwaitingAdminResponse());
        assertEquals(SupportTicketStatus.OPEN, t.getStatus()); // no silent status change
    }

    @Test
    void aReplyToAClosedTicketIsRefused() {
        SupportTicket t = ticket(requester, SupportTicketStatus.CLOSED);
        assertEquals(409, status(() -> service.reply(admin, t.getId(), new SendMessageRequest("hi"))));
        verify(messages, never()).save(any());
    }

    @Test
    void anAdminCannotHandleTheirOwnTicket() {
        SupportTicket t = ticket(admin, SupportTicketStatus.OPEN);
        assertEquals(403, status(() -> service.reply(admin, t.getId(), new SendMessageRequest("hi"))));
        assertEquals(403, status(() -> service.changeStatus(admin, t.getId(), new AdminStatusRequest(SupportTicketStatus.RESOLVED))));
        assertEquals(403, status(() -> service.assign(admin, t.getId(), new AssignRequest(admin))));
        assertEquals(403, status(() -> service.addNote(admin, t.getId(), new NoteRequest("x"))));
        verify(messages, never()).save(any());
        verify(notes, never()).save(any());
    }

    // ---------------------------------------------------------------- status

    @Test
    void adminStatusChangesFollowTheTableAndAreRecorded() {
        SupportTicket t = ticket(requester, SupportTicketStatus.OPEN);
        assertEquals("IN_PROGRESS", service.changeStatus(admin, t.getId(), new AdminStatusRequest(SupportTicketStatus.IN_PROGRESS)).status());
        assertEquals("RESOLVED", service.changeStatus(admin, t.getId(), new AdminStatusRequest(SupportTicketStatus.RESOLVED)).status());
        assertEquals("IN_PROGRESS", service.changeStatus(admin, t.getId(), new AdminStatusRequest(SupportTicketStatus.IN_PROGRESS)).status());
        assertEquals("CLOSED", service.changeStatus(admin, t.getId(), new AdminStatusRequest(SupportTicketStatus.CLOSED)).status());
        verify(events, times(4)).save(any());
    }

    @Test
    void forbiddenTransitionsAre409AndWriteNothing() {
        SupportTicket inProgress = ticket(requester, SupportTicketStatus.IN_PROGRESS);
        assertEquals(409, status(() -> service.changeStatus(admin, inProgress.getId(), new AdminStatusRequest(SupportTicketStatus.OPEN))));
        assertEquals(409, status(() -> service.changeStatus(admin, inProgress.getId(), new AdminStatusRequest(SupportTicketStatus.IN_PROGRESS))));

        SupportTicket closed = ticket(requester, SupportTicketStatus.CLOSED);
        for (SupportTicketStatus to : SupportTicketStatus.values()) {
            assertEquals(409, status(() -> service.changeStatus(admin, closed.getId(), new AdminStatusRequest(to))));
        }
        verify(events, never()).save(any());
        assertEquals(SupportTicketStatus.CLOSED, closed.getStatus());
    }

    // ---------------------------------------------------------------- assignment

    @Test
    void onlyAnAdministratorCanBeAssigned() {
        SupportTicket t = ticket(requester, SupportTicketStatus.OPEN);
        assertEquals(400, status(() -> service.assign(admin, t.getId(), new AssignRequest(normalUser))));
        assertEquals(400, status(() -> service.assign(admin, t.getId(), new AssignRequest(UUID.randomUUID()))));
        assertNull(t.getAssignedAdminId());
    }

    @Test
    void assignAndUnassignAreRecordedAsEvents() {
        SupportTicket t = ticket(requester, SupportTicketStatus.OPEN);
        AdminTicketView a = service.assign(admin, t.getId(), new AssignRequest(otherAdmin));
        assertEquals(otherAdmin.toString(), a.assignedAdminId());
        service.assign(admin, t.getId(), new AssignRequest(null));
        assertNull(t.getAssignedAdminId());

        ArgumentCaptor<SupportEvent> ev = ArgumentCaptor.forClass(SupportEvent.class);
        verify(events, times(2)).save(ev.capture());
        assertEquals(SupportEventType.ASSIGNED, ev.getAllValues().get(0).getEventType());
        assertEquals(SupportEventType.UNASSIGNED, ev.getAllValues().get(1).getEventType());
        assertEquals(admin, ev.getAllValues().get(0).getActorId());
    }

    @Test
    void assigningTheSameAdminAgainWritesNoEventAndAClosedTicketCannotBeAssigned() {
        SupportTicket t = ticket(requester, SupportTicketStatus.OPEN);
        service.assign(admin, t.getId(), new AssignRequest(otherAdmin));
        service.assign(admin, t.getId(), new AssignRequest(otherAdmin));
        verify(events, times(1)).save(any());

        SupportTicket closed = ticket(requester, SupportTicketStatus.CLOSED);
        assertEquals(409, status(() -> service.assign(admin, closed.getId(), new AssignRequest(otherAdmin))));
    }

    // ---------------------------------------------------------------- internal notes

    @Test
    void anInternalNoteGoesToTheNoteTableOnlyAndTouchesNoTicketState() {
        SupportTicket t = ticket(requester, SupportTicketStatus.OPEN);
        Instant activity = t.getLastActivityAt();
        Instant userRead = t.getUserLastReadAt();
        Instant lastAdminMsg = t.getLastAdminMessageAt();

        NoteView n = service.addNote(admin, t.getId(), new NoteRequest("  customer is rude  "));

        assertEquals("customer is rude", n.body());
        assertEquals(admin.toString(), n.authorAdminId());
        verify(notes).save(any());
        verifyNoInteractions(messages);
        verify(tickets, never()).save(any());
        assertEquals(activity, t.getLastActivityAt());
        assertEquals(userRead, t.getUserLastReadAt());
        assertEquals(lastAdminMsg, t.getLastAdminMessageAt());
        assertFalse(t.hasUnreadForUser());
    }

    @Test
    void notesAreBoundedAndReadableByAdminsOnly() {
        SupportTicket t = ticket(requester, SupportTicketStatus.OPEN);
        assertEquals(400, status(() -> service.addNote(admin, t.getId(), new NoteRequest("n".repeat(2001)))));
        assertEquals(400, status(() -> service.addNote(admin, t.getId(), new NoteRequest("   "))));
        when(notes.findByTicketId(any(), any())).thenReturn(new PageImpl<>(List.of()));
        assertDoesNotThrow(() -> service.notes(admin, t.getId(), 0, 20));
        assertEquals(403, status(() -> service.notes(normalUser, t.getId(), 0, 20)));
        assertEquals(400, status(() -> service.notes(admin, t.getId(), 0, 101)));
    }

    // ---------------------------------------------------------------- read marker

    @Test
    void adminMarkReadClearsTheAdminUnreadFlagOnly() {
        SupportTicket t = ticket(requester, SupportTicketStatus.OPEN);
        assertTrue(t.hasUnreadForAdmin());
        AdminTicketView v = service.markRead(admin, t.getId());
        assertFalse(v.unreadByAdmin());
        assertTrue(v.awaitingAdminResponse());
    }

    // ---------------------------------------------------------------- list / detail / safe requester identity

    @Test
    void listValidatesPagingAndDatesAndPassesFiltersAsParameters() {
        assertEquals(400, status(() -> service.list(admin, null, null, null, null, null, null, null, null, null, 0, 101)));
        assertEquals(400, status(() -> service.list(admin, null, null, null, null, null, null, null, null, null, -1, 20)));
        assertEquals(400, status(() -> service.list(admin, null, null, null,
                LocalDate.parse("2026-12-10"), LocalDate.parse("2026-12-01"), null, null, null, null, 0, 20)));
        assertEquals(400, status(() -> service.list(admin, null, null, null, null, null, null, null, false, UUID.randomUUID(), 0, 20)));

        when(queries.adminTicketIds(any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new IdPage(List.of(), 0));
        service.list(admin, SupportTicketStatus.OPEN, SupportCategory.OTHER, requester,
                LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-10"), true, null, null, null, 2, 30);
        ArgumentCaptor<AdminTicketFilter> f = ArgumentCaptor.forClass(AdminTicketFilter.class);
        verify(queries).adminTicketIds(f.capture(), org.mockito.ArgumentMatchers.eq(2), org.mockito.ArgumentMatchers.eq(30));
        assertEquals(Instant.parse("2026-12-01T00:00:00Z"), f.getValue().createdFrom());
        assertEquals(Instant.parse("2026-12-11T00:00:00Z"), f.getValue().createdToExclusive()); // inclusive end date
        assertEquals(requester, f.getValue().requesterId());
        assertEquals(Boolean.TRUE, f.getValue().unreadByAdmin());
    }

    @Test
    void listKeepsTheDatabaseOrderAndShowsOnlySafeRequesterFields() {
        SupportTicket first = ticket(requester, SupportTicketStatus.OPEN);
        SupportTicket second = ticket(requester, SupportTicketStatus.IN_PROGRESS);
        when(queries.adminTicketIds(any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new IdPage(List.of(second.getId(), first.getId()), 2));
        when(tickets.findAllById(any())).thenReturn(List.of(first, second));

        PageOf<AdminTicketView> page = service.list(admin, null, null, null, null, null, null, null, null, null, 0, 20);

        assertEquals(second.getId().toString(), page.items().get(0).id());
        assertEquals(first.getId().toString(), page.items().get(1).id());
        assertEquals(2, page.totalItems());
        Requester r = page.items().get(0).requester();
        assertEquals("Sam", r.name());
        assertEquals("sam@example.com", r.email());
        assertEquals(NOW.minusSeconds(86400), r.accountCreatedAt());
        verify(userQueries, times(1)).users(anyCollection()); // one batch query for the whole page
    }

    @Test
    void detailIncludesRecentEventsAndNeverTheNotes() {
        SupportTicket t = ticket(requester, SupportTicketStatus.OPEN);
        when(events.findTop20ByTicketIdOrderByCreatedAtDescIdDesc(t.getId())).thenReturn(List.of());
        AdminTicketDetail d = service.get(admin, t.getId());
        assertEquals(t.getId().toString(), d.ticket().id());
        verifyNoInteractions(notes);
    }

    @Test
    void unknownTicketIs404ForAdmins() {
        UUID id = UUID.randomUUID();
        when(tickets.findById(id)).thenReturn(Optional.empty());
        when(tickets.findByIdForUpdate(id)).thenReturn(Optional.empty());
        when(tickets.existsById(id)).thenReturn(false);
        assertEquals(404, status(() -> service.get(admin, id)));
        assertEquals(404, status(() -> service.messages(admin, id, 0, 20)));
        assertEquals(404, status(() -> service.reply(admin, id, new SendMessageRequest("hi"))));
        assertEquals(404, status(() -> service.markRead(admin, id)));
    }

    // ---------------------------------------------------------------- summary

    @Test
    void summaryMapsTheDatabaseCounts() {
        when(queries.summary(admin)).thenReturn(new SupportQueryRepository.Summary(3, 2, 1, 9, 6, 4, 5, 2, 1));
        SummaryView s = service.summary(admin);
        assertEquals(3, s.openTickets());
        assertEquals(6, s.activeTickets());
        assertEquals(4, s.unassignedActiveTickets());
        assertEquals(5, s.awaitingAdminResponse());
        assertEquals(1, s.assignedToMe());
        assertEquals(NOW, s.generatedAt());
    }
}
