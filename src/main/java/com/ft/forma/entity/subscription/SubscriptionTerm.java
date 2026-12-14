package com.ft.forma.entity.subscription;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One user's subscription TERM and its validity period (Milestone 3C-3A). Additive: {@code users.subscription_plan /
 * subscription_expires_at} remain the effective-plan read path until 3C-3B; this table is the term history and the home of the
 * price snapshot. Plan identity and prices come from {@code plan_catalogue}; nothing is hardcoded here.
 *
 * The term's validity is independent of AI usage periods: AI allowances reset monthly (3C-2) even for ANNUAL terms.
 * Legacy admin / approval / redemption grants are CUSTOM terms (original length and price cannot be reconstructed: price NULL).
 */
@Entity
@Table(name = "subscription_term", indexes = {
        @Index(name = "idx_subterm_user_created", columnList = "user_id, created_at"),
        @Index(name = "idx_subterm_status_end", columnList = "status, current_period_end")
})
public class SubscriptionTerm {

    public enum Interval { MONTHLY, ANNUAL, CUSTOM }

    public enum Status { ACTIVE, EXPIRED, CANCELED }

    public enum Source { ADMIN, REQUEST_APPROVAL, REDEMPTION, PURCHASE, LEGACY }

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "plan_code", nullable = false, length = 16)
    private String planCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "billing_interval", nullable = false, length = 16)
    private Interval billingInterval;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private Status status;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 24)
    private Source source;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "current_period_start", nullable = false)
    private Instant currentPeriodStart;

    /** NULL only for a legacy CUSTOM term without a stored expiry. */
    @Column(name = "current_period_end")
    private Instant currentPeriodEnd;

    @Column(name = "activated_at")
    private Instant activatedAt;

    @Column(name = "canceled_at")
    private Instant canceledAt;

    /** The price agreed when the term was created. Never recalculated from today's catalogue. NULL = unknown (legacy). */
    @Column(name = "price_amount", precision = 12, scale = 2)
    private BigDecimal priceAmount;

    @Column(name = "price_currency", length = 3)
    private String priceCurrency;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SubscriptionTerm() {}

    public SubscriptionTerm(UUID userId, String planCode, Interval interval, Status status, Source source, Instant startedAt,
                            Instant periodStart, Instant periodEnd, Instant activatedAt, BigDecimal priceAmount,
                            String priceCurrency, Instant now) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.planCode = planCode;
        this.billingInterval = interval;
        this.status = status;
        this.source = source;
        this.startedAt = startedAt;
        this.currentPeriodStart = periodStart;
        this.currentPeriodEnd = periodEnd;
        this.activatedAt = activatedAt;
        this.priceAmount = priceAmount;
        this.priceCurrency = priceCurrency;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void markExpired(Instant now) {
        this.status = Status.EXPIRED;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getPlanCode() { return planCode; }
    public Interval getBillingInterval() { return billingInterval; }
    public Status getStatus() { return status; }
    public Source getSource() { return source; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCurrentPeriodStart() { return currentPeriodStart; }
    public Instant getCurrentPeriodEnd() { return currentPeriodEnd; }
    public Instant getActivatedAt() { return activatedAt; }
    public Instant getCanceledAt() { return canceledAt; }
    public BigDecimal getPriceAmount() { return priceAmount; }
    public String getPriceCurrency() { return priceCurrency; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
