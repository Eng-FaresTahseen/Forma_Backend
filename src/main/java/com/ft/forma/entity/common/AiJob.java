package com.ft.forma.entity.common;

import com.ft.forma.ai.scheduler.AiJobStatus;

import jakarta.persistence.*;

import org.hibernate.annotations.Check;

import java.time.Instant;
import java.util.UUID;

/**
 * One scheduling ticket of the shared AI scheduler (Milestone 2C-1). It records only WHEN and
 * HOW a request waited and ran: never a prompt, a photo, base64 data or an answer.
 *
 * Rows are written with native SQL that uses the DATABASE clock (now()), so ordering, deadlines
 * and leases do not depend on the clocks of different backend instances. This entity exists so the
 * schema is mapped (ddl-auto=update can create it) and for simple counts; the equivalent SQL is
 * db/migrations/004_ai_job_scheduler.sql (keep both in sync).
 */
@Entity
@Table(
        name = "ai_job",
        indexes = {
                @Index(name = "idx_ai_job_status_enqueued", columnList = "status, enqueued_at"),
                @Index(name = "idx_ai_job_user_status", columnList = "user_id, status"),
                @Index(name = "idx_ai_job_finished", columnList = "finished_at")
        })
@Check(constraints = "attempts >= 0 AND priority_boost_seconds >= 0")
public class AiJob {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    /** FREE or PREMIUM at enqueue time. */
    @Column(name = "plan", length = 16, nullable = false)
    private String plan;

    /** What the call is for, e.g. COACH_CHAT (same names as ai_usage_event.feature). */
    @Column(name = "feature", length = 32, nullable = false)
    private String feature;

    /** TEXT or VISION. */
    @Column(name = "capability", length = 16, nullable = false)
    private String capability;

    /** Head start used by the queue order (PREMIUM > 0, FREE 0). */
    @Column(name = "priority_boost_seconds", nullable = false)
    private int priorityBoostSeconds;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 16, nullable = false)
    private AiJobStatus status;

    /** Random id of the backend process that created (and alone can execute) this ticket. */
    @Column(name = "owner_instance", length = 40, nullable = false)
    private String ownerInstance;

    @Column(name = "enqueued_at", nullable = false)
    private Instant enqueuedAt;

    /** The caller stops waiting at this moment; a still-QUEUED ticket is then marked TIMED_OUT. */
    @Column(name = "deadline_at", nullable = false)
    private Instant deadlineAt;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "started_at")
    private Instant startedAt;

    /** While GRANTED/RUNNING: when the slot is reclaimed if nobody finishes the ticket. */
    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    /** How many times a slot was granted (always 0 or 1: an expired ticket is never re-queued). */
    @Column(name = "attempts", nullable = false)
    private int attempts;

    /** Short reason code of the end state, e.g. SUCCESS, WAIT_EXPIRED, LEASE_EXPIRED, QUEUE_FULL. */
    @Column(name = "outcome", length = 32)
    private String outcome;

    protected AiJob() {}

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getPlan() { return plan; }
    public String getFeature() { return feature; }
    public String getCapability() { return capability; }
    public int getPriorityBoostSeconds() { return priorityBoostSeconds; }
    public AiJobStatus getStatus() { return status; }
    public String getOwnerInstance() { return ownerInstance; }
    public Instant getEnqueuedAt() { return enqueuedAt; }
    public Instant getDeadlineAt() { return deadlineAt; }
    public Instant getClaimedAt() { return claimedAt; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getLeaseExpiresAt() { return leaseExpiresAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public int getAttempts() { return attempts; }
    public String getOutcome() { return outcome; }
}
