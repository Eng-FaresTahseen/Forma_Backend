package com.ft.forma.dto;

import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.subscription.SubscriptionAudit;
import com.ft.forma.entity.subscription.SubscriptionRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/**
 * Forma Pro (internal plan code PRO, formerly PREMIUM) request/review API shapes, Milestone 2C-3. Request bodies carry no
 * user id, plan, role or status: the owner is the authenticated user and the plan is always PRO.
 * (Admin bodies below are only reachable under /api/admin/** and are not bound to any entity.)
 */
public final class SubscriptionDtos {
    private SubscriptionDtos() {}

    // ---------- user side ----------

    /** POST /api/subscription-requests. message is optional. */
    public record CreateRequest(@Size(max = 500, message = "Keep your message under 500 characters.") String message) {}

    /** What a user sees of their own request (no reviewer identity). */
    public record MyRequestView(
            String id, String requestedPlan, String status, String message,
            Instant createdAt, Instant updatedAt, Instant reviewedAt, String decisionNote, Instant grantedUntil
    ) {
        public static MyRequestView from(SubscriptionRequest r) {
            return new MyRequestView(r.getId().toString(), r.getRequestedPlan(), r.getStatus().name(),
                    r.getMessage(), r.getCreatedAt(), r.getUpdatedAt(), r.getReviewedAt(),
                    r.getDecisionNote(), r.getGrantedUntil());
        }
    }

    public record PageOf<T>(List<T> items, int page, int size, long totalItems, int totalPages) {}

    // ---------- admin side ----------

    /** Approve: exactly one of expiresAt (future instant) or durationDays (1..1095). */
    public record ApproveBody(
            Instant expiresAt,
            @Min(value = 1, message = "durationDays must be at least 1.")
            @Max(value = 1095, message = "durationDays must be at most 1095.") Integer durationDays,
            @Size(max = 500, message = "Keep the note under 500 characters.") String note
    ) {}

    public record RejectBody(@Size(max = 500, message = "Keep the note under 500 characters.") String note) {}

    /** PUT /api/admin/users/{userId}/subscription. */
    public record SubscriptionChangeBody(
            @NotBlank(message = "action is required.")
            @Pattern(regexp = "(?i)ACTIVATE|EXTEND|DEACTIVATE", message = "action must be ACTIVATE, EXTEND or DEACTIVATE.")
            String action,
            Instant expiresAt,
            @Min(value = 1, message = "durationDays must be at least 1.")
            @Max(value = 1095, message = "durationDays must be at most 1095.") Integer durationDays,
            @Size(max = 500, message = "Keep the note under 500 characters.") String note,
            /** Optional duplicate-renewal guard for EXTEND: the expiry the admin saw. If it no longer matches, the call is a 409 and nothing changes. */
            Instant expectedExpiresAt
    ) {
        /** Contract before 3C-3C (no guard). */
        public SubscriptionChangeBody(String action, Instant expiresAt, Integer durationDays, String note) {
            this(action, expiresAt, durationDays, note, null);
        }
    }

    /** Safe identity + subscription summary of a user (no hash, tokens or profile data). */
    public record UserBrief(
            String id, String publicId, String name, String email,
            String plan, String subscriptionState, Instant subscriptionExpiresAt
    ) {}

    public record AdminRequestView(
            String id, String status, String requestedPlan, String message,
            Instant createdAt, Instant updatedAt,
            String reviewedBy, Instant reviewedAt, String decisionNote, Instant grantedUntil,
            UserBrief user
    ) {
        public static AdminRequestView from(SubscriptionRequest r, UserBrief user) {
            return new AdminRequestView(r.getId().toString(), r.getStatus().name(), r.getRequestedPlan(),
                    r.getMessage(), r.getCreatedAt(), r.getUpdatedAt(),
                    r.getReviewedBy() == null ? null : r.getReviewedBy().toString(),
                    r.getReviewedAt(), r.getDecisionNote(), r.getGrantedUntil(), user);
        }
    }

    public record AuditView(
            String id, String action, String actorId,
            String previousPlan, Instant previousExpiresAt, String newPlan, Instant newExpiresAt,
            String requestId, String note, Instant createdAt
    ) {
        public static AuditView from(SubscriptionAudit a) {
            return new AuditView(a.getId().toString(), a.getAction().name(), a.getActorId().toString(),
                    PlanCodes.normalize(a.getPreviousPlan()), a.getPreviousExpiresAt(), PlanCodes.normalize(a.getNewPlan()), a.getNewExpiresAt(),
                    a.getRequestId() == null ? null : a.getRequestId().toString(), a.getNote(), a.getCreatedAt());
        }
    }
}
