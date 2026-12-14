package com.ft.forma.entity.subscription;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * Append-only audit of every plan/expiry change (there was no earlier audit facility). Plain columns,
 * no foreign keys, so the trail outlives a deleted account. No prompts, tokens or health data.
 */
@Entity
@Table(name = "subscription_audit", indexes = {
        @Index(name = "idx_subaudit_user_created", columnList = "user_id, created_at")
})
public class SubscriptionAudit {

    public enum Action { REQUEST_APPROVED, ACTIVATE, EXTEND, DEACTIVATE, CODE_REDEEMED, PLAN_CHANGED, EXPIRED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "actor_id", nullable = false)
    private UUID actorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, length = 24)
    private Action action;

    @Column(name = "previous_plan", nullable = false, length = 16)
    private String previousPlan;

    @Column(name = "previous_expires_at")
    private Instant previousExpiresAt;

    @Column(name = "new_plan", nullable = false, length = 16)
    private String newPlan;

    @Column(name = "new_expires_at")
    private Instant newExpiresAt;

    @Column(name = "request_id")
    private UUID requestId;

    @Column(name = "note", length = 500)
    private String note;

    /** 3C-3B (all nullable; rows written before it have none): the term this change created or touched, its interval and price snapshot. */
    @Column(name = "term_id")
    private UUID termId;

    @Column(name = "billing_interval", length = 16)
    private String billingInterval;

    @Column(name = "price_amount", precision = 12, scale = 2)
    private java.math.BigDecimal priceAmount;

    @Column(name = "price_currency", length = 3)
    private String priceCurrency;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected SubscriptionAudit() {}

    public SubscriptionAudit(UUID userId, UUID actorId, Action action,
                             String previousPlan, Instant previousExpiresAt,
                             String newPlan, Instant newExpiresAt,
                             UUID requestId, String note, Instant createdAt) {
        this.userId = userId;
        this.actorId = actorId;
        this.action = action;
        this.previousPlan = previousPlan;
        this.previousExpiresAt = previousExpiresAt;
        this.newPlan = newPlan;
        this.newExpiresAt = newExpiresAt;
        this.requestId = requestId;
        this.note = note;
        this.createdAt = createdAt;
    }

    public SubscriptionAudit(UUID userId, UUID actorId, Action action,
                             String previousPlan, Instant previousExpiresAt,
                             String newPlan, Instant newExpiresAt,
                             UUID requestId, String note, Instant createdAt,
                             UUID termId, String billingInterval, java.math.BigDecimal priceAmount, String priceCurrency) {
        this(userId, actorId, action, previousPlan, previousExpiresAt, newPlan, newExpiresAt, requestId, note, createdAt);
        this.termId = termId;
        this.billingInterval = billingInterval;
        this.priceAmount = priceAmount;
        this.priceCurrency = priceCurrency;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getActorId() { return actorId; }
    public Action getAction() { return action; }
    public String getPreviousPlan() { return previousPlan; }
    public Instant getPreviousExpiresAt() { return previousExpiresAt; }
    public String getNewPlan() { return newPlan; }
    public Instant getNewExpiresAt() { return newExpiresAt; }
    public UUID getRequestId() { return requestId; }
    public String getNote() { return note; }
    public UUID getTermId() { return termId; }
    public String getBillingInterval() { return billingInterval; }
    public java.math.BigDecimal getPriceAmount() { return priceAmount; }
    public String getPriceCurrency() { return priceCurrency; }
    public Instant getCreatedAt() { return createdAt; }
}
