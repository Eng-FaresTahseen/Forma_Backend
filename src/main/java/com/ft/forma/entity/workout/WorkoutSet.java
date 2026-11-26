package com.ft.forma.entity.workout;

import jakarta.persistence.*;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(
        name = "workout_sets",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_workout_set_number",
                columnNames = {"workout_exercise_id", "set_number"}
        )
)
public class WorkoutSet {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workout_exercise_id", nullable = false)
    private WorkoutExercise workoutExercise;

    @Positive
    @Column(name = "set_number", nullable = false)
    private int setNumber;

    @Positive
    @Column(nullable = false)
    private int reps;

    @PositiveOrZero
    @Column(precision = 8, scale = 2, nullable = false)
    private BigDecimal weightKg;

    protected WorkoutSet() {}

    public WorkoutSet(
            int setNumber,
            int reps,
            BigDecimal weightKg
    ) {
        this.setNumber = setNumber;
        this.reps = reps;
        this.weightKg = weightKg;
    }

    void setWorkoutExercise(WorkoutExercise workoutExercise) {
        this.workoutExercise = workoutExercise;
    }

    void update(int reps, BigDecimal weightKg) {
        this.reps = reps;
        this.weightKg = weightKg;
    }

    public UUID getId() {
        return id;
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
}
