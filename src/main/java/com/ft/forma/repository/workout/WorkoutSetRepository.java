package com.ft.forma.repository.workout;

import com.ft.forma.entity.workout.WorkoutSet;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface WorkoutSetRepository
        extends JpaRepository<WorkoutSet, UUID> {

    List<WorkoutSet> findAllByWorkoutExercise_IdOrderBySetNumberAsc(
            UUID workoutExerciseId
    );

}