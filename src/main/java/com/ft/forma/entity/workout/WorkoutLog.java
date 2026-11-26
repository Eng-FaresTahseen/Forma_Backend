package com.ft.forma.entity.workout;

import com.ft.forma.entity.identity.User;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "workout_logs")
public class WorkoutLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @NotBlank
    @Column(nullable = false)
    private String workoutName;

    @NotBlank
    @Column(nullable = false)
    private String workoutDayName;

    @NotBlank
    @Column(nullable = false)
    private String exerciseName;

    @Positive
    @Column(nullable = false)
    private int exerciseOrder;

    @Positive
    @Column(nullable = false)
    private int setNumber;

    @Positive
    @Column(nullable = false)
    private int reps;

    @NotNull
    @PositiveOrZero
    @Column(precision = 8, scale = 2, nullable = false)
    private BigDecimal weightKg;

    @NotNull
    @Column(nullable = false, updatable = false)
    private Instant performedAt;

    /** All rows of one finished session share this id (null on rows saved before it existed). */
    @Column(name = "session_id")
    private UUID sessionId;

    /** Length of the whole session. Repeated on every row of the session. */
    @Column(name = "session_duration_seconds")
    private Integer sessionDurationSeconds;

    /** The user's own calendar day (sent by the app), so no time zone guessing later. */
    @Column(name = "log_date")
    private LocalDate logDate;

    protected WorkoutLog() {}

    public WorkoutLog(
            User user,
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
        this.workoutName = workoutName;
        this.workoutDayName = workoutDayName;
        this.exerciseName = exerciseName;
        this.exerciseOrder = exerciseOrder;
        this.setNumber = setNumber;
        this.reps = reps;
        this.weightKg = weightKg;
        this.performedAt = performedAt;
    }

    public void markSession(UUID sessionId, Integer durationSeconds, LocalDate logDate) {
        this.sessionId = sessionId;
        this.sessionDurationSeconds = durationSeconds;
        this.logDate = logDate;
    }

    public UUID getSessionId() {
        return sessionId;
    }

    public Integer getSessionDurationSeconds() {
        return sessionDurationSeconds;
    }

    public LocalDate getLogDate() {
        return logDate;
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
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

    public int getExerciseOrder() {
        return exerciseOrder;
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