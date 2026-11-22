package com.ft.forma.repository.workout;

import com.ft.forma.entity.workout.WorkoutExercise;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface WorkoutExerciseRepository
        extends JpaRepository<WorkoutExercise, UUID> {

    List<WorkoutExercise> findAllByWorkoutDay_IdOrderByExerciseOrderAsc(
            UUID workoutDayId
    );

}