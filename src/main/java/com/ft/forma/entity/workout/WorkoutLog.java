package com.ft.forma.entity.workout;

import com.ft.forma.entity.identity.User;

import jakarta.persistence.*;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "workout_logs",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_workout_log_set",
                columnNames = {
                        "user_id",
                        "session_id",
                        "exercise_order",
                        "set_number"
                }
        )
)
public class WorkoutLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    // Groups all sets belonging to one workout session
    @Column(name = "session_id", nullable = false)
    private UUID sessionId;

    @Column(nullable = false)
    private String workoutName;

    @Column(nullable = false)
    private String workoutDayName;

    @Column(nullable = false)
    private String exerciseName;

    @Positive
    @Column(name = "exercise_order", nullable = false)
    private int exerciseOrder;

    @Positive
    @Column(name = "set_number", nullable = false)
    private int setNumber;

    @Positive
    @Column(nullable = false)
    private int reps;

    @PositiveOrZero
    @Column(precision = 8, scale = 2, nullable = false)
    private BigDecimal weightKg;

    @Column(nullable = false, updatable = false)
    private Instant performedAt;

    protected WorkoutLog() {}

    public WorkoutLog(
            User user,
            UUID sessionId,
            String workoutName,
            String workoutDayName,
            String exerciseName,
            int exerciseOrder,
            int setNumber,
            int reps,
            BigDecimal weightKg,
            Instant performedAt
    ) {
        this.user = user;
        this.sessionId = sessionId;
        this.workoutName = workoutName;
        this.workoutDayName = workoutDayName;
        this.exerciseName = exerciseName;
        this.exerciseOrder = exerciseOrder;
        this.setNumber = setNumber;
        this.reps = reps;
        this.weightKg = weightKg;
        this.performedAt = performedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSessionId() {
        return sessionId;
    }

    public String getWorkoutName() {
        return workoutName;
    }

    public String getWorkoutDayName() {
        return workoutDayName;
    }

    public String getExerciseName() {
        return exerciseName;
    }

    public int getSetNumber() {
        return setNumber;
    }

    public int getReps() {
        return reps;
    }

    public BigDecimal getWeightKg() {
        return weightKg;
    }

    public Instant getPerformedAt() {
        return performedAt;
    }
}