package com.ft.forma.service;

import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.dto.SupportDtos;
import com.ft.forma.dto.SupportDtos.*;
import com.ft.forma.entity.support.*;
import com.ft.forma.repository.admin.AdminQueryRepository;
import com.ft.forma.repository.admin.AdminQueryRepository.UserRow;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.support.*;
import com.ft.forma.repository.support.SupportQueryRepository.AdminTicketFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Support operations for administrators (Milestone 2C-4A). Routes are under /api/admin/support/** (ADMIN-only in
 * SecurityConfig); as defence in depth every method re-checks the caller's role in the DATABASE, and the author side
 * of a reply is derived from that role, never from the request.
 *
 * An admin cannot reply to, change the status of, assign, or add notes to a ticket they requested themselves
 * (mirrors "an admin cannot decide their own request" from 2C-3). Reading and the read marker are allowed.
 * Internal notes use their own repository/table and are never read by SupportService.
 */
@Service
public class AdminSupportService {

    static final int MAX_LIST_PAGE_SIZE = 100;
    static final int DEFAULT_LIST_PAGE_SIZE = 20;

    private final UserRepository users;
    private final SupportTicketRepository tickets;
    private final SupportMessageRepository messages;
    private final SupportInternalNoteRepository notes;
    private final SupportEventRepository events;
    private final SupportQueryRepository queries;
    private final AdminQueryRepository userQueries;
    private final Clock clock;

    @Autowired
    public AdminSupportService(UserRepository users, SupportTicketRepository tickets, SupportMessageRepository messages,
                               SupportInternalNoteRepository notes, SupportEventRepository events,
                               SupportQueryRepository queries, AdminQueryRepository userQueries) {
        this(users, tickets, messages, notes, events, queries, userQueries, Clock.systemUTC());
    }

