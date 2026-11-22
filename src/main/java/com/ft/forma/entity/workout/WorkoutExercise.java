package com.ft.forma.entity.workout;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(
        name = "workout_exercises",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_workout_exercise_order",
                columnNames = {"workout_day_id", "exercise_order"}
        )
)
public class WorkoutExercise {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workout_day_id", nullable = false)
    private WorkoutDay workoutDay;

    @NotBlank
    @Column(nullable = false)
    private String exerciseName;

    @Positive
    @Column(name = "exercise_order", nullable = false)
    private int exerciseOrder;

    @OneToMany(
            mappedBy = "workoutExercise",
            cascade = CascadeType.ALL,
            orphanRemoval = true
    )
    @OrderBy("setNumber ASC")
    private List<WorkoutSet> sets = new ArrayList<>();

    protected WorkoutExercise() {}

    public WorkoutExercise(String exerciseName, int exerciseOrder) {
        this.exerciseName = exerciseName;
        this.exerciseOrder = exerciseOrder;
    }

    void setWorkoutDay(WorkoutDay workoutDay) {
        this.workoutDay = workoutDay;
    }

    public void addSet(WorkoutSet set) {
        sets.add(set);
        set.setWorkoutExercise(this);
    }

    public UUID getId() {
        return id;
    }

    public String getExerciseName() {
        return exerciseName;
    }

    public int getExerciseOrder() {
        return exerciseOrder;
    }

    public List<WorkoutSet> getSets() {
        return sets;
    }
}