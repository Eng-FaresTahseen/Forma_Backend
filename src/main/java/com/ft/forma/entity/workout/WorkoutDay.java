package com.ft.forma.entity.workout;

import jakarta.persistence.*;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * dayNumber: 0 = Saturday, 1 = Sunday, 2 = Monday ... 6 = Friday.
 * A weekday with no exercises has no row.
 */
@Entity
@Table(
        name = "workout_days",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_workout_day_number",
                columnNames = {"workout_plan_id", "day_number"}
        )
)
public class WorkoutDay {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workout_plan_id", nullable = false)
    private WorkoutPlan workoutPlan;

    @NotBlank
    @Column(nullable = false)
    private String name;

    @Min(0)
    @Max(6)
    @Column(name = "day_number", nullable = false)
    private int dayNumber;

    @OneToMany(
            mappedBy = "workoutDay",
            cascade = CascadeType.ALL,
            orphanRemoval = true
    )
    @OrderBy("exerciseOrder ASC")
    private List<WorkoutExercise> exercises = new ArrayList<>();

    protected WorkoutDay() {}

    public WorkoutDay(String name, int dayNumber) {
        this.name = name;
        this.dayNumber = dayNumber;
    }

    public WorkoutDay(WorkoutPlan plan, String name, int dayNumber) {
        this.workoutPlan = plan;
        this.name = name;
        this.dayNumber = dayNumber;
    }

    void setWorkoutPlan(WorkoutPlan workoutPlan) {
        this.workoutPlan = workoutPlan;
    }

    public void addExercise(WorkoutExercise exercise) {
        exercises.add(exercise);
        exercise.setWorkoutDay(this);
    }

    public UUID getId() {
        return id;
    }

    public WorkoutPlan getWorkoutPlan() {
        return workoutPlan;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getDayNumber() {
        return dayNumber;
    }

    public List<WorkoutExercise> getExercises() {
        return exercises;
    }
}
