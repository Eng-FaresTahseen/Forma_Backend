package com.ft.forma.dto;

import com.ft.forma.dto.SubscriptionDtos.UserBrief;
import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.entity.subscription.SubscriptionAudit;
import com.ft.forma.entity.subscription.SubscriptionTerm;
import com.ft.forma.service.SubscriptionLifecycleService.Outcome;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Subscription management API shapes (Milestone 3C-3D). Plain records: no JPA entity is ever serialised, no password hash,
 * token or profile data appears, and the user-side shapes never carry an actor (admin) id or internal notes.
 */
public final class SubscriptionManagementDtos {
    private SubscriptionManagementDtos() {}

    /** The status a client should show: an ACTIVE term whose end has been reached reads EXPIRED even before the sweep has run. */
    public static String displayStatus(SubscriptionTerm.Status stored, Instant periodEnd, Instant now) {
        if (stored == SubscriptionTerm.Status.ACTIVE && periodEnd != null && !periodEnd.isAfter(now)) return "EXPIRED";
        return stored.name();
    }

    // ------------------------------------------ user side (GET only, always the caller's own data) ------------------------------------------

    /** One subscription term of the caller (history entry / current term). */
    public record UserTermView(String id, String plan, String billingInterval, String status, String source,
                               Instant startedAt, Instant periodStart, Instant periodEnd, Instant canceledAt,
                               BigDecimal priceAmount, String priceCurrency) {
        public static UserTermView from(SubscriptionTerm t, Instant now) {
            return new UserTermView(t.getId().toString(), PlanCodes.normalize(t.getPlanCode()), t.getBillingInterval().name(),
                    displayStatus(t.getStatus(), t.getCurrentPeriodEnd(), now), t.getSource().name(), t.getStartedAt(),
                    t.getCurrentPeriodStart(), t.getCurrentPeriodEnd(), t.getCanceledAt(), t.getPriceAmount(), t.getPriceCurrency());
        }
    }

    public record FeatureAccessView(String coach, String workoutPlan, String nutritionPlan, String foodImage) {}

    /** What a plan grants. Token limits are per calendar month. The internal USD cost budget is deliberately not exposed. */
    public record EntitlementsView(String plan, String planName, boolean enabled, long monthlyTotalTokens,
                                   Long monthlyInputTokens, Long monthlyOutputTokens, FeatureAccessView features) {
        public static EntitlementsView of(String plan, String planName, PlanAiEntitlement e) {
            return new EntitlementsView(plan, planName, e.isEnabled(), e.getMonthlyTotalTokens(), e.getMonthlyInputTokens(),
                    e.getMonthlyOutputTokens(), new FeatureAccessView(e.getCoachAccess().name(), e.getWorkoutPlanAccess().name(),
                    e.getNutritionPlanAccess().name(), e.getFoodImageAccess().name()));
        }

        /** A plan with no effective entitlement row: everything denied. */
        public static EntitlementsView none(String plan, String planName) {
            return new EntitlementsView(plan, planName, false, 0, null, null, new FeatureAccessView("DISABLED", "DISABLED", "DISABLED", "DISABLED"));
        }
    }

    /**
     * GET /api/subscription. {@code plan} is the EFFECTIVE plan (FREE once a Pro has expired). {@code state}: ACTIVE (paid, running),
     * EXPIRED (a Pro that has ended) or NONE (never had one). {@code expiresAt} null with state ACTIVE = no end date.
     */
    public record MySubscriptionView(String plan, String planName, String state, boolean active, Instant expiresAt,
                                     UserTermView term, EntitlementsView entitlements) {}

    // ------------------------------------------ admin side ------------------------------------------

    public record AdminSubscriptionView(String id, String userId, UserBrief user, String plan, String billingInterval, String status,
                                        String source, Instant startedAt, Instant periodStart, Instant periodEnd, Instant activatedAt,
                                        Instant canceledAt, BigDecimal priceAmount, String priceCurrency, Instant createdAt, Instant updatedAt) {
        public static AdminSubscriptionView from(SubscriptionTerm t, UserBrief user, Instant now) {
            return new AdminSubscriptionView(t.getId().toString(), t.getUserId().toString(), user, PlanCodes.normalize(t.getPlanCode()),
                    t.getBillingInterval().name(), displayStatus(t.getStatus(), t.getCurrentPeriodEnd(), now), t.getSource().name(),
                    t.getStartedAt(), t.getCurrentPeriodStart(), t.getCurrentPeriodEnd(), t.getActivatedAt(), t.getCanceledAt(),
                    t.getPriceAmount(), t.getPriceCurrency(), t.getCreatedAt(), t.getUpdatedAt());
        }
    }

    /** One audit row: who (actorId; all zeros = the system expiry sweep), what, to whom, which term, when. Never a code or credential. */
    public record AdminAuditView(String id, String userId, String actorId, String action, String termId, String billingInterval,
                                 String previousPlan, Instant previousExpiresAt, String newPlan, Instant newExpiresAt,
                                 BigDecimal priceAmount, String priceCurrency, String requestId, String note, Instant createdAt) {
        public static AdminAuditView from(SubscriptionAudit a) {
            return new AdminAuditView(a.getId().toString(), a.getUserId().toString(), a.getActorId().toString(), a.getAction().name(),
                    a.getTermId() == null ? null : a.getTermId().toString(), a.getBillingInterval(),
                    PlanCodes.normalize(a.getPreviousPlan()), a.getPreviousExpiresAt(), PlanCodes.normalize(a.getNewPlan()),
                    a.getNewExpiresAt(), a.getPriceAmount(), a.getPriceCurrency(),
                    a.getRequestId() == null ? null : a.getRequestId().toString(), a.getNote(), a.getCreatedAt());
        }
    }

    public record AdminSubscriptionDetail(AdminSubscriptionView subscription, List<AdminAuditView> audit) {}

    /** POST .../subscription/activate-term and .../change-plan. Price, dates and plan rules are decided server-side. */
    public record PlanTermBody(
            @NotBlank(message = "planCode is required.") @Size(max = 16, message = "planCode is too long.") String planCode,
            @NotBlank(message = "billingInterval is required.")
            @Pattern(regexp = "(?i)MONTHLY|ANNUAL", message = "billingInterval must be MONTHLY or ANNUAL.") String billingInterval,
            @Size(max = 500, message = "Keep the note under 500 characters.") String note
    ) {}

    /** Result of activate-term / change-plan: the term that was written and the user's resulting summary. */
    public record TermChangeView(UserBrief user, String termId, String plan, String billingInterval, Instant periodStart,
                                 Instant periodEnd, BigDecimal priceAmount, String priceCurrency, boolean extended, boolean replacedPrevious) {
        public static TermChangeView of(Outcome o, UserBrief user) {
            return new TermChangeView(user, o.termId().toString(), PlanCodes.normalize(o.planCode()), o.interval().name(),
                    o.periodStart(), o.periodEnd(), o.priceAmount(), o.priceCurrency(), o.extended(), o.replacedPrevious());
        }
    }
}