    AdminSupportService(UserRepository users, SupportTicketRepository tickets, SupportMessageRepository messages,
                        SupportInternalNoteRepository notes, SupportEventRepository events,
                        SupportQueryRepository queries, AdminQueryRepository userQueries, Clock clock) {
        this.users = users;
        this.tickets = tickets;
        this.messages = messages;
        this.notes = notes;
        this.events = events;
        this.queries = queries;
        this.userQueries = userQueries;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public PageOf<AdminTicketView> list(UUID adminId, SupportTicketStatus status, SupportCategory category, UUID requesterId,
                                        LocalDate createdFrom, LocalDate createdTo, Boolean unreadByAdmin,
                                        Boolean awaitingAdmin, Boolean assigned, UUID assigneeId,
                                        Integer page, Integer size) {
        requireAdmin(adminId);
        if (createdFrom != null && createdTo != null && createdTo.isBefore(createdFrom)) {
            throw AdminAnalyticsService.bad("createdTo must not be before createdFrom.");
        }
        if (Boolean.FALSE.equals(assigned) && assigneeId != null) {
            throw AdminAnalyticsService.bad("assigned=false cannot be combined with assigneeId.");
        }
        int p = page == null ? 0 : page;
        int s = size == null ? DEFAULT_LIST_PAGE_SIZE : size;
        if (p < 0 || p > AdminAnalyticsService.MAX_PAGE) throw AdminAnalyticsService.bad("page is out of range.");
        if (s < 1 || s > MAX_LIST_PAGE_SIZE) throw AdminAnalyticsService.bad("size must be between 1 and " + MAX_LIST_PAGE_SIZE + ".");

        Instant from = createdFrom == null ? null : createdFrom.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant toEx = createdTo == null ? null : createdTo.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        var filter = new AdminTicketFilter(status, category, requesterId, from, toEx, unreadByAdmin, awaitingAdmin, assigned, assigneeId);

        var ids = queries.adminTicketIds(filter, p, s);
        Map<UUID, SupportTicket> byId = new HashMap<>();
        tickets.findAllById(ids.ids()).forEach(t -> byId.put(t.getId(), t));
        List<SupportTicket> ordered = ids.ids().stream().map(byId::get).filter(Objects::nonNull).toList();
        List<AdminTicketView> views = toViews(ordered);
        int totalPages = (int) ((ids.total() + s - 1) / s);
        return new PageOf<>(views, p, s, ids.total(), totalPages);
    }

    @Transactional(readOnly = true)
    public AdminTicketDetail get(UUID adminId, UUID ticketId) {
        requireAdmin(adminId);
        SupportTicket t = tickets.findById(ticketId).orElseThrow(AdminSupportService::notFound);
        var recent = events.findTop20ByTicketIdOrderByCreatedAtDescIdDesc(ticketId).stream().map(EventView::from).toList();
        return new AdminTicketDetail(toViews(List.of(t)).get(0), recent);
    }

    @Transactional(readOnly = true)
    public PageOf<AdminMessageView> messages(UUID adminId, UUID ticketId, Integer page, Integer size) {
        requireAdmin(adminId);
        if (!tickets.existsById(ticketId)) throw notFound();
        Page<SupportMessage> p = messages.findByTicketId(ticketId, SupportService.messagePageable(page, size));
        return SupportService.toPage(p, AdminMessageView::from);
    }

    @Transactional(readOnly = true)
    public PageOf<NoteView> notes(UUID adminId, UUID ticketId, Integer page, Integer size) {
        requireAdmin(adminId);
        if (!tickets.existsById(ticketId)) throw notFound();
        Page<SupportInternalNote> p = notes.findByTicketId(ticketId, SupportService.pageable(page, size,
                SupportService.DEFAULT_MESSAGE_PAGE_SIZE, SupportService.MAX_MESSAGE_PAGE_SIZE,
                Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"))));
        return SupportService.toPage(p, NoteView::from);
    }

    @Transactional(readOnly = true)
    public SummaryView summary(UUID adminId) {
        requireAdmin(adminId);
        var s = queries.summary(adminId);
        return new SummaryView(clock.instant(), s.open(), s.inProgress(), s.resolved(), s.closed(), s.active(),
                s.unassignedActive(), s.awaitingAdminResponse(), s.unreadByAdmin(), s.assignedToMe());
    }

    // ------------------------------------------------------------------ writes

    /** Public reply. Author side = ADMIN (derived from the verified database role). Status is never changed here. */
    @Transactional
    public AdminMessageView reply(UUID adminId, UUID ticketId, SendMessageRequest req) {
        String body = SupportText.clean(req.body(), SupportDtos.MESSAGE_MAX, "The message");
        requireAdmin(adminId);
        SupportTicket t = lockedOthersTicket(adminId, ticketId);
        if (!t.getStatus().isActive()) throw conflict("This ticket is closed.");
        Instant now = now();
        SupportMessage m = messages.save(new SupportMessage(t.getId(), adminId, SupportAuthorSide.ADMIN, body, now));
        t.recordAdminMessage(now);
        tickets.save(t);
        return AdminMessageView.from(m);
    }

    @Transactional
    public AdminTicketView changeStatus(UUID adminId, UUID ticketId, AdminStatusRequest req) {
        if (req.status() == null) throw AdminAnalyticsService.bad("status is required.");
        requireAdmin(adminId);
        SupportTicket t = lockedOthersTicket(adminId, ticketId);
        SupportTicketStatus from = t.getStatus();
        SupportTicketStatus to = req.status();
        if (!SupportTransitions.allowed(SupportAuthorSide.ADMIN, from, to)) {
            throw conflict(from == SupportTicketStatus.CLOSED
                    ? "A closed ticket cannot be changed."
                    : "A ticket cannot move from " + from + " to " + to + ".");
        }
        Instant now = now();
        t.changeStatus(to, now);
        tickets.save(t);
        events.save(new SupportEvent(t.getId(), adminId, SupportEventType.STATUS_CHANGED, from.name(), to.name(), now));
        return toViews(List.of(t)).get(0);
    }

    /** assigneeId null = unassign. Only a user whose database role is ADMIN can be an assignee. */
    @Transactional
    public AdminTicketView assign(UUID adminId, UUID ticketId, AssignRequest req) {
        requireAdmin(adminId);
        UUID assignee = req.assigneeId();
        if (assignee != null && !"ADMIN".equals(users.findRoleNameById(assignee).orElse(null))) {
            throw AdminAnalyticsService.bad("The assignee must be an administrator.");
        }
        SupportTicket t = lockedOthersTicket(adminId, ticketId);
        if (!t.getStatus().isActive()) throw conflict("A closed ticket cannot be assigned.");
        UUID previous = t.getAssignedAdminId();
        if (Objects.equals(previous, assignee)) return toViews(List.of(t)).get(0); // nothing to change, no event
        Instant now = now();
        t.assignTo(assignee, now);
        tickets.save(t);
        events.save(new SupportEvent(t.getId(), adminId,
                assignee == null ? SupportEventType.UNASSIGNED : SupportEventType.ASSIGNED,
                previous == null ? null : previous.toString(), assignee == null ? null : assignee.toString(), now));
        return toViews(List.of(t)).get(0);
    }

    /** Private, append-only. Does not touch any message, read marker or user-visible field. */
    @Transactional
    public NoteView addNote(UUID adminId, UUID ticketId, NoteRequest req) {
        String body = SupportText.clean(req.body(), SupportDtos.NOTE_MAX, "The note");
        requireAdmin(adminId);
        SupportTicket t = tickets.findById(ticketId).orElseThrow(AdminSupportService::notFound);
        if (t.getUserId().equals(adminId)) throw ownTicket();
        return NoteView.from(notes.save(new SupportInternalNote(t.getId(), adminId, body, now())));
    }

    /** Admin-side (shared inbox) read marker. */
    @Transactional
    public AdminTicketView markRead(UUID adminId, UUID ticketId) {
        requireAdmin(adminId);
        SupportTicket t = tickets.findByIdForUpdate(ticketId).orElseThrow(AdminSupportService::notFound);
        t.markReadByAdmin(now());
        tickets.save(t);
        return toViews(List.of(t)).get(0);
    }

    // ------------------------------------------------------------------ internals

    /** The caller must be ADMIN in the database right now (a demoted admin with an old token is refused). */
    void requireAdmin(UUID adminId) {
        if (!"ADMIN".equals(users.findRoleNameById(adminId).orElse(null))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not allowed to do that.");
        }
    }

    private SupportTicket lockedOthersTicket(UUID adminId, UUID ticketId) {
        SupportTicket t = tickets.findByIdForUpdate(ticketId).orElseThrow(AdminSupportService::notFound);
        if (t.getUserId().equals(adminId)) throw ownTicket();
        return t;
    }

    /** Requesters and assignees for a page in ONE query (no N+1, no User entities). Safe fields only. */
    private List<AdminTicketView> toViews(List<SupportTicket> list) {
        Set<UUID> ids = new HashSet<>();
        for (SupportTicket t : list) {
            ids.add(t.getUserId());
            if (t.getAssignedAdminId() != null) ids.add(t.getAssignedAdminId());
        }
        Map<UUID, UserRow> people = userQueries.users(ids);
        return list.stream().map(t -> view(t, people)).collect(Collectors.toList());
    }

    private static AdminTicketView view(SupportTicket t, Map<UUID, UserRow> people) {
        UserRow r = people.get(t.getUserId());
        Requester requester = r == null
                ? new Requester(t.getUserId().toString(), null, null, null, null)
                : new Requester(r.id().toString(), r.publicId(), r.name(), r.email(), r.createdAt());
        UserRow a = t.getAssignedAdminId() == null ? null : people.get(t.getAssignedAdminId());
        return new AdminTicketView(t.getId().toString(), t.getSubject(), t.getCategory().name(), t.getStatus().name(),
                t.getCreatedAt(), t.getUpdatedAt(), t.getLastActivityAt(), t.getClosedAt(),
                t.getLastUserMessageAt(), t.getLastAdminMessageAt(),
                t.getAssignedAdminId() == null ? null : t.getAssignedAdminId().toString(), a == null ? null : a.name(),
                t.hasUnreadForAdmin(), t.isAwaitingAdminResponse(), requester);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static ResponseStatusException conflict(String m) { return new ResponseStatusException(HttpStatus.CONFLICT, m); }
    private static ResponseStatusException notFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND, "We could not find that ticket."); }
    private static ResponseStatusException ownTicket() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot handle your own support ticket.");
    }
}
