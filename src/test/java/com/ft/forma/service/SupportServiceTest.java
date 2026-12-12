package com.ft.forma.service;

import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.dto.SupportDtos.*;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.support.*;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.support.*;
import com.ft.forma.repository.support.SupportQueryRepository.UserUnread;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.doAnswer;

/** User-side support rules with mocked repositories (row locks and SQL are local-checklist items). */
class SupportServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

    private final UserRepository users = mock(UserRepository.class);
    private final SupportTicketRepository tickets = mock(SupportTicketRepository.class);
    private final SupportMessageRepository messages = mock(SupportMessageRepository.class);
    private final SupportEventRepository events = mock(SupportEventRepository.class);
    private final SupportQueryRepository queries = mock(SupportQueryRepository.class);
    private final IdempotencyService idempotency = mock(IdempotencyService.class);
    private final SupportService service = new SupportService(users, tickets, messages, events, queries, idempotency,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @SuppressWarnings("unchecked")
    SupportServiceTest() {
        // the idempotency service just runs the work (no key / first call)
        when(idempotency.once(any(), any(), any(), eq(CreateTicketResponse.class), any()))
                .thenAnswer(inv -> ((Supplier<CreateTicketResponse>) inv.getArgument(4)).get());
        when(tickets.saveAndFlush(any())).thenAnswer(inv -> {
            SupportTicket t = inv.getArgument(0);
            if (t.getId() == null) ReflectionTestUtils.setField(t, "id", UUID.randomUUID());
            return t;
        });
        when(messages.save(any())).thenAnswer(inv -> {
            SupportMessage m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
            return m;
        });
        when(tickets.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private User user(UUID id) {
        User u = new User("ab12cd34", "Sam", "hash", "sam@example.com");
        ReflectionTestUtils.setField(u, "id", id);
        return u;
    }

    private void accountExists(UUID id) {
        when(users.lockById(id)).thenReturn(Optional.of(id));
        when(users.findById(id)).thenReturn(Optional.of(user(id)));
    }

    private SupportTicket ticketOf(UUID owner, SupportTicketStatus status) {
        SupportTicket t = new SupportTicket(owner, "Subject", SupportCategory.ACCOUNT, NOW.minusSeconds(600));
        ReflectionTestUtils.setField(t, "id", UUID.randomUUID());
        t.recordUserMessage(NOW.minusSeconds(600));
        if (status != SupportTicketStatus.OPEN) t.changeStatus(status, NOW.minusSeconds(300));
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

    private static CreateTicketRequest create(String subject, String text) {
        return new CreateTicketRequest(subject, SupportCategory.WORKOUT, text);
    }

    // ---------------------------------------------------------------- create

    @Test
    void createUsesTheAuthenticatedUserAndStoresTheFirstMessageAsAUserMessage() {
        accountExists(alice);
        when(tickets.countByUserIdAndStatusNot(alice, SupportTicketStatus.CLOSED)).thenReturn(0L);

        CreateTicketResponse r = service.create(alice, create("  Sore knee  ", "  My knee hurts  "), null);

        ArgumentCaptor<SupportTicket> t = ArgumentCaptor.forClass(SupportTicket.class);
        verify(tickets).saveAndFlush(t.capture());
        assertEquals(alice, t.getValue().getUserId());
        assertEquals(SupportTicketStatus.OPEN, t.getValue().getStatus());
        assertEquals("Sore knee", t.getValue().getSubject());
        assertNull(t.getValue().getAssignedAdminId());

        ArgumentCaptor<SupportMessage> m = ArgumentCaptor.forClass(SupportMessage.class);
        verify(messages).save(m.capture());
        assertEquals(SupportAuthorSide.USER, m.getValue().getAuthorSide());
        assertEquals(alice, m.getValue().getAuthorUserId());
        assertEquals("My knee hurts", m.getValue().getBody());

        assertEquals("OPEN", r.ticket().status());
        assertEquals("USER", r.firstMessage().authorSide());
        assertFalse(r.ticket().hasUnread()); // the author has read their own message

        ArgumentCaptor<SupportEvent> ev = ArgumentCaptor.forClass(SupportEvent.class);
        verify(events).save(ev.capture());
        assertEquals(SupportEventType.CREATED, ev.getValue().getEventType());
        assertEquals(alice, ev.getValue().getActorId());
    }

    @Test
    void createLocksTheUserBeforeCountingAndBeforeSaving() {
        accountExists(alice);
        service.create(alice, create("Hi", "Hello"), null);
        InOrder order = inOrder(users, tickets);
        order.verify(users).lockById(alice);
        order.verify(tickets).countByUserIdAndStatusNot(alice, SupportTicketStatus.CLOSED);
        order.verify(tickets).saveAndFlush(any());
    }

    @Test
    void createRefusesTheSixthActiveTicketAndWritesNothing() {
        accountExists(alice);
        when(tickets.countByUserIdAndStatusNot(alice, SupportTicketStatus.CLOSED)).thenReturn(5L);
        assertEquals(409, status(() -> service.create(alice, create("Hi", "Hello"), null)));
        verify(tickets, never()).saveAndFlush(any());
        verify(messages, never()).save(any());
        verify(events, never()).save(any());
    }

    @Test
    void createAllowsTheFifthActiveTicket() {
        accountExists(alice);
        when(tickets.countByUserIdAndStatusNot(alice, SupportTicketStatus.CLOSED)).thenReturn(4L);
        assertDoesNotThrow(() -> service.create(alice, create("Hi", "Hello"), null));
    }

    @Test
    void aReplayedIdempotencyKeyReturnsTheStoredAnswerAndCreatesNothing() {
        accountExists(alice);
        CreateTicketResponse stored = new CreateTicketResponse(
                new TicketView("11111111-1111-1111-1111-111111111111", "Old", "OTHER", "OPEN", NOW, NOW, NOW, null, false),
                new MessageView("22222222-2222-2222-2222-222222222222", "USER", "Old text", NOW));
        when(idempotency.once(any(), eq("key-1"), eq(SupportService.CREATE_ENDPOINT), eq(CreateTicketResponse.class), any()))
                .thenReturn(stored);

        CreateTicketResponse r = service.create(alice, create("New", "New text"), "key-1");

        assertSame(stored, r);
        verify(tickets, never()).countByUserIdAndStatusNot(any(), any());
        verify(tickets, never()).saveAndFlush(any());
        verify(messages, never()).save(any());
    }

    @Test
    void createRejectsBlankOverlongAndControlCharacterText() {
        accountExists(alice);
        assertEquals(400, status(() -> service.create(alice, create("   ", "Hello"), null)));
        assertEquals(400, status(() -> service.create(alice, create("Hi", "   "), null)));
        assertEquals(400, status(() -> service.create(alice, create("x".repeat(121), "Hello"), null)));
        assertEquals(400, status(() -> service.create(alice, create("Hi", "y".repeat(4001)), null)));
        assertEquals(400, status(() -> service.create(alice, create("Hi", "bad\u0000text"), null)));
        assertEquals(400, status(() -> service.create(alice, new CreateTicketRequest("Hi", null, "Hello"), null)));
        verify(users, never()).lockById(any());
        verify(tickets, never()).saveAndFlush(any());
    }

    @Test
    void createKeepsNewlinesAndDoesNotEscapeHtml() {
        accountExists(alice);
        service.create(alice, create("<b>Hi</b>", "line1\nline2 <script>"), null);
        ArgumentCaptor<SupportMessage> m = ArgumentCaptor.forClass(SupportMessage.class);
        verify(messages).save(m.capture());
        assertEquals("line1\nline2 <script>", m.getValue().getBody()); // plain text in, plain text out
    }

    /**
     * Not a database test: the user-row lock is emulated by a ReentrantLock held from lockById until the call returns
     * (= the transaction end). It proves the service takes the lock BEFORE counting and does all writes while holding it;
     * the real SELECT ... FOR UPDATE is local-checklist item "parallel creates".
     */
    @Test
    void parallelCreatesNeverExceedTheCap() throws Exception {
        ReentrantLockHolder holder = new ReentrantLockHolder();
        AtomicInteger stored = new AtomicInteger();
        when(users.lockById(alice)).thenAnswer(inv -> {
            holder.lock.lock();
            return Optional.of(alice);
        });
        when(users.findById(alice)).thenReturn(Optional.of(user(alice)));
        when(tickets.countByUserIdAndStatusNot(alice, SupportTicketStatus.CLOSED)).thenAnswer(inv -> (long) stored.get());
        doAnswer(inv -> {
            SupportTicket t = inv.getArgument(0);
            ReflectionTestUtils.setField(t, "id", UUID.randomUUID());
            stored.incrementAndGet();
            return t;
        }).when(tickets).saveAndFlush(any(SupportTicket.class));

        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new java.util.ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                go.await();
                try {
                    service.create(alice, create("Hi", "Hello"), null);
                    return 201;
                } catch (ResponseStatusException e) {
                    return e.getStatusCode().value();
                } finally {
                    if (holder.lock.isHeldByCurrentThread()) holder.lock.unlock(); // "commit"
                }
            }));
        }
        go.countDown();
        int created = 0;
        int refused = 0;
        for (Future<Integer> f : results) {
            int code = f.get(10, TimeUnit.SECONDS);
            if (code == 201) created++;
            else if (code == 409) refused++;
        }
        pool.shutdownNow();
        assertEquals(SupportService.MAX_ACTIVE_TICKETS_PER_USER, created);
        assertEquals(threads - created, refused);
        assertEquals(SupportService.MAX_ACTIVE_TICKETS_PER_USER, stored.get());
    }

    private static final class ReentrantLockHolder {
        final java.util.concurrent.locks.ReentrantLock lock = new java.util.concurrent.locks.ReentrantLock();
    }

    // ---------------------------------------------------------------- ownership (another user's ticket = 404)

    @Test
    void anotherUsersTicketIsInvisibleOnEveryUserRoute() {
        SupportTicket alices = ticketOf(alice, SupportTicketStatus.OPEN);
        UUID id = alices.getId();
        when(tickets.findByIdAndUserId(id, bob)).thenReturn(Optional.empty());
        when(tickets.findByIdForUpdate(id)).thenReturn(Optional.of(alices));

        assertEquals(404, status(() -> service.getMine(bob, id)));
        assertEquals(404, status(() -> service.messagesMine(bob, id, 0, 20)));
        assertEquals(404, status(() -> service.post(bob, id, new SendMessageRequest("hi"))));
        assertEquals(404, status(() -> service.close(bob, id)));
        assertEquals(404, status(() -> service.markRead(bob, id)));

        verify(messages, never()).save(any());
        verify(messages, never()).findByTicketId(any(), any());
        verify(tickets, never()).save(any());
        assertEquals(SupportTicketStatus.OPEN, alices.getStatus());
    }

    @Test
    void anUnknownTicketAnswersTheSame404() {
        UUID id = UUID.randomUUID();
        when(tickets.findByIdAndUserId(id, alice)).thenReturn(Optional.empty());
        when(tickets.findByIdForUpdate(id)).thenReturn(Optional.empty());
        ResponseStatusException a = assertThrows(ResponseStatusException.class, () -> service.getMine(alice, id));
        ResponseStatusException b = assertThrows(ResponseStatusException.class, () -> service.close(alice, id));
        assertEquals(a.getReason(), b.getReason());
    }

    // ---------------------------------------------------------------- messages

    @Test
    void postAddsAUserMessageWithoutChangingTheStatus() {
        SupportTicket t = ticketOf(alice, SupportTicketStatus.IN_PROGRESS);
        when(tickets.findByIdForUpdate(t.getId())).thenReturn(Optional.of(t));

        MessageView v = service.post(alice, t.getId(), new SendMessageRequest("  more info  "));

        assertEquals("USER", v.authorSide());
        assertEquals("more info", v.body());
        assertEquals(SupportTicketStatus.IN_PROGRESS, t.getStatus());
        assertEquals(NOW, t.getLastUserMessageAt());
        assertEquals(NOW, t.getLastActivityAt());
    }

    @Test
    void postToAClosedTicketIsRefused() {
        SupportTicket t = ticketOf(alice, SupportTicketStatus.CLOSED);
        when(tickets.findByIdForUpdate(t.getId())).thenReturn(Optional.of(t));
        assertEquals(409, status(() -> service.post(alice, t.getId(), new SendMessageRequest("hi"))));
        verify(messages, never()).save(any());
    }

    @Test
    void postAllowsAResolvedTicketAndDoesNotReopenIt() {
        SupportTicket t = ticketOf(alice, SupportTicketStatus.RESOLVED);
        when(tickets.findByIdForUpdate(t.getId())).thenReturn(Optional.of(t));
        service.post(alice, t.getId(), new SendMessageRequest("still broken"));
        assertEquals(SupportTicketStatus.RESOLVED, t.getStatus());
        assertTrue(t.isAwaitingAdminResponse());
    }

    // ---------------------------------------------------------------- close

    @Test
    void aUserCanCloseAnyActiveTicketOfTheirOwn() {
        for (SupportTicketStatus from : List.of(SupportTicketStatus.OPEN, SupportTicketStatus.IN_PROGRESS, SupportTicketStatus.RESOLVED)) {
            SupportTicket t = ticketOf(alice, from);
            when(tickets.findByIdForUpdate(t.getId())).thenReturn(Optional.of(t));
            TicketView v = service.close(alice, t.getId());
            assertEquals("CLOSED", v.status());
            assertNotNull(v.closedAt());
        }
        verify(events, times(3)).save(any());
    }

    @Test
    void closingAClosedTicketIsRefusedAndWritesNoEvent() {
        SupportTicket t = ticketOf(alice, SupportTicketStatus.CLOSED);
        when(tickets.findByIdForUpdate(t.getId())).thenReturn(Optional.of(t));
        assertEquals(409, status(() -> service.close(alice, t.getId())));
        verify(events, never()).save(any());
    }

    // ---------------------------------------------------------------- read tracking and counts

    @Test
    void markReadClearsTheUsersUnreadFlag() {
        SupportTicket t = ticketOf(alice, SupportTicketStatus.OPEN);
        t.recordAdminMessage(NOW.minusSeconds(60));
        assertTrue(t.hasUnreadForUser());
        when(tickets.findByIdForUpdate(t.getId())).thenReturn(Optional.of(t));
        assertFalse(service.markRead(alice, t.getId()).hasUnread());
    }

    @Test
    void unreadCountComesFromTheDatabaseQuery() {
        when(queries.userUnread(alice)).thenReturn(new UserUnread(2, 5));
        UnreadCountResponse r = service.unread(alice);
        assertEquals(2, r.unreadTickets());
        assertEquals(5, r.unreadMessages());
    }

    // ---------------------------------------------------------------- pagination

    @Test
    void messagesAreOrderedOldestFirstWithTheIdAsTieBreakerAndCapped() {
        SupportTicket t = ticketOf(alice, SupportTicketStatus.OPEN);
        when(tickets.findByIdAndUserId(t.getId(), alice)).thenReturn(Optional.of(t));
        when(messages.findByTicketId(eq(t.getId()), any(Pageable.class))).thenReturn(Page.empty());

        service.messagesMine(alice, t.getId(), null, null);

        ArgumentCaptor<Pageable> p = ArgumentCaptor.forClass(Pageable.class);
        verify(messages).findByTicketId(eq(t.getId()), p.capture());
        assertEquals(0, p.getValue().getPageNumber());
        assertEquals(50, p.getValue().getPageSize());
        assertEquals(Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id")), p.getValue().getSort());

        assertEquals(400, status(() -> service.messagesMine(alice, t.getId(), 0, 101)));
        assertEquals(400, status(() -> service.messagesMine(alice, t.getId(), 0, 0)));
        assertEquals(400, status(() -> service.messagesMine(alice, t.getId(), -1, 20)));
    }

    @Test
    void ticketListIsNewestActivityFirstWithTheIdAsTieBreakerAndCappedAt50() {
        when(tickets.findByUserId(eq(alice), any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        service.listMine(alice, 0, 50);
        ArgumentCaptor<Pageable> p = ArgumentCaptor.forClass(Pageable.class);
        verify(tickets).findByUserId(eq(alice), p.capture());
        assertEquals(Sort.by(Sort.Order.desc("lastActivityAt"), Sort.Order.desc("id")), p.getValue().getSort());
        assertEquals(400, status(() -> service.listMine(alice, 0, 51)));
    }

    @Test
    void listReturnsOnlyWhatTheOwnerScopedQueryReturns() {
        SupportTicket mine = ticketOf(alice, SupportTicketStatus.OPEN);
        when(tickets.findByUserId(eq(alice), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(mine)));
        PageOf<TicketView> page = service.listMine(alice, 0, 20);
        assertEquals(1, page.items().size());
        verify(tickets, never()).findAll(any(Pageable.class));
    }
}
