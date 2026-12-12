package com.ft.forma.service;

import com.ft.forma.dto.FaqDtos.*;
import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.entity.faq.FaqCategory;
import com.ft.forma.entity.faq.FaqEntry;
import com.ft.forma.repository.faq.FaqEntryRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.UUID;

/**
 * FAQ (Milestone 2C-4B). Signed-in users read ACTIVE entries only; every management method re-checks the caller's
 * role in the database (defence in depth behind the /api/admin/** rule in SecurityConfig). Plain text, no HTML.
 * Last write wins on concurrent edits of one entry (no optimistic version: an FAQ edit is low-risk and rare).
 */
@Service
public class FaqService {

    static final int DEFAULT_PAGE_SIZE = 100;
    static final int MAX_PAGE_SIZE = 200;
    /** displayOrder asc, then oldest first, then id: stable paging. */
    private static final Sort ORDER = Sort.by(Sort.Order.asc("displayOrder"), Sort.Order.asc("createdAt"), Sort.Order.asc("id"));

    private final UserRepository users;
    private final FaqEntryRepository faq;
    private final Clock clock;

    @Autowired
    public FaqService(UserRepository users, FaqEntryRepository faq) {
        this(users, faq, Clock.systemUTC());
    }

    FaqService(UserRepository users, FaqEntryRepository faq, Clock clock) {
        this.users = users;
        this.faq = faq;
        this.clock = clock;
    }

    // ---------------------------------- any signed-in user ----------------------------------

    @Transactional(readOnly = true)
    public PageOf<FaqView> listActive(FaqCategory category, Integer page, Integer size) {
        PageRequest pr = SupportService.pageable(page, size, DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE, ORDER);
        Page<FaqEntry> p = category == null ? faq.findByActiveTrue(pr) : faq.findByActiveTrueAndCategory(category, pr);
        return SupportService.toPage(p, FaqView::from);
    }

    // ---------------------------------- ADMIN ----------------------------------

    @Transactional(readOnly = true)
    public PageOf<AdminFaqView> adminList(UUID adminId, Boolean active, FaqCategory category, Integer page, Integer size) {
        requireAdmin(adminId);
        PageRequest pr = SupportService.pageable(page, size, DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE, ORDER);
        Page<FaqEntry> p;
        if (active != null && category != null) p = faq.findByActiveAndCategory(active, category, pr);
        else if (active != null) p = faq.findByActive(active, pr);
        else if (category != null) p = faq.findByCategory(category, pr);
        else p = faq.findAll(pr);
        return SupportService.toPage(p, AdminFaqView::from);
    }

    @Transactional(readOnly = true)
    public AdminFaqView adminGet(UUID adminId, UUID id) {
        requireAdmin(adminId);
        return AdminFaqView.from(faq.findById(id).orElseThrow(FaqService::notFound));
    }

    @Transactional
    public AdminFaqView create(UUID adminId, CreateFaqRequest body) {
        requireAdmin(adminId);
        String q = SupportText.clean(body.question(), QUESTION_MAX, "question");
        String a = SupportText.clean(body.answer(), ANSWER_MAX, "answer");
        if (body.category() == null) throw AdminAnalyticsService.bad("category is required.");
        int order = order(body.displayOrder() == null ? Integer.valueOf(0) : body.displayOrder());
        boolean active = body.active() == null || body.active();
        FaqEntry saved = faq.save(new FaqEntry(q, a, body.category(), order, active, adminId, clock.instant()));
        return AdminFaqView.from(saved);
    }

    @Transactional
    public AdminFaqView update(UUID adminId, UUID id, UpdateFaqRequest body) {
        requireAdmin(adminId);
        FaqEntry f = faq.findById(id).orElseThrow(FaqService::notFound);
        String q = SupportText.clean(body.question(), QUESTION_MAX, "question");
        String a = SupportText.clean(body.answer(), ANSWER_MAX, "answer");
        if (body.category() == null) throw AdminAnalyticsService.bad("category is required.");
        if (body.displayOrder() == null) throw AdminAnalyticsService.bad("displayOrder is required.");
        f.update(q, a, body.category(), order(body.displayOrder()), adminId, clock.instant());
        return AdminFaqView.from(faq.save(f));
    }

    @Transactional
    public AdminFaqView setActive(UUID adminId, UUID id, SetActiveRequest body) {
        requireAdmin(adminId);
        if (body == null || body.active() == null) throw AdminAnalyticsService.bad("active is required.");
        FaqEntry f = faq.findById(id).orElseThrow(FaqService::notFound);
        if (f.isActive() != body.active()) {
            f.setActive(body.active(), adminId, clock.instant());
            f = faq.save(f);
        }
        return AdminFaqView.from(f);
    }

    // ---------------------------------- internals ----------------------------------

    private static final int QUESTION_MAX = 300;
    private static final int ANSWER_MAX = 4000;

    private static int order(Integer value) {
        if (value < 0 || value > ORDER_MAX) throw AdminAnalyticsService.bad("displayOrder must be between 0 and " + ORDER_MAX + ".");
        return value;
    }

    private static final int ORDER_MAX = 100_000;

    void requireAdmin(UUID adminId) {
        if (!"ADMIN".equals(users.findRoleNameById(adminId).orElse(null))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not allowed to do that.");
        }
    }

    static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "We could not find that FAQ entry.");
    }
}
