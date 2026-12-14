package com.ft.forma.service;

import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.entity.subscription.SubscriptionAudit;
import com.ft.forma.entity.subscription.SubscriptionAudit.Action;
import com.ft.forma.entity.subscription.SubscriptionTerm;
import com.ft.forma.entity.subscription.SubscriptionTerm.Interval;
import com.ft.forma.entity.subscription.SubscriptionTerm.Source;
import com.ft.forma.entity.subscription.SubscriptionTerm.Status;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.subscription.SubscriptionAuditRepository;
import com.ft.forma.repository.subscription.SubscriptionTermRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Central application-level service for activating an authorized subscription (Milestone 3C-3B1).
 *
 * <p>Validates the target user, plan catalogue state, source eligibility, billing interval, and absence of
 * conflicting active subscriptions; then atomically creates the {@link SubscriptionTerm} (with historical
 * catalogue price snapshot), updates {@code users.subscription_plan / subscription_expires_at} via
 * {@link User#grantPro(Instant)}, and writes a {@link SubscriptionAudit} record under a {@code FOR UPDATE}
 * user row lock.
 */
@Service
public class SubscriptionActivationService {

    private final UserRepository users;
    private final PlanCatalogueService catalogue;
    private final SubscriptionTermService termService;
    private final SubscriptionTermRepository terms;
    private final SubscriptionAuditRepository audits;
    private final Clock clock;

    @Autowired
    public SubscriptionActivationService(UserRepository users,
                                         PlanCatalogueService catalogue,
                                         SubscriptionTermService termService,
                                         SubscriptionTermRepository terms,
                                         SubscriptionAuditRepository audits) {
        this(users, catalogue, termService, terms, audits, Clock.systemUTC());
    }

    SubscriptionActivationService(UserRepository users,
                                  PlanCatalogueService catalogue,
                                  SubscriptionTermService termService,
                                  SubscriptionTermRepository terms,
                                  SubscriptionAuditRepository audits,
                                  Clock clock) {
        this.users = users;
        this.catalogue = catalogue;
        this.termService = termService;
        this.terms = terms;
        this.audits = audits;
        this.clock = clock;
    }

    /**
     * Trusted internal instruction for activating a subscription. Never populated directly from untrusted client
     * price/duration/target-user fields.
     */
    public record ActivationRequest(
            UUID userId,
            String planCode,
            Interval billingInterval,
            Source source,
            Instant effectiveStart,
            Instant customExpiresAt,
            UUID actorId,
            UUID requestId,
            String note
    ) {
        public ActivationRequest(UUID userId, String planCode, Interval billingInterval, Source source) {
            this(userId, planCode, billingInterval, source, null, null, userId, null, null);
        }
    }

    public record ActivationResult(
            SubscriptionTerm term,
            SubscriptionAudit audit,
            Instant effectiveExpiresAt
    ) {}

    /**
     * Atomically activates an authorized subscription for the target user.
     */
    @Transactional
    public ActivationResult activateSubscription(ActivationRequest request) {
        if (request == null) throw bad("Activation request is required.");
        if (request.userId() == null) throw bad("Target user ID is required.");
        if (request.billingInterval() == null) throw bad("Billing interval is required.");
        if (request.source() == null) throw bad("Activation source is required.");

        Instant now = clock.instant();

        // 1. Lock user row first to serialize concurrent activations for the same user, then load user.
        users.lockById(request.userId()).orElseThrow(SubscriptionActivationService::userNotFound);
        User user = users.findById(request.userId()).orElseThrow(SubscriptionActivationService::userNotFound);

        // 2-5. Validate plan existence, active status (rejects inactive MAX), source eligibility, and interval.
        PlanDefinition plan = validatePlanAndEligibility(request);

        // 6. Prevent conflicting active subscriptions.
        ensureNoConflictingActiveSubscription(user, now);

        // 7. Build the term (calendar arithmetic + catalogue price snapshot for MONTHLY/ANNUAL; explicit end for CUSTOM).
        Instant start = request.effectiveStart() != null ? request.effectiveStart() : now;
        SubscriptionTerm term = createTerm(user.getId(), plan.getCode(), request.billingInterval(),
                request.source(), start, request.customExpiresAt());

        try {
            term = terms.saveAndFlush(term);
        } catch (DataIntegrityViolationException e) {
            throw conflict("User already has an active subscription.");
        }

        // 8. Capture pre-change state for audit, then update the user's effective subscription state.
        String previousPlan = user.hasStoredPro() ? PlanCodes.PRO : PlanCodes.FREE;
        Instant previousExpiresAt = user.getSubscriptionExpiresAt();
        Instant newExpiresAt = term.getCurrentPeriodEnd();

        user.grantPro(newExpiresAt);
        users.save(user);

        // 9. Write the corresponding subscription audit record in the same transaction.
        UUID actorId = request.actorId() != null ? request.actorId() : user.getId();
        String note = SubscriptionService.cleanText(request.note());
        SubscriptionAudit audit = new SubscriptionAudit(
                user.getId(),
                actorId,
                auditActionFor(request.source()),
                previousPlan,
                previousExpiresAt,
                plan.getCode(),
                newExpiresAt,
                request.requestId(),
                note,
                now
        );
        audit = audits.save(audit);

        return new ActivationResult(term, audit, newExpiresAt);
    }

    private PlanDefinition validatePlanAndEligibility(ActivationRequest request) {
        PlanDefinition plan = catalogue.find(request.planCode())
                .orElseThrow(() -> bad("Unknown subscription plan."));

        if (!plan.isActive()) {
            // Rejects MAX while inactive (and any other inactive plan).
            throw bad("The requested subscription plan is not active.");
        }
        if (PlanCodes.FREE.equals(plan.getCode())) {
            throw bad("FREE cannot be activated as a subscription.");
        }

        Source source = request.source();
        if (source == Source.LEGACY) {
            throw bad("LEGACY is not an authorized activation source.");
        }
        if (source == Source.PURCHASE && !plan.isAvailableForPurchase()) {
            throw bad("The requested subscription plan is not available for purchase.");
        }

        Interval interval = request.billingInterval();
        switch (interval) {
            case MONTHLY -> {
                if (request.customExpiresAt() != null) {
                    throw bad("Custom expiration is not allowed for MONTHLY subscriptions.");
                }
                if (plan.getMonthlyPrice() == null) {
                    throw bad("The requested plan does not support MONTHLY billing.");
                }
            }
            case ANNUAL -> {
                if (request.customExpiresAt() != null) {
                    throw bad("Custom expiration is not allowed for ANNUAL subscriptions.");
                }
                if (plan.getAnnualPrice() == null) {
                    throw bad("The requested plan does not support ANNUAL billing.");
                }
            }
            case CUSTOM -> {
                if (source == Source.PURCHASE) {
                    throw bad("PURCHASE activations do not support CUSTOM billing intervals.");
                }
                if (request.customExpiresAt() == null) {
                    throw bad("Custom expiration is required for CUSTOM billing intervals.");
                }
            }
        }
        return plan;
    }

    private void ensureNoConflictingActiveSubscription(User user, Instant now) {
        terms.findFirstByUserIdAndStatus(user.getId(), Status.ACTIVE).ifPresent(existing -> {
            Instant end = existing.getCurrentPeriodEnd();
            if (end == null || end.isAfter(now)) {
                throw conflict("User already has an active subscription.");
            }
            // Stale ACTIVE row whose period already ended (no expiration scheduler yet): mark EXPIRED before inserting.
            existing.markExpired(now);
            terms.saveAndFlush(existing);
        });

        boolean userHasActivePro = user.hasStoredPro()
                && (user.getSubscriptionExpiresAt() == null || user.getSubscriptionExpiresAt().isAfter(now));
        if (userHasActivePro) {
            throw conflict("User already has an active subscription.");
        }
    }

    private SubscriptionTerm createTerm(UUID userId, String planCode, Interval interval,
                                        Source source, Instant start, Instant customExpiresAt) {
        try {
            return switch (interval) {
                case MONTHLY, ANNUAL -> termService.newTerm(userId, planCode, interval, source, start);
                case CUSTOM -> termService.newCustomTerm(userId, planCode, source, start, customExpiresAt);
            };
        } catch (IllegalArgumentException e) {
            throw bad(Objects.requireNonNullElse(e.getMessage(), "Invalid subscription term parameters."));
        }
    }

    private static Action auditActionFor(Source source) {
        return switch (source) {
            case ADMIN, PURCHASE -> Action.ACTIVATE;
            case REQUEST_APPROVAL -> Action.REQUEST_APPROVED;
            case REDEMPTION -> Action.CODE_REDEEMED;
            case LEGACY -> throw bad("LEGACY is not an authorized activation source.");
        };
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private static ResponseStatusException userNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "We could not find that user.");
    }
}
