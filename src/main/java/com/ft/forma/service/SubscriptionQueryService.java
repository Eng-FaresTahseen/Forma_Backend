package com.ft.forma.service;

import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.dto.SubscriptionDtos.UserBrief;
import com.ft.forma.dto.SubscriptionManagementDtos.*;
import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.entity.subscription.SubscriptionTerm;
import com.ft.forma.repository.admin.AdminQueryRepository;
import com.ft.forma.repository.admin.AdminQueryRepository.UserRow;
import com.ft.forma.repository.subscription.SubscriptionAuditRepository;
import com.ft.forma.repository.subscription.SubscriptionTermRepository;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Read side of subscription management (Milestone 3C-3D). No business rule lives here and nothing is written: the effective plan
 * is the same rule as {@code User.getEffectivePlan()} ({@link SubscriptionService#stateOf}), history comes from the 3C-3A term
 * table and the audit trail from the existing {@code subscription_audit}. Every user-side method takes the id of the AUTHENTICATED
 * caller (supplied by the controller from the token, never from the request) and queries by it, so another user's data is not
 * reachable through these methods at all.
 */
@Service
public class SubscriptionQueryService {

    static final int ADMIN_MAX_PAGE_SIZE = 100;
    private static final int SEARCH_MAX_IDS = 500;
    private static final Pattern PLAN_CODE = Pattern.compile("[A-Za-z]{1,16}");

    private final SubscriptionTermRepository terms;
    private final SubscriptionAuditRepository audits;
    private final AdminQueryRepository queries;
    private final PlanCatalogueService catalogue;
    private final PlanEntitlementService entitlements;
    private final Clock clock;

    @Autowired
    public SubscriptionQueryService(SubscriptionTermRepository terms, SubscriptionAuditRepository audits, AdminQueryRepository queries,
                                    PlanCatalogueService catalogue, PlanEntitlementService entitlements) {
        this(terms, audits, queries, catalogue, entitlements, Clock.systemUTC());
    }

    SubscriptionQueryService(SubscriptionTermRepository terms, SubscriptionAuditRepository audits, AdminQueryRepository queries,
                             PlanCatalogueService catalogue, PlanEntitlementService entitlements, Clock clock) {
        this.terms = terms;
        this.audits = audits;
        this.queries = queries;
        this.catalogue = catalogue;
        this.entitlements = entitlements;
        this.clock = clock;
    }

    // ------------------------------------------ user side ------------------------------------------

    @Transactional(readOnly = true)
    public MySubscriptionView mine(UUID userId) {
        Instant now = clock.instant();
        UserRow u = queries.user(userId).orElseThrow(SubscriptionService::userNotFound);
        String state = SubscriptionService.stateOf(u.subscriptionPlan(), u.subscriptionExpiresAt(), now);
        boolean active = "ACTIVE".equals(state);
        String plan = active ? PlanCodes.normalize(u.subscriptionPlan()) : PlanCodes.FREE;
        UserTermView term = !active ? null
                : terms.findFirstByUserIdAndStatus(userId, SubscriptionTerm.Status.ACTIVE)
                        .map(t -> UserTermView.from(t, now)).orElse(null);
        return new MySubscriptionView(plan, planName(plan), state, active, u.subscriptionExpiresAt(), term, entitlementsOf(plan));
    }

    /** Entitlements of the caller's EFFECTIVE plan (an expired Pro gets the FREE plan's). */
    @Transactional(readOnly = true)
    public EntitlementsView myEntitlements(UUID userId) {
        UserRow u = queries.user(userId).orElseThrow(SubscriptionService::userNotFound);
        boolean active = "ACTIVE".equals(SubscriptionService.stateOf(u.subscriptionPlan(), u.subscriptionExpiresAt(), clock.instant()));
        return entitlementsOf(active ? PlanCodes.normalize(u.subscriptionPlan()) : PlanCodes.FREE);
    }

    @Transactional(readOnly = true)
    public PageOf<UserTermView> myHistory(UUID userId, Integer page, Integer size) {
        Instant now = clock.instant();
        Page<SubscriptionTerm> p = terms.findByUserId(userId, SubscriptionService.pageable(page, size, SubscriptionService.MAX_PAGE_SIZE));
        return SubscriptionService.toPage(p, t -> UserTermView.from(t, now));
    }

    // ------------------------------------------ admin side ------------------------------------------

    /**
     * Subscription terms, newest first. Filters (all optional, combined with AND): {@code status} ACTIVE | EXPIRED | CANCELED
     * (an ACTIVE term past its end counts as EXPIRED, like the response shows), {@code plan} code, {@code userId}, {@code q} text
     * contained in the user's email, name or public id.
     */
    @Transactional(readOnly = true)
    public PageOf<AdminSubscriptionView> adminList(String status, String plan, UUID userId, String q, Integer page, Integer size) {
        Instant now = clock.instant();
        SubscriptionTerm.Status st = parseStatus(status);
        String planCode = parsePlan(plan);
        String text = q == null || q.isBlank() ? null : q.strip();
        if (text != null && text.length() > 100) throw AdminAnalyticsService.bad("q must be at most 100 characters.");
        var pageable = SubscriptionService.pageable(page, size, ADMIN_MAX_PAGE_SIZE);

        List<UUID> matchedUsers = null;
        if (text != null) {
            matchedUsers = queries.userIdsMatching(text, SEARCH_MAX_IDS);
            if (matchedUsers.isEmpty()) return new PageOf<>(List.of(), pageable.getPageNumber(), pageable.getPageSize(), 0, 0);
        }
        final List<UUID> userIds = matchedUsers;
        Specification<SubscriptionTerm> spec = (root, query, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            Path<SubscriptionTerm.Status> statusPath = root.get("status");
            Path<Instant> end = root.get("currentPeriodEnd");
            if (st != null) {
                switch (st) {
                    case ACTIVE -> ps.add(cb.and(cb.equal(statusPath, SubscriptionTerm.Status.ACTIVE),
                            cb.or(cb.isNull(end), cb.greaterThan(end, now))));
                    case EXPIRED -> ps.add(cb.or(cb.equal(statusPath, SubscriptionTerm.Status.EXPIRED),
                            cb.and(cb.equal(statusPath, SubscriptionTerm.Status.ACTIVE), cb.lessThanOrEqualTo(end, now))));
                    case CANCELED -> ps.add(cb.equal(statusPath, SubscriptionTerm.Status.CANCELED));
                }
            }
            if (planCode != null) ps.add(cb.equal(root.get("planCode"), planCode));
            if (userId != null) ps.add(cb.equal(root.get("userId"), userId));
            if (userIds != null) ps.add(root.get("userId").in(userIds));
            return cb.and(ps.toArray(new Predicate[0]));
        };
        Page<SubscriptionTerm> p = terms.findAll(spec, pageable);
        Map<UUID, UserRow> byId = queries.users(p.getContent().stream().map(SubscriptionTerm::getUserId).collect(java.util.stream.Collectors.toSet()));
        return SubscriptionService.toPage(p, t -> AdminSubscriptionView.from(t,
                SubscriptionService.brief(byId.get(t.getUserId()), t.getUserId(), now), now));
    }

    /** One term with the audit rows that touched it (most recent first, at most 100). */
    @Transactional(readOnly = true)
    public AdminSubscriptionDetail adminDetail(UUID termId) {
        Instant now = clock.instant();
        SubscriptionTerm t = terms.findById(termId).orElseThrow(() ->
                new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND, "We could not find that subscription."));
        UserBrief user = SubscriptionService.brief(queries.user(t.getUserId()).orElse(null), t.getUserId(), now);
        List<AdminAuditView> trail = audits.findByTermIdOrderByCreatedAtDesc(termId, PageRequest.of(0, 100)).stream().map(AdminAuditView::from).toList();
        return new AdminSubscriptionDetail(AdminSubscriptionView.from(t, user, now), trail);
    }

    /** One user's complete audit trail, paged, most recent first (includes rows from before terms existed). 404 for an unknown user. */
    @Transactional(readOnly = true)
    public PageOf<AdminAuditView> adminUserAudit(UUID userId, Integer page, Integer size) {
        queries.user(userId).orElseThrow(SubscriptionService::userNotFound);
        return SubscriptionService.toPage(audits.findByUserId(userId, SubscriptionService.pageable(page, size, ADMIN_MAX_PAGE_SIZE)), AdminAuditView::from);
    }

    // ------------------------------------------ internals ------------------------------------------

    private EntitlementsView entitlementsOf(String plan) {
        String name = planName(plan);
        Optional<PlanAiEntitlement> e = entitlements.findEffective(plan);
        return e.map(x -> EntitlementsView.of(plan, name, x)).orElseGet(() -> EntitlementsView.none(plan, name));
    }

    private String planName(String plan) {
        return catalogue.find(plan).map(PlanDefinition::getDisplayName).orElse(plan);
    }

    private static SubscriptionTerm.Status parseStatus(String status) {
        if (status == null || status.isBlank()) return null;
        try {
            return SubscriptionTerm.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw AdminAnalyticsService.bad("status must be ACTIVE, EXPIRED or CANCELED.");
        }
    }

    private static String parsePlan(String plan) {
        if (plan == null || plan.isBlank()) return null;
        if (!PLAN_CODE.matcher(plan.strip()).matches()) throw AdminAnalyticsService.bad("plan is not a valid plan code.");
        return PlanCodes.normalize(plan.strip());
    }
}
