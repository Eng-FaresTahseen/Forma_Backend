package com.ft.forma.entity.identity;

import jakarta.persistence.*;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * The (single) pending password-reset code of one user. Deliberately NOT the email_verification table: a reset code
 * and a verification code have different lifecycles and must never be interchangeable.
 *
 * Only an HMAC of the code is stored. One row per user: issuing a new code replaces the hash (so the previous code stops
 * working), restarts the expiry and resets the failed-attempt counter. A consumed row can never be used again.
 */
@Entity
@Table(name = "password_reset_challenge")
public class PasswordResetChallenge {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, unique = true)
    private UUID userId;

    /** Hex HMAC-SHA256 of (domain : userId : code), keyed with PASSWORD_RESET_CODE_PEPPER. */
    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "last_sent_at")
    private Instant lastSentAt;

    @Column(name = "send_window_start")
    private Instant sendWindowStart;

    @Column(name = "send_count", nullable = false)
    private int sendCount;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public PasswordResetChallenge() {}

    public PasswordResetChallenge(UUID userId) {
        this.userId = userId;
    }

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
    }

    /** Replaces the code: new hash, new expiry, attempts back to zero, not consumed, one more send in the window. */
    public void issue(String newCodeHash, Instant now, Instant newExpiresAt, Duration window) {
        if (sendWindowStart == null || !now.isBefore(sendWindowStart.plus(window))) {
            sendWindowStart = now;
            sendCount = 0;
        }
        sendCount++;
        codeHash = newCodeHash;
        expiresAt = newExpiresAt;
        failedAttempts = 0;
        consumedAt = null;
        lastSentAt = now;
    }

    /** Sends counted in the current window (0 when the window has passed). */
    public int sendsInWindow(Instant now, Duration window) {
        if (sendWindowStart == null || !now.isBefore(sendWindowStart.plus(window))) return 0;
        return sendCount;
    }

    public void recordFailedAttempt() {
        failedAttempts++;
    }

    public boolean isConsumed() {
        return consumedAt != null;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getCodeHash() { return codeHash; }
    public Instant getExpiresAt() { return expiresAt; }
    public int getFailedAttempts() { return failedAttempts; }
    public Instant getLastSentAt() { return lastSentAt; }
    public Instant getConsumedAt() { return consumedAt; }
    public int getSendCount() { return sendCount; }
}
