package com.ft.forma.service;

import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.dto.SupportDtos;
import com.ft.forma.dto.SupportDtos.*;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.support.*;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.support.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Function;

/**
 * Support tickets, user side (Milestone 2C-4A). The requester is ALWAYS the authenticated user id passed in by the
 * controller; another user's ticket id behaves exactly like an unknown id (404).
 *
 * Concurrency: ticket creation takes the user row lock (users.lockById, the 2C-3 convention) before counting active
 * tickets, so two parallel creates of one user cannot exceed the cap, even across instances. Every ticket mutation
 * (message, close, read marker) takes the ticket row lock first and reads the clock AFTER the lock.
 * No external calls are made inside any transaction here.
 */
@Service
public class SupportService {

    /** Active = not CLOSED (OPEN, IN_PROGRESS, RESOLVED). */
    static final int MAX_ACTIVE_TICKETS_PER_USER = 5;
    static final int MAX_TICKET_PAGE_SIZE = 50;
    static final int MAX_MESSAGE_PAGE_SIZE = 100;
    static final int DEFAULT_TICKET_PAGE_SIZE = 20;
    static final int DEFAULT_MESSAGE_PAGE_SIZE = 50;
    static final String CREATE_ENDPOINT = "POST /support/tickets";

    private final UserRepository users;
    private final SupportTicketRepository tickets;
    private final SupportMessageRepository messages;
    private final SupportEventRepository events;
    private final SupportQueryRepository queries;
    private final IdempotencyService idempotency;
    private final Clock clock;

    @Autowired
    public SupportService(UserRepository users, SupportTicketRepository tickets, SupportMessageRepository messages,
                          SupportEventRepository events, SupportQueryRepository queries, IdempotencyService idempotency) {
        this(users, tickets, messages, events, queries, idempotency, Clock.systemUTC());
    }

