package com.ft.forma.entity.subscription;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * Reserved for 3C-2/3C-3: a key/value entitlement of a plan (table plan_entitlement). 3C-1 only creates the
 * schema; NOTHING reads or writes it yet and no entitlement is defined for any plan, including MAX.
 */
@Entity
@Table(name = "plan_entitlement",
        uniqueConstraints = @UniqueConstraint(name = "uk_plan_entitlement_key", columnNames = {"plan_code", "entitlement_key"}))
public class PlanEntitlement {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "plan_code", length = 16, nullable = false)
    private String planCode;

    @Column(name = "entitlement_key", length = 64, nullable = false)
    private String key;

    @Column(name = "entitlement_value", length = 255, nullable = false)
    private String value;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PlanEntitlement() {}

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getPlanCode() { return planCode; }
    public String getKey() { return key; }
    public String getValue() { return value; }
}
