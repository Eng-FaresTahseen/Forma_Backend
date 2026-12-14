package com.ft.forma.entity.subscription;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * A user's request for Forma Pro (internal plan code PRO, formerly PREMIUM). Reviewed manually by an administrator;
 * there is no payment. Plain UUID columns (no JPA relations) so list queries never trigger lazy loads.
 * The "one PENDING request per user" rule is enforced by a partial unique index in
 * db/migrations/006_admin_subscriptions.sql and, before that, by SubscriptionService under a user-row lock.
 */
@Entity
@Table(name = "subscription_request", indexes = {
        @Index(name = "idx_subreq_user_created", columnList = "user_id, created_at"),
        @Index(name = "idx_subreq_status_created", columnList = "status, created_at")
})
public class SubscriptionRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "requested_plan", nullable = false, length = 16)
    private String requestedPlan = "PRO";

    @Column(name = "message", length = 500)
    private String message;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private SubscriptionRequestStatus status = SubscriptionRequestStatus.PENDING;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "decision_note", length = 500)
    private String decisionNote;

    /** The expiry that approval granted (null unless APPROVED). */
    @Column(name = "granted_until")
    private Instant grantedUntil;

    protected SubscriptionRequest() {}

    public SubscriptionRequest(UUID userId, String message, Instant now) {
        this.userId = userId;
        this.message = message;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public boolean isPending() { return status == SubscriptionRequestStatus.PENDING; }

    public void approve(UUID adminId, String note, Instant grantedUntil, Instant now) {
        decide(SubscriptionRequestStatus.APPROVED, adminId, note, now);
        this.grantedUntil = grantedUntil;
    }

    public void reject(UUID adminId, String note, Instant now) {
        decide(SubscriptionRequestStatus.REJECTED, adminId, note, now);
    }

    public void cancel(Instant now) {
        requirePending();
        this.status = SubscriptionRequestStatus.CANCELLED;
        this.updatedAt = now;
    }

    private void decide(SubscriptionRequestStatus to, UUID adminId, String note, Instant now) {
        requirePending();
        this.status = to;
        this.reviewedBy = adminId;
        this.reviewedAt = now;
        this.decisionNote = note;
        this.updatedAt = now;
    }

    private void requirePending() {
        if (!isPending()) throw new IllegalStateException("Request is " + status);
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getRequestedPlan() { return requestedPlan; }
    public String getMessage() { return message; }
    public SubscriptionRequestStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getReviewedBy() { return reviewedBy; }
    public Instant getReviewedAt() { return reviewedAt; }
    public String getDecisionNote() { return decisionNote; }
    public Instant getGrantedUntil() { return grantedUntil; }
}