    SupportService(UserRepository users, SupportTicketRepository tickets, SupportMessageRepository messages,
                   SupportEventRepository events, SupportQueryRepository queries, IdempotencyService idempotency,
                   Clock clock) {
        this.users = users;
        this.tickets = tickets;
        this.messages = messages;
        this.events = events;
        this.queries = queries;
        this.idempotency = idempotency;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ create

    /**
     * @param idempotencyKey optional Idempotency-Key header (existing project convention, per user + endpoint).
     *        A repeated key returns the ORIGINAL response and creates nothing; the stored answer is a snapshot.
     */
    @Transactional
    public CreateTicketResponse create(UUID userId, CreateTicketRequest req, String idempotencyKey) {
        String subject = SupportText.clean(req.subject(), SUBJECT_MAX, "The subject");
        String body = SupportText.clean(req.firstMessage(), MESSAGE_MAX, "The message");
        SupportCategory category = req.category();
        if (category == null) throw AdminAnalyticsService.bad("category is required.");

        // 1) serialise this user's creates (and every other lock holder of this user row)
        users.lockById(userId).orElseThrow(SupportService::unauthorized);
        User user = users.findById(userId).orElseThrow(SupportService::unauthorized);

        // 2) replay-safe: a repeated key returns the stored response before the cap is looked at
        return idempotency.once(user, idempotencyKey, CREATE_ENDPOINT, CreateTicketResponse.class,
                () -> createLocked(userId, subject, category, body));
    }

    private CreateTicketResponse createLocked(UUID userId, String subject, SupportCategory category, String body) {
        long active = tickets.countByUserIdAndStatusNot(userId, SupportTicketStatus.CLOSED);
        if (active >= MAX_ACTIVE_TICKETS_PER_USER) {
            throw conflict("You already have " + MAX_ACTIVE_TICKETS_PER_USER
                    + " open support tickets. Please close one before opening another.");
        }
        Instant now = now();
        SupportTicket ticket = new SupportTicket(userId, subject, category, now);
        ticket.recordUserMessage(now);
        ticket = tickets.saveAndFlush(ticket);
        SupportMessage first = messages.save(new SupportMessage(ticket.getId(), userId, SupportAuthorSide.USER, body, now));
        events.save(new SupportEvent(ticket.getId(), userId, SupportEventType.CREATED, null, SupportTicketStatus.OPEN.name(), now));
        return new CreateTicketResponse(TicketView.from(ticket), MessageView.from(first));
    }

    // ------------------------------------------------------------------ read

    @Transactional(readOnly = true)
    public PageOf<TicketView> listMine(UUID userId, Integer page, Integer size) {
        Page<SupportTicket> p = tickets.findByUserId(userId, pageable(page, size, DEFAULT_TICKET_PAGE_SIZE, MAX_TICKET_PAGE_SIZE,
                Sort.by(Sort.Order.desc("lastActivityAt"), Sort.Order.desc("id"))));
        return toPage(p, TicketView::from);
    }

    @Transactional(readOnly = true)
    public TicketView getMine(UUID userId, UUID ticketId) {
        return TicketView.from(ownedTicket(userId, ticketId));
    }

    /** Oldest first; createdAt + id make the order total and stable. */
    @Transactional(readOnly = true)
    public PageOf<MessageView> messagesMine(UUID userId, UUID ticketId, Integer page, Integer size) {
        ownedTicket(userId, ticketId);
        Page<SupportMessage> p = messages.findByTicketId(ticketId, messagePageable(page, size));
        return toPage(p, MessageView::from);
    }

    @Transactional(readOnly = true)
    public UnreadCountResponse unread(UUID userId) {
        var u = queries.userUnread(userId);
        return new UnreadCountResponse(u.unreadTickets(), u.unreadMessages());
    }

    // ------------------------------------------------------------------ write

    /** Public message on the user's own ticket. Author side is USER by construction; the status never changes here. */
    @Transactional
    public MessageView post(UUID userId, UUID ticketId, SendMessageRequest req) {
        String body = SupportText.clean(req.body(), MESSAGE_MAX, "The message");
        SupportTicket ticket = lockedOwnedTicket(userId, ticketId);
        if (!ticket.getStatus().isActive()) throw conflict("This ticket is closed. Please open a new one.");
        Instant now = now();
        SupportMessage m = messages.save(new SupportMessage(ticket.getId(), userId, SupportAuthorSide.USER, body, now));
        ticket.recordUserMessage(now);
        tickets.save(ticket);
        return MessageView.from(m);
    }

    @Transactional
    public TicketView close(UUID userId, UUID ticketId) {
        SupportTicket ticket = lockedOwnedTicket(userId, ticketId);
        SupportTicketStatus from = ticket.getStatus();
        if (!SupportTransitions.allowed(SupportAuthorSide.USER, from, SupportTicketStatus.CLOSED)) {
            throw conflict("This ticket is already closed.");
        }
        Instant now = now();
        ticket.changeStatus(SupportTicketStatus.CLOSED, now);
        tickets.save(ticket);
        events.save(new SupportEvent(ticket.getId(), userId, SupportEventType.STATUS_CHANGED,
                from.name(), SupportTicketStatus.CLOSED.name(), now));
        return TicketView.from(ticket);
    }

    /** Explicit read marker (no hidden GET side effects). */
    @Transactional
    public TicketView markRead(UUID userId, UUID ticketId) {
        SupportTicket ticket = lockedOwnedTicket(userId, ticketId);
        ticket.markReadByUser(now());
        tickets.save(ticket);
        return TicketView.from(ticket);
    }

    // ------------------------------------------------------------------ internals

    private SupportTicket ownedTicket(UUID userId, UUID ticketId) {
        return tickets.findByIdAndUserId(ticketId, userId).orElseThrow(SupportService::ticketNotFound);
    }

    private SupportTicket lockedOwnedTicket(UUID userId, UUID ticketId) {
        return tickets.findByIdForUpdate(ticketId)
                .filter(t -> t.getUserId().equals(userId))
                .orElseThrow(SupportService::ticketNotFound);
    }

    /** Microsecond precision = what PostgreSQL stores, so in-memory and stored timestamps compare equal. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    static PageRequest pageable(Integer page, Integer size, int defaultSize, int max, Sort sort) {
        int p = page == null ? 0 : page;
        int s = size == null ? defaultSize : size;
        if (p < 0 || p > AdminAnalyticsService.MAX_PAGE) throw AdminAnalyticsService.bad("page is out of range.");
        if (s < 1 || s > max) throw AdminAnalyticsService.bad("size must be between 1 and " + max + ".");
        return PageRequest.of(p, s, sort);
    }

    static PageRequest messagePageable(Integer page, Integer size) {
        return pageable(page, size, DEFAULT_MESSAGE_PAGE_SIZE, MAX_MESSAGE_PAGE_SIZE,
                Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id")));
    }

    static <T, R> PageOf<R> toPage(Page<T> p, Function<T, R> f) {
        return new PageOf<>(p.getContent().stream().map(f).toList(), p.getNumber(), p.getSize(),
                p.getTotalElements(), p.getTotalPages());
    }

    static ResponseStatusException conflict(String m) { return new ResponseStatusException(HttpStatus.CONFLICT, m); }
    static ResponseStatusException ticketNotFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND, "We could not find that ticket."); }
    static ResponseStatusException unauthorized() { return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please log in again."); }

    private static final int SUBJECT_MAX = SupportDtos.SUBJECT_MAX;
    private static final int MESSAGE_MAX = SupportDtos.MESSAGE_MAX;
}
