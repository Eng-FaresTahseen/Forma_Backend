package com.ft.forma.service;

import com.ft.forma.dto.SubscriptionDtos.*;
import com.ft.forma.dto.SubscriptionManagementDtos.PlanTermBody;
import com.ft.forma.dto.SubscriptionManagementDtos.TermChangeView;
import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.subscription.SubscriptionTerm;
import com.ft.forma.entity.subscription.SubscriptionAudit.Action;
import com.ft.forma.entity.subscription.SubscriptionRequest;
import com.ft.forma.entity.subscription.SubscriptionRequestStatus;
import com.ft.forma.repository.admin.AdminQueryRepository;
import com.ft.forma.repository.admin.AdminQueryRepository.UserRow;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.subscription.SubscriptionRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Manual Forma Pro lifecycle (Milestone 2C-3): users request, administrators approve / reject / change
 * the subscription. No payments. The plan lives where it always lived (users.subscription_plan /
 * subscription_expires_at, read through User.getEffectivePlan()). This class validates the request and decides the dates
 * (unchanged HTTP contracts); every write (term, user row, audit) goes through {@link SubscriptionLifecycleService} (3C-3B).
 *
 * Concurrency: every decision runs in one transaction that first takes row locks (request, then user;
 * a user-only lock for direct changes), so two admins, or an admin and a cancelling user, are serialised
 * and the loser sees the new state and gets 409.
 */
@Service
public class SubscriptionService {

    static final int MAX_DURATION_DAYS = 1095;
    static final int MAX_FUTURE_DAYS = 1826; // ~5 years: guards against typos like year 2926
    static final int MAX_PAGE_SIZE = 50;

    private final UserRepository users;
    private final SubscriptionRequestRepository requests;
    private final SubscriptionLifecycleService lifecycle;
    private final AdminQueryRepository queries;
    private final Clock clock;

    @Autowired
    public SubscriptionService(UserRepository users, SubscriptionRequestRepository requests,
                               SubscriptionLifecycleService lifecycle, AdminQueryRepository queries) {
        this(users, requests, lifecycle, queries, Clock.systemUTC());
    }

    SubscriptionService(UserRepository users, SubscriptionRequestRepository requests,
                        SubscriptionLifecycleService lifecycle, AdminQueryRepository queries, Clock clock) {
        this.users = users;
        this.requests = requests;
        this.lifecycle = lifecycle;
        this.queries = queries;
        this.clock = clock;
    }

    // =====================================================================================
    // User side. The owner is ALWAYS the authenticated user id passed in by the controller.
    // =====================================================================================

