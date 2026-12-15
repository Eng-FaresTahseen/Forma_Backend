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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

/**
 * The single application-level path that starts, extends, changes and ends a subscription (Milestone 3C-3B).
 *
 * Plans: FREE is the absence of a subscription. A subscription is of a PAID tier (PRO, or MAX = the internal top tier). The tier is
 * always read from the catalogue and the term, never from a client; a plan that is not purchasable (MAX) can only be granted by an
 * administrator (source ADMIN). Nothing here compares against a particular tier except through {@link PlanCodes}.
 *
 * It writes, in the CALLER's transaction (propagation MANDATORY, so a failure anywhere rolls back everything, including a
 * redemption-code state change): the {@code subscription_term} row, the effective plan on the user row
 * ({@code users.subscription_plan / subscription_expires_at}, still the source of the effective plan) and the
 * {@code subscription_audit} row. Callers (admin approval, admin change, redemption) are already authorised and have
 * already decided the date; this service never trusts a client for the plan, price, term or target user, and it never treats a
 * request as a payment (source PURCHASE is refused until a payment milestone exists). There is no controller for it.
 *
 * Concurrency: every operation takes the user row lock ({@code users.lockById}) first; the partial unique index
 * {@code uk_subterm_one_active} is the backstop. A superseded term is flushed BEFORE the new one is inserted, because Hibernate
 * would otherwise run the INSERT before the UPDATE and the unique index would reject it.
 */
