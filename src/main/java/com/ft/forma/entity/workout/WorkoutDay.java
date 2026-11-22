package com.ft.forma.entity.workout;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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

    @Positive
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

    public String getName() {
        return name;
    }

    public int getDayNumber() {
        return dayNumber;
    }

    public List<WorkoutExercise> getExercises() {
        return exercises;
    }
}