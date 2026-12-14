package com.ft.forma.entity.subscription;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One row of the plan catalogue (table plan_catalogue, Milestone 3C-1): the commercial definition of
 * FREE / PRO / MAX. Prices and availability are DATA, edited in the database, never constants in Java.
 * This is deliberately separate from the entitlement tier ({@code UserPlan}) a user is on right now.
 * DB CHECKs (migration 013): an inactive plan can be neither public nor purchasable.
 */
@Entity
@Table(name = "plan_catalogue")
public class PlanDefinition {

    @Id
    @Column(name = "code", length = 16, nullable = false, updatable = false)
    private String code;

    @Column(name = "display_name", length = 80, nullable = false)
    private String displayName;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "public_visible", nullable = false)
    private boolean publicVisible;

    @Column(name = "purchasable", nullable = false)
    private boolean purchasable;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency;

    @Column(name = "monthly_price", precision = 12, scale = 2)
    private BigDecimal monthlyPrice;

    @Column(name = "annual_price", precision = 12, scale = 2)
    private BigDecimal annualPrice;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PlanDefinition() {}

    public PlanDefinition(String code, String displayName, String description, boolean active, boolean publicVisible,
                          boolean purchasable, int displayOrder, String currency,
                          BigDecimal monthlyPrice, BigDecimal annualPrice) {
        this.code = code;
        this.displayName = displayName;
        this.description = description;
        this.active = active;
        this.publicVisible = publicVisible;
        this.purchasable = purchasable;
        this.displayOrder = displayOrder;
        this.currency = currency;
        this.monthlyPrice = monthlyPrice;
        this.annualPrice = annualPrice;
    }

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    /** Shown to customers: active AND public. */
    public boolean isShownPublicly() {
        return active && publicVisible;
    }

    /** Can be bought right now: active AND purchasable. */
    public boolean isAvailableForPurchase() {
        return active && purchasable;
    }

    public String getCode() { return code; }
    public String getDisplayName() { return displayName; }
    public String getDescription() { return description; }
    public boolean isActive() { return active; }
    public boolean isPublicVisible() { return publicVisible; }
    public boolean isPurchasable() { return purchasable; }
    public int getDisplayOrder() { return displayOrder; }
    public String getCurrency() { return currency; }
    public BigDecimal getMonthlyPrice() { return monthlyPrice; }
    public BigDecimal getAnnualPrice() { return annualPrice; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
