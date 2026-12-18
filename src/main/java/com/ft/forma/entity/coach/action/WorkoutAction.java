package com.ft.forma.entity.coach.action;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "coach_workout_action", indexes = {
        @Index(name = "idx_coach_workout_action_user_status", columnList = "user_id, status"),
        @Index(name = "idx_coach_workout_action_expires", columnList = "status, expires_at")
})
public class WorkoutAction {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, length = 48)
    private WorkoutActionType actionType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private WorkoutActionStatus status;

    @Column(name = "payload_json", nullable = false, columnDefinition = "text")
    private String payloadJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "executed_at")
    private Instant executedAt;

    protected WorkoutAction() {}

    public WorkoutAction(UUID userId, WorkoutActionType actionType, String payloadJson,
                         Instant createdAt, Instant expiresAt) {
        this.userId = userId;
        this.actionType = actionType;
        this.status = WorkoutActionStatus.PENDING;
        this.payloadJson = payloadJson;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public WorkoutActionType getActionType() { return actionType; }
    public WorkoutActionStatus getStatus() { return status; }
    public String getPayloadJson() { return payloadJson; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getExecutedAt() { return executedAt; }

    public void markApplied(Instant at) {
        if (status != WorkoutActionStatus.PENDING) {
            throw new IllegalStateException("Only a pending workout action can be applied.");
        }
        status = WorkoutActionStatus.APPLIED;
        executedAt = at;
    }

    public void markRejected() {
        if (status != WorkoutActionStatus.PENDING) {
            throw new IllegalStateException("Only a pending workout action can be rejected.");
        }
        status = WorkoutActionStatus.REJECTED;
    }

    public void markExpired() {
        if (status != WorkoutActionStatus.PENDING) {
            throw new IllegalStateException("Only a pending workout action can expire.");
        }
        status = WorkoutActionStatus.EXPIRED;
    }
}