@Service
public class SubscriptionLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionLifecycleService.class);

    /** Actor recorded on audit rows written by the system itself (the expiry sweep). Not a user; the audit table has no FK on actor_id. */
    public static final UUID SYSTEM_ACTOR = new UUID(0L, 0L);

    /** Start (or replace with) a term. {@code customEnd} is required for CUSTOM and forbidden for MONTHLY / ANNUAL. */
    public record ActivationCommand(UUID userId, String planCode, Interval interval, Source source, Instant start,
                                    Instant customEnd, UUID actorId, Action auditAction, UUID requestId, String note) {}

    /** Extend the active term to {@code newEnd}, or by one more billing period of that term when {@code newEnd} is null. */
    public record ExtensionCommand(UUID userId, Instant newEnd, UUID actorId, Action auditAction, UUID requestId, String note) {}

    /** Switch an active subscription to another plan / interval, effective immediately (no proration). */
    public record ChangeCommand(UUID userId, String newPlanCode, Interval newInterval, UUID actorId, String note) {}

    /** What was written. Price/currency are the snapshot of the term (null for a custom-duration term). */
    public record Outcome(UUID termId, String planCode, Interval interval, Source source, Instant periodStart, Instant periodEnd,
                          BigDecimal priceAmount, String priceCurrency, boolean extended, boolean replacedPrevious) {
        static Outcome of(SubscriptionTerm t, boolean extended, boolean replaced) {
            return new Outcome(t.getId(), t.getPlanCode(), t.getBillingInterval(), t.getSource(), t.getCurrentPeriodStart(),
                    t.getCurrentPeriodEnd(), t.getPriceAmount(), t.getPriceCurrency(), extended, replaced);
        }
    }

    private final UserRepository users;
    private final SubscriptionAuditRepository audits;
    private final SubscriptionTermRepository terms;
    private final SubscriptionTermService termService;
    private final Clock clock;

    @Autowired
    public SubscriptionLifecycleService(UserRepository users, SubscriptionAuditRepository audits,
                                        SubscriptionTermRepository terms, SubscriptionTermService termService) {
        this(users, audits, terms, termService, Clock.systemUTC());
    }

    SubscriptionLifecycleService(UserRepository users, SubscriptionAuditRepository audits,
                                 SubscriptionTermRepository terms, SubscriptionTermService termService, Clock clock) {
        this.users = users;
        this.audits = audits;
        this.terms = terms;
        this.termService = termService;
        this.clock = clock;
    }

    // ------------------------------------------ A. activate ------------------------------------------

    /**
     * Starts a new term from {@code start} (default now; never in the future). Any ACTIVE term of the user is ended first
     * (EXPIRED if its end has passed, otherwise CANCELED = replaced) and stays in the history. This is the admin ACTIVATE
     * semantics: the new term replaces the old one.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Outcome activate(ActivationCommand c) {
        return begin(c, clock.instant());
    }

    /**
     * For flows that "add time": approval of a request and redemption of a code. A user with an active Pro gets that term
     * EXTENDED to {@code customEnd} (never shortened); otherwise a new term starts. The plan is validated either way.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Outcome grantOrExtend(ActivationCommand c) {
        Instant now = clock.instant();
        requireGrantable(c);
        User user = lockedUser(c.userId());
        if (isActive(user, now)) {
            // "Add time" never silently moves someone to (or extends) a different tier: a Pro code on an active Max is a 409.
            if (!PlanCodes.normalize(c.planCode()).equals(user.getStoredPaidPlanCode())) {
                throw SubscriptionService.conflict("This user already has an active subscription on a different plan. "
                        + "An administrator can change the plan instead.");
            }
            return doExtend(user, c.customEnd(), c.actorId(), c.auditAction(), c.requestId(), c.note(), now);
        }
        return doBegin(user, c, now);
    }

    // ------------------------------------------ B. change plan ------------------------------------------

    /**
     * Policy (no payments exist, so no proration or credit is invented): the change takes effect now; the current term is
     * CANCELED (kept in history, recorded end unchanged), a new term starts now with a fresh full period and a fresh catalogue
     * price snapshot, and the remaining time of the old term is not carried over. Same plan + same interval is a 409; FREE is
     * reached through {@link #deactivate}; an inactive plan (MAX) is refused.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Outcome changePlan(ChangeCommand c) {
        Instant now = clock.instant();
        String target = PlanCodes.normalize(c.newPlanCode());
        if (PlanCodes.FREE.equals(target)) throw AdminAnalyticsService.bad("Use deactivate to return a user to the free plan.");
        if (c.newInterval() == null || c.newInterval() == Interval.CUSTOM) {
            throw AdminAnalyticsService.bad("A plan change needs a MONTHLY or ANNUAL billing interval.");
        }
        requirePlan(c.newPlanCode(), Source.ADMIN);   // a plan change is always an administrator action
        User user = lockedUser(c.userId());
        if (!isActive(user, now)) throw SubscriptionService.conflict("This user has no active subscription to change. Use activate.");
        SubscriptionTerm current = activeTermOrLegacy(user, now);
        if (PlanCodes.normalize(current.getPlanCode()).equals(target) && current.getBillingInterval() == c.newInterval()) {
            throw SubscriptionService.conflict("The user is already on that plan and billing interval.");
        }
        return doBegin(user, new ActivationCommand(c.userId(), c.newPlanCode(), c.newInterval(), Source.ADMIN, now, null,
                c.actorId(), Action.PLAN_CHANGED, null, c.note()), now);
    }

    // ------------------------------------------ C. extend ------------------------------------------

    /**
     * Extends the ACTIVE term (409 when the user has no active Pro). The term keeps its start, plan, interval, source and price
     * snapshot; only its end moves later, and the audit row keeps the previous and new end. With {@code newEnd == null} the end
     * moves by one calendar period of the term's interval from the anchor (31 Jan anchor: 28 Feb -> 31 Mar). AI allowances are not touched.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Outcome extend(ExtensionCommand c) {
        Instant now = clock.instant();
        User user = lockedUser(c.userId());
        return doExtend(user, c.newEnd(), c.actorId(), c.auditAction(), c.requestId(), c.note(), now);
    }

    // ------------------------------------------ D. deactivate ------------------------------------------

    /** Admin DEACTIVATE: the active term is ended (CANCELED, or EXPIRED if its end passed), the user returns to FREE, audited. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deactivate(UUID userId, UUID actorId, String note) {
        Instant now = clock.instant();
        User user = lockedUser(userId);
        if (!user.hasStoredPaidPlan()) throw SubscriptionService.conflict("This user has no Forma Pro to deactivate.");
        Optional<SubscriptionTerm> active = terms.findFirstByUserIdAndStatus(userId, Status.ACTIVE);
        audit(user, actorId, Action.DEACTIVATE, null, PlanCodes.FREE, null, active.orElse(null), note, now);
        active.ifPresent(t -> closeTerm(t, now));
        user.revokePro();
        users.save(user);
    }

    // ------------------------------------------ E. expire (3C-3C) ------------------------------------------

    /**
     * Closes what has run out, for ONE user, and does nothing else: it never grants, extends or renews anything and never
     * creates a term, so no payment or authorisation is needed or implied. Everything is decided AFTER the user row lock, so a
     * concurrent extend / activate / redemption or a second sweep is serialised and the loser sees the new state.
     *
     * <ul>
     *   <li>An ACTIVE term whose end has been reached (end &lt;= now, UTC instants) becomes EXPIRED; its recorded end is kept.</li>
     *   <li>A stored Pro whose expiry has been reached is cleared ({@code users.revokePro}): that is the FREE state
     *       (no FREE term or row exists, so none can be duplicated).</li>
     *   <li>Fail closed (3C-3E1): if only one side has ended, the other is brought to FREE with it, so the term and the user row
     *       never disagree after the sweep and no paid access outlives the term or the row.</li>
     *   <li>One {@code EXPIRED} audit row per effective change. Nothing due = no write at all, so repeating is harmless.</li>
     * </ul>
     * Entitlements read {@code User.getEffectivePlan()}, which already ignores an expired plan; this keeps the stored data in step.
     *
     * @return true when this call changed something
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean expireIfDue(UUID userId) {
        Instant now = clock.instant();
        if (users.lockById(userId).isEmpty()) return false;
        User user = users.findById(userId).orElse(null);
        if (user == null) return false;
        Optional<SubscriptionTerm> active = terms.findFirstByUserIdAndStatus(userId, Status.ACTIVE);
        Instant termEnd = active.map(SubscriptionTerm::getCurrentPeriodEnd).orElse(null);
        boolean termDue = termEnd != null && !termEnd.isAfter(now);
        Instant stored = user.getSubscriptionExpiresAt();
        boolean rowDue = user.hasStoredPaidPlan() && stored != null && !stored.isAfter(now);
        if (!termDue && !rowDue) return false;

        // 3C-3E1, fail closed: whichever side ended first, both records are brought to FREE in this one transaction. A still-valid ACTIVE
        // term next to an ended user row is expired with it; an ended term next to a row that still says Pro clears the row. A user has at
        // most ONE active term (uk_subterm_one_active) and it is this one, so there is no other valid subscription to keep. A user with a
        // valid row and no due term is never reached here (nothing due above).
        SubscriptionTerm term = active.orElse(null);
        boolean reconciled = (term != null && !termDue) || (termDue && user.hasStoredPaidPlan() && !rowDue);
        String endedPlan = user.hasStoredPaidPlan() ? user.getStoredPaidPlanCode()
                : term != null ? PlanCodes.normalize(term.getPlanCode()) : PlanCodes.PRO;
        audits.save(new SubscriptionAudit(userId, SYSTEM_ACTOR, Action.EXPIRED, endedPlan, termDue ? termEnd : stored,
                PlanCodes.FREE, null, null,
                reconciled ? "Subscription period ended; subscription records were reconciled." : "Subscription period ended.", now,
                term == null ? null : term.getId(),
                term == null ? null : term.getBillingInterval().name(),
                term == null ? null : term.getPriceAmount(),
                term == null ? null : term.getPriceCurrency()));
        if (term != null) {
            term.expire(now);
            terms.saveAndFlush(term);
        }
        if (user.hasStoredPaidPlan()) {
            user.revokePro();
            users.save(user);
        }
        if (reconciled) log.info("Reconciled subscription records for user {} to FREE.", userId);
        return true;
    }

    // ------------------------------------------ internals ------------------------------------------

    private Outcome begin(ActivationCommand c, Instant now) {
        requireGrantable(c);
        return doBegin(lockedUser(c.userId()), c, now);
    }

    private Outcome doBegin(User user, ActivationCommand c, Instant now) {
        SubscriptionTerm term = buildTerm(c, now);
        audit(user, c.actorId(), c.auditAction(), c.requestId(), PlanCodes.normalize(term.getPlanCode()), term.getCurrentPeriodEnd(), term, c.note(), now);
        Optional<SubscriptionTerm> prior = terms.findFirstByUserIdAndStatus(user.getId(), Status.ACTIVE);
        prior.ifPresent(t -> closeTerm(t, now));        // flushed here, before the new ACTIVE row is inserted
        terms.save(term);
        user.grantPlan(term.getPlanCode(), term.getCurrentPeriodEnd());
        users.save(user);
        return Outcome.of(term, false, prior.isPresent());
    }

    private Outcome doExtend(User user, Instant requestedEnd, UUID actorId, Action action, UUID requestId, String note, Instant now) {
        if (!isActive(user, now)) throw SubscriptionService.conflict("This user has no active Forma Pro to extend.");
        SubscriptionTerm term = activeTermOrLegacy(user, now);
        Instant newEnd;
        try {
            newEnd = requestedEnd != null ? requestedEnd : termService.nextPeriodEnd(term);
        } catch (IllegalArgumentException e) {
            throw AdminAnalyticsService.bad(e.getMessage());
        }
        if (term.getCurrentPeriodEnd() == null) {
            throw SubscriptionService.conflict("This Forma Pro has no end date, so there is nothing to extend.");
        }
        if (!newEnd.isAfter(term.getCurrentPeriodEnd())) {
            throw SubscriptionService.conflict("The new end must be later than the current end (or the subscription records are out of sync; use activate).");
        }
        requireNotTooFar(newEnd, now);
        audit(user, actorId, action, requestId, PlanCodes.normalize(term.getPlanCode()), newEnd, term, note, now);
        term.extendTo(newEnd, now);
        terms.save(term);
        user.grantPlan(term.getPlanCode(), newEnd);
        users.save(user);
        return Outcome.of(term, true, false);
    }

    private SubscriptionTerm buildTerm(ActivationCommand c, Instant now) {
        Instant start = c.start() == null ? now : c.start();
        if (start.isAfter(now)) throw AdminAnalyticsService.bad("A subscription cannot start in the future.");
        String code = PlanCodes.normalize(c.planCode());
        SubscriptionTerm t;
        try {
            if (c.interval() == Interval.CUSTOM) {
                if (c.customEnd() == null) throw new IllegalArgumentException("A custom term needs an end date.");
                t = termService.newCustomTerm(c.userId(), code, c.source(), start, c.customEnd());
            } else {
                if (c.customEnd() != null) throw new IllegalArgumentException("A monthly or annual term takes no custom end date.");
                t = termService.newTerm(c.userId(), code, c.interval(), c.source(), start);
            }
        } catch (IllegalArgumentException e) {
            throw AdminAnalyticsService.bad(e.getMessage());
        }
        if (!t.getCurrentPeriodEnd().isAfter(now)) throw AdminAnalyticsService.bad("The term would already be over.");
        requireNotTooFar(t.getCurrentPeriodEnd(), now);
        return t;
    }

    /** Plan exists, is active and is a paid tier; interval and source are valid for an application-level grant. */
    private void requireGrantable(ActivationCommand c) {
        if (c.interval() == null) throw AdminAnalyticsService.bad("A billing interval is required.");
        if (c.source() == null || c.source() == Source.PURCHASE || c.source() == Source.LEGACY) {
            throw AdminAnalyticsService.bad("This activation source is not allowed.");   // no payments yet; LEGACY is backfill-only
        }
        if (c.auditAction() == null) throw AdminAnalyticsService.bad("An audit action is required.");
        requirePlan(c.planCode(), c.source());
    }

    /**
     * The plan must exist, be ACTIVE in the catalogue and be a paid tier (FREE is reached through deactivate). A plan that is not
     * purchasable (the internal MAX tier) is grantable by an administrator only: requests, redemption codes and any future
     * self-service path cannot hand it out. An inactive plan stays refused.
     */
    private void requirePlan(String planCode, Source source) {
        PlanDefinition plan;
        try {
            plan = termService.requireActivePlan(planCode);                 // unknown / inactive plan
        } catch (IllegalArgumentException e) {
            throw AdminAnalyticsService.bad(e.getMessage());
        }
        if (!PlanCodes.isPaidTier(plan.getCode())) throw AdminAnalyticsService.bad("Only a paid plan can be activated.");
        if (!plan.isPurchasable() && source != Source.ADMIN) {
            throw AdminAnalyticsService.bad("This plan can only be assigned by an administrator.");
        }
    }

    private static void requireNotTooFar(Instant end, Instant now) {
        if (end.isAfter(now.plus(SubscriptionService.MAX_FUTURE_DAYS, ChronoUnit.DAYS))) {
            throw AdminAnalyticsService.bad("The subscription end may be at most about 5 years from now.");
        }
    }

    private static boolean isActive(User u, Instant now) {
        Instant exp = u.getSubscriptionExpiresAt();
        return u.hasStoredPaidPlan() && (exp == null || exp.isAfter(now));
    }

    /**
     * The user's ACTIVE term. If the user row says Pro but no term exists (a grant made between migration 018 and this release),
     * a LEGACY custom term mirroring the row is created, so the history stays consistent. Re-running migration 018 does the same.
     */
    private SubscriptionTerm activeTermOrLegacy(User user, Instant now) {
        Optional<SubscriptionTerm> active = terms.findFirstByUserIdAndStatus(user.getId(), Status.ACTIVE);
        if (active.isPresent()) return active.get();
        SubscriptionTerm legacy = new SubscriptionTerm(user.getId(), user.getStoredPaidPlanCode(), Interval.CUSTOM, Status.ACTIVE, Source.LEGACY,
                now, now, user.getSubscriptionExpiresAt(), now, null, null, now);
        terms.saveAndFlush(legacy);
        return legacy;
    }

    private void closeTerm(SubscriptionTerm t, Instant now) {
        if (t.getCurrentPeriodEnd() != null && !t.getCurrentPeriodEnd().isAfter(now)) t.expire(now); else t.cancel(now);
        terms.saveAndFlush(t);
    }

    private User lockedUser(UUID userId) {
        users.lockById(userId).orElseThrow(SubscriptionService::userNotFound);
        return users.findById(userId).orElseThrow(SubscriptionService::userNotFound);
    }

    /** Audit row from the user's CURRENT (pre-change) stored values plus the term metadata. Never contains a code or credentials. */
    private void audit(User user, UUID actorId, Action action, UUID requestId, String newPlan, Instant newExpiry,
                       SubscriptionTerm term, String note, Instant now) {
        audits.save(new SubscriptionAudit(user.getId(), actorId, action,
                user.hasStoredPaidPlan() ? user.getStoredPaidPlanCode() : PlanCodes.FREE, user.getSubscriptionExpiresAt(),
                newPlan, newExpiry, requestId, note, now,
                term == null ? null : term.getId(),
                term == null ? null : term.getBillingInterval().name(),
                term == null ? null : term.getPriceAmount(),
                term == null ? null : term.getPriceCurrency()));
    }
}