    @Transactional
    public MyRequestView submit(UUID userId, String message) {
        // Serialises concurrent submissions of the same user (works even without the partial unique index).
        users.lockById(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please log in again."));
        if (requests.existsByUserIdAndStatus(userId, SubscriptionRequestStatus.PENDING)) {
            throw conflict("You already have a Forma Pro request waiting for review.");
        }
        try {
            SubscriptionRequest r = requests.saveAndFlush(new SubscriptionRequest(userId, cleanText(message), clock.instant()));
            return MyRequestView.from(r);
        } catch (DataIntegrityViolationException e) { // the partial unique index, if two instances raced
            throw conflict("You already have a Forma Pro request waiting for review.");
        }
    }

    @Transactional(readOnly = true)
    public PageOf<MyRequestView> listMine(UUID userId, Integer page, Integer size) {
        Page<SubscriptionRequest> p = requests.findByUserId(userId, pageable(page, size, MAX_PAGE_SIZE));
        return toPage(p, MyRequestView::from);
    }

    @Transactional(readOnly = true)
    public MyRequestView getMine(UUID userId, UUID requestId) {
        // Another user's id is indistinguishable from an unknown id (404): no IDOR, no existence leak.
        return requests.findByIdAndUserId(requestId, userId).map(MyRequestView::from).orElseThrow(SubscriptionService::requestNotFound);
    }

    @Transactional
    public MyRequestView cancelMine(UUID userId, UUID requestId) {
        SubscriptionRequest r = requests.findByIdForUpdate(requestId)
                .filter(x -> x.getUserId().equals(userId))
                .orElseThrow(SubscriptionService::requestNotFound);
        if (!r.isPending()) throw conflict("This request is already " + r.getStatus().name().toLowerCase(Locale.ROOT) + ".");
        r.cancel(clock.instant());
        return MyRequestView.from(requests.save(r));
    }

    // =====================================================================================
    // Admin side (routes are under /api/admin/**).
    // =====================================================================================

    @Transactional(readOnly = true)
    public PageOf<AdminRequestView> adminList(String status, UUID userId, Integer page, Integer size) {
        SubscriptionRequestStatus st = null;
        if (status != null && !status.isBlank()) {
            try {
                st = SubscriptionRequestStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw AdminAnalyticsService.bad("status must be PENDING, APPROVED, REJECTED or CANCELLED.");
            }
        }
        var pageable = pageable(page, size, 100);
        Page<SubscriptionRequest> p;
        if (userId != null && st != null) p = requests.findByUserIdAndStatus(userId, st, pageable);
        else if (userId != null) p = requests.findByUserId(userId, pageable);
        else if (st != null) p = requests.findByStatus(st, pageable);
        else p = requests.findAll(pageable);
        Map<UUID, UserRow> byId = queries.users(p.getContent().stream().map(SubscriptionRequest::getUserId).collect(Collectors.toSet()));
        Instant now = clock.instant();
        return toPage(p, r -> AdminRequestView.from(r, brief(byId.get(r.getUserId()), r.getUserId(), now)));
    }

    @Transactional(readOnly = true)
    public AdminRequestView adminGet(UUID requestId) {
        SubscriptionRequest r = requests.findById(requestId).orElseThrow(SubscriptionService::requestNotFound);
        UserRow u = queries.user(r.getUserId()).orElse(null);
        return AdminRequestView.from(r, brief(u, r.getUserId(), clock.instant()));
    }

    @Transactional
    public AdminRequestView approve(UUID adminId, UUID requestId, ApproveBody body) {
        SubscriptionRequest r = lockedPendingRequest(requestId);
        refuseOwnRequest(adminId, r);
        Instant now = clock.instant();
        users.lockById(r.getUserId()).orElseThrow(SubscriptionService::userNotFound);
        User user = users.findById(r.getUserId()).orElseThrow(SubscriptionService::userNotFound);
        Instant newExpiry = extendedExpiry(user, body.expiresAt(), body.durationDays(), now);
        String note = cleanText(body.note());
        lifecycle.grantOrExtend(proGrant(user.getId(), SubscriptionTerm.Source.REQUEST_APPROVAL, newExpiry, adminId,
                Action.REQUEST_APPROVED, r.getId(), note, now));
        r.approve(adminId, note, newExpiry, now);
        requests.save(r);
        return AdminRequestView.from(r, brief(user, now));
    }

    @Transactional
    public AdminRequestView reject(UUID adminId, UUID requestId, RejectBody body) {
        SubscriptionRequest r = lockedPendingRequest(requestId);
        refuseOwnRequest(adminId, r);
        r.reject(adminId, cleanText(body == null ? null : body.note()), clock.instant());
        requests.save(r);
        return AdminRequestView.from(r, brief(queries.user(r.getUserId()).orElse(null), r.getUserId(), clock.instant()));
    }

    /** ACTIVATE (set Pro until a date, from now), EXTEND (add time to an existing Pro), DEACTIVATE. */
    @Transactional
    public AdminUserSubscriptionView changeSubscription(UUID adminId, UUID userId, SubscriptionChangeBody body) {
        Action action = switch (body.action().trim().toUpperCase(Locale.ROOT)) {
            case "ACTIVATE" -> Action.ACTIVATE;
            case "EXTEND" -> Action.EXTEND;
            case "DEACTIVATE" -> Action.DEACTIVATE;
            default -> throw AdminAnalyticsService.bad("action must be ACTIVATE, EXTEND or DEACTIVATE.");
        };
        Instant now = clock.instant();
        users.lockById(userId).orElseThrow(SubscriptionService::userNotFound);
        User user = users.findById(userId).orElseThrow(SubscriptionService::userNotFound);
        String note = cleanText(body.note());
        switch (action) {
            case ACTIVATE -> {
                requireExactlyOne(body.expiresAt(), body.durationDays());
                Instant expiry = body.expiresAt() != null
                        ? validFuture(body.expiresAt(), now)
                        : validFuture(now.plus(body.durationDays(), ChronoUnit.DAYS), now);
                lifecycle.activate(proGrant(userId, SubscriptionTerm.Source.ADMIN, expiry, adminId, Action.ACTIVATE, null, note, now));
            }
            case EXTEND -> {
                if (!user.hasStoredPaidPlan()) throw conflict("This user has no Forma Pro to extend. Use ACTIVATE.");
                requireExpectedExpiry(body.expectedExpiresAt(), user.getSubscriptionExpiresAt());
                lifecycle.extend(new SubscriptionLifecycleService.ExtensionCommand(userId,
                        extendedExpiry(user, body.expiresAt(), body.durationDays(), now), adminId, Action.EXTEND, null, note));
            }
            case DEACTIVATE -> {
                if (!user.hasStoredPaidPlan()) throw conflict("This user has no Forma Pro to deactivate.");
                lifecycle.deactivate(userId, adminId, note);
            }
            default -> throw new IllegalStateException();
        }
        return new AdminUserSubscriptionView(brief(user, now));
    }

    public record AdminUserSubscriptionView(UserBrief user) {}

    /**
     * Admin: start a MONTHLY or ANNUAL Forma Pro term (catalogue price snapshot, calendar end) through the central activation
     * service. Same semantics as ACTIVATE: an existing active term is ended (CANCELED = replaced) and kept in history.
     * Plan, price and dates are decided server-side; the body only names the plan and the interval.
     */
    @Transactional
    public TermChangeView activateTerm(UUID adminId, UUID userId, PlanTermBody body) {
        SubscriptionTerm.Interval interval = termInterval(body.billingInterval());
        Instant now = clock.instant();
        SubscriptionLifecycleService.Outcome o = lifecycle.activate(new SubscriptionLifecycleService.ActivationCommand(userId,
                PlanCodes.normalize(body.planCode()), interval, SubscriptionTerm.Source.ADMIN, now, null, adminId, Action.ACTIVATE, null, cleanText(body.note())));
        return TermChangeView.of(o, brief(users.findById(userId).orElseThrow(SubscriptionService::userNotFound), now));
    }

    /** Admin: switch an active subscription to another plan / interval through the lifecycle service (its rules: no proration, 409 if unchanged). */
    @Transactional
    public TermChangeView changePlan(UUID adminId, UUID userId, PlanTermBody body) {
        SubscriptionTerm.Interval interval = termInterval(body.billingInterval());
        Instant now = clock.instant();
        SubscriptionLifecycleService.Outcome o = lifecycle.changePlan(new SubscriptionLifecycleService.ChangeCommand(userId,
                PlanCodes.normalize(body.planCode()), interval, adminId, cleanText(body.note())));
        return TermChangeView.of(o, brief(users.findById(userId).orElseThrow(SubscriptionService::userNotFound), now));
    }

    private static SubscriptionTerm.Interval termInterval(String value) {
        try {
            SubscriptionTerm.Interval i = SubscriptionTerm.Interval.valueOf(value == null ? "" : value.trim().toUpperCase(Locale.ROOT));
            if (i != SubscriptionTerm.Interval.CUSTOM) return i;
        } catch (IllegalArgumentException ignored) {
            // falls through to the 400 below
        }
        throw AdminAnalyticsService.bad("billingInterval must be MONTHLY or ANNUAL.");
    }


    // =====================================================================================
    // Redemption codes (Milestone 2C-4B). Called ONLY by RedemptionCodeService, inside its transaction.
    // =====================================================================================

    /** Result of a redemption grant: the new expiry and whether it extended an active Forma Pro. */
    public record CodeGrant(Instant expiresAt, boolean extended) {}

    /**
     * Grants {@code durationDays} of Forma Pro for a redeemed code: from now when the user has no active Pro,
     * from the existing future expiry when Pro is active (never shortens). Writes the CODE_REDEEMED audit row from
     * the user's pre-change values and then updates the plan through {@link User#grantPro}, exactly like the
     * admin paths. Runs in the CALLER's transaction (MANDATORY): if anything later fails, the audit row and the plan
     * change roll back with the code redemption. The actor of the audit row is the redeeming user.
     *
     * Refusals (409, the transaction rolls back and the code stays unused): active Pro without an expiry (nothing
     * to extend; granting a date would shorten it) and a result beyond the ~5-year future limit.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public CodeGrant grantFromCode(UUID userId, int durationDays, UUID codeId, Instant now) {
        if (durationDays < 1 || durationDays > MAX_DURATION_DAYS) {
            throw new IllegalStateException("redemption code has an invalid duration");
        }
        users.lockById(userId).orElseThrow(SubscriptionService::userNotFound);
        User user = users.findById(userId).orElseThrow(SubscriptionService::userNotFound);
        Instant current = user.getSubscriptionExpiresAt();
        boolean active = user.hasStoredPaidPlan() && (current == null || current.isAfter(now));
        if (active && current == null) {
            throw conflict("Your Forma Pro does not have an end date, so this code was not used.");
        }
        Instant base = active ? current : now;
        Instant newExpiry = base.plus(durationDays, ChronoUnit.DAYS);
        if (newExpiry.isAfter(now.plus(MAX_FUTURE_DAYS, ChronoUnit.DAYS))) {
            throw conflict("This code would extend your Forma Pro beyond the maximum of about 5 years, so it was not used.");
        }
        lifecycle.grantOrExtend(proGrant(userId, SubscriptionTerm.Source.REDEMPTION, newExpiry, userId, Action.CODE_REDEEMED, null,
                "Redemption code " + codeId, now));
        return new CodeGrant(newExpiry, active);
    }

    // ----------------------------------- internals -----------------------------------

    private SubscriptionRequest lockedPendingRequest(UUID requestId) {
        SubscriptionRequest r = requests.findByIdForUpdate(requestId).orElseThrow(SubscriptionService::requestNotFound);
        if (!r.isPending()) {
            throw conflict("This request was already " + r.getStatus().name().toLowerCase(Locale.ROOT) + ".");
        }
        return r;
    }

    private static void refuseOwnRequest(UUID adminId, SubscriptionRequest r) {
        if (r.getUserId().equals(adminId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot decide your own request.");
        }
    }

    /** A custom-duration (day-based) Forma Pro grant: the existing admin / approval / redemption contracts. Plan is fixed server-side. */
    private static SubscriptionLifecycleService.ActivationCommand proGrant(UUID userId, SubscriptionTerm.Source source, Instant end,
                                                                          UUID actorId, Action action, UUID requestId, String note, Instant now) {
        return new SubscriptionLifecycleService.ActivationCommand(userId, PlanCodes.PRO, SubscriptionTerm.Interval.CUSTOM, source,
                now, end, actorId, action, requestId, note);
    }

    /**
     * New expiry for approve / EXTEND. Exactly one of explicit / days.
     * days: added to the current expiry while Pro is active, otherwise to now.
     * explicit: must be in the future and must not shorten an active subscription.
     */
    Instant extendedExpiry(User user, Instant explicit, Integer days, Instant now) {
        requireExactlyOne(explicit, days);
        boolean active = user.hasStoredPaidPlan()
                && (user.getSubscriptionExpiresAt() == null || user.getSubscriptionExpiresAt().isAfter(now));
        Instant current = user.getSubscriptionExpiresAt();
        if (explicit != null) {
            validFuture(explicit, now);
            if (active && (current == null || !explicit.isAfter(current))) {
                throw conflict("That date would shorten this user's current Forma Pro. Use ACTIVATE to replace it.");
            }
            return explicit;
        }
        if (days < 1 || days > MAX_DURATION_DAYS) throw AdminAnalyticsService.bad("durationDays must be between 1 and " + MAX_DURATION_DAYS + ".");
        if (active && current == null) {
            throw conflict("This user's Forma Pro has no expiry. Send an explicit expiresAt or use ACTIVATE.");
        }
        Instant base = active ? current : now;
        return validFuture(base.plus(days, ChronoUnit.DAYS), now);
    }

    /**
     * Duplicate-renewal guard (3C-3C). When the admin sends the expiry they saw, an EXTEND applies only if it is still the stored one;
     * a repeated or stale request (double click, retry, two admins) is a 409 and nothing changes. Absent = the original contract.
     * Compared at millisecond precision (JSON clients and the database differ in sub-millisecond digits).
     */
    private static void requireExpectedExpiry(Instant expected, Instant current) {
        if (expected == null) return;
        if (current == null || !expected.truncatedTo(ChronoUnit.MILLIS).equals(current.truncatedTo(ChronoUnit.MILLIS))) {
            throw conflict("This subscription changed since it was loaded (it may already have been renewed). Reload it and try again.");
        }
    }

    private static void requireExactlyOne(Instant explicit, Integer days) {
        if ((explicit == null) == (days == null)) {
            throw AdminAnalyticsService.bad("Send exactly one of expiresAt or durationDays.");
        }
    }

    private static Instant validFuture(Instant when, Instant now) {
        if (!when.isAfter(now)) throw AdminAnalyticsService.bad("The expiry must be in the future.");
        if (when.isAfter(now.plus(MAX_FUTURE_DAYS, ChronoUnit.DAYS))) {
            throw AdminAnalyticsService.bad("The expiry may be at most about 5 years from now.");
        }
        return when;
    }

    /** "ACTIVE" | "EXPIRED" | "NONE", from the stored plan/expiry (same rule as User.getEffectivePlan). Any paid tier counts. */
    public static String stateOf(String storedPlan, Instant expiresAt, Instant now) {
        if (!PlanCodes.isPaidTier(storedPlan)) return "NONE";
        return expiresAt == null || expiresAt.isAfter(now) ? "ACTIVE" : "EXPIRED";
    }

    static UserBrief brief(User u, Instant now) {
        String state = stateOf(u.getStoredPaidPlanCode(), u.getSubscriptionExpiresAt(), now);
        return new UserBrief(u.getId().toString(), u.getPublicId(), u.getName(), u.getEmail(),
                "ACTIVE".equals(state) ? u.getStoredPaidPlanCode() : "FREE", state, u.getSubscriptionExpiresAt());
    }

    static UserBrief brief(UserRow u, UUID fallbackId, Instant now) {
        if (u == null) return new UserBrief(fallbackId.toString(), null, null, null, "FREE", "NONE", null);
        String state = stateOf(u.subscriptionPlan(), u.subscriptionExpiresAt(), now);
        return new UserBrief(u.id().toString(), u.publicId(), u.name(), u.email(),
                "ACTIVE".equals(state) ? PlanCodes.normalize(u.subscriptionPlan()) : "FREE", state, u.subscriptionExpiresAt());
    }

    static PageRequest pageable(Integer page, Integer size, int max) {
        int p = page == null ? 0 : page;
        int s = size == null ? 20 : size;
        if (p < 0 || p > AdminAnalyticsService.MAX_PAGE) throw AdminAnalyticsService.bad("page is out of range.");
        if (s < 1 || s > max) throw AdminAnalyticsService.bad("size must be between 1 and " + max + ".");
        return PageRequest.of(p, s, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
    }

    static <T, R> PageOf<R> toPage(Page<T> p, java.util.function.Function<T, R> f) {
        return new PageOf<>(p.getContent().stream().map(f).toList(), p.getNumber(), p.getSize(),
                p.getTotalElements(), p.getTotalPages());
    }

    /** Trims; blank = null; over 500 characters = 400 (the DTOs also validate this). */
    static String cleanText(String s) {
        if (s == null) return null;
        String t = s.strip();
        if (t.isEmpty()) return null;
        if (t.length() > 500) throw AdminAnalyticsService.bad("Keep the text under 500 characters.");
        return t;
    }

    static ResponseStatusException conflict(String m) { return new ResponseStatusException(HttpStatus.CONFLICT, m); }
    static ResponseStatusException requestNotFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND, "We could not find that request."); }
    static ResponseStatusException userNotFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND, "We could not find that user."); }
}
