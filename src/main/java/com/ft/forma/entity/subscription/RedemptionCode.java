package com.ft.forma.entity.subscription;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * A one-time Forma Pro redemption code (Milestone 2C-4B). Only the SHA-256 hash of the normalised code is stored
 * ({@code code_hash}); the raw code exists only in the create response. There is deliberately NO getter for the hash,
 * so no view, log line or test helper can leak it by accident. Plain UUID columns, no JPA relations. The unique
 * constraint, FKs, CHECKs and indexes exist only through db/migrations/008_faq_and_redemption_codes.sql.
 *
 * Lifecycle: ACTIVE -> REDEEMED | REVOKED (both final). "Expired" = ACTIVE with redeemBefore in the past (derived).
 */
@Entity
@Table(name = "pro_redemption_code")
public class RedemptionCode {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "code_hash", nullable = false, updatable = false, length = 64)
    private String codeHash;

    @Column(name = "label", length = 120)
    private String label;

    @Column(name = "duration_days", nullable = false, updatable = false)
    private int durationDays;

    @Column(name = "redeem_before", updatable = false)
    private Instant redeemBefore;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private RedemptionCodeStatus status = RedemptionCodeStatus.ACTIVE;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "redeemed_by")
    private UUID redeemedBy;

    @Column(name = "redeemed_at")
    private Instant redeemedAt;

    @Column(name = "revoked_by")
    private UUID revokedBy;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected RedemptionCode() {}

    public RedemptionCode(String codeHash, int durationDays, Instant redeemBefore, String label, UUID createdBy, Instant now) {
        this.codeHash = codeHash;
        this.durationDays = durationDays;
        this.redeemBefore = redeemBefore;
        this.label = label;
        this.createdBy = createdBy;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** True only for an ACTIVE code whose deadline (if any) has not passed. */
    public boolean isRedeemableAt(Instant now) {
        return status == RedemptionCodeStatus.ACTIVE && (redeemBefore == null || redeemBefore.isAfter(now));
    }

    public void markRedeemed(UUID userId, Instant now) {
        if (!isRedeemableAt(now)) throw new IllegalStateException("code is not redeemable");
        this.status = RedemptionCodeStatus.REDEEMED;
        this.redeemedBy = userId;
        this.redeemedAt = now;
        this.updatedAt = now;
    }

    public void revoke(UUID adminId, Instant now) {
        if (status != RedemptionCodeStatus.ACTIVE) throw new IllegalStateException("only an ACTIVE code can be revoked");
        this.status = RedemptionCodeStatus.REVOKED;
        this.revokedBy = adminId;
        this.revokedAt = now;
        this.updatedAt = now;
    }

    /** ACTIVE | EXPIRED | REDEEMED | REVOKED (EXPIRED is derived, never stored). */
    public String displayStatus(Instant now) {
        if (status == RedemptionCodeStatus.ACTIVE && redeemBefore != null && !redeemBefore.isAfter(now)) return "EXPIRED";
        return status.name();
    }

    public UUID getId() { return id; }
    public String getLabel() { return label; }
    public int getDurationDays() { return durationDays; }
    public Instant getRedeemBefore() { return redeemBefore; }
    public RedemptionCodeStatus getStatus() { return status; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getRedeemedBy() { return redeemedBy; }
    public Instant getRedeemedAt() { return redeemedAt; }
    public UUID getRevokedBy() { return revokedBy; }
    public Instant getRevokedAt() { return revokedAt; }
}
