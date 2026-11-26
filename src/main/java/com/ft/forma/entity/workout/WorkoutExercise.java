package com.ft.forma.entity.workout;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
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

    public WorkoutExercise(WorkoutDay day, String exerciseName, int exerciseOrder) {
        this.workoutDay = day;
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

    /**
     * Replaces the sets in place: existing rows are updated, extra rows are
     * added or removed. Updating in place avoids the UNIQUE(exercise, set_number)
     * clash that "delete all, insert all" would cause (Hibernate inserts first).
     */
    public void replaceSets(List<BigDecimal> weights, List<Integer> reps) {
        for (int i = 0; i < reps.size(); i++) {
            if (i < sets.size()) {
                sets.get(i).update(reps.get(i), weights.get(i));
            } else {
                addSet(new WorkoutSet(i + 1, reps.get(i), weights.get(i)));
            }
        }
        while (sets.size() > reps.size()) {
            sets.remove(sets.size() - 1);
        }
    }

    /** Moves this exercise to another day (same row, same id). */
    public void moveTo(WorkoutDay day, int order) {
        this.workoutDay = day;
        this.exerciseOrder = order;
    }

    public void setExerciseOrder(int exerciseOrder) {
        this.exerciseOrder = exerciseOrder;
    }

    public UUID getId() {
        return id;
    }

    public WorkoutDay getWorkoutDay() {
        return workoutDay;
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
