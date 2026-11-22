package com.ft.forma.repository.workout;

import com.ft.forma.entity.workout.WorkoutLog;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface WorkoutLogRepository
        extends JpaRepository<WorkoutLog, UUID> {

    // Get all workout logs of a user
    List<WorkoutLog> findAllByUser_IdOrderByPerformedAtDesc(
            UUID userId
    );

    // Get workout logs within a specific period
    List<WorkoutLog> findAllByUser_IdAndPerformedAtBetweenOrderByPerformedAtAsc(
            UUID userId,
            Instant start,
            Instant end
    );

    // Get the history of a specific exercise
    List<WorkoutLog> findAllByUser_IdAndExerciseNameIgnoreCaseOrderByPerformedAtAsc(
            UUID userId,
            String exerciseName
    );
}