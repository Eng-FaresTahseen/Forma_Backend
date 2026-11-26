package com.ft.forma.repository.workout;

import com.ft.forma.dto.workout.SessionRow;
import com.ft.forma.entity.workout.WorkoutLog;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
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

    // Everything since an instant (oldest first)
    List<WorkoutLog> findAllByUser_IdAndPerformedAtGreaterThanEqualOrderByPerformedAtAsc(
            UUID userId,
            Instant since
    );

    // Get the history of a specific exercise
    List<WorkoutLog> findAllByUser_IdAndExerciseNameIgnoreCaseOrderByPerformedAtAsc(
            UUID userId,
            String exerciseName
    );

    /** Heaviest weight ever lifted for an exercise (null when never done). */
    @Query("""
            select max(l.weightKg) from WorkoutLog l
            where l.user.id = :userId and lower(l.exerciseName) = lower(:name)
            """)
    BigDecimal maxWeight(@Param("userId") UUID userId, @Param("name") String name);

    /** One row per finished session. */
    @Query("""
            select distinct new com.ft.forma.dto.workout.SessionRow(
                l.sessionId, l.logDate, l.performedAt, l.sessionDurationSeconds)
            from WorkoutLog l
            where l.user.id = :userId
            """)
    List<SessionRow> sessions(@Param("userId") UUID userId);

}
