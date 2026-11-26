package com.ft.forma.repository.workout;

import com.ft.forma.entity.workout.WorkoutExercise;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkoutExerciseRepository
        extends JpaRepository<WorkoutExercise, UUID> {

    List<WorkoutExercise> findAllByWorkoutDay_IdOrderByExerciseOrderAsc(
            UUID workoutDayId
    );

    /** Ownership check: the exercise must belong to the caller's plan. */
    Optional<WorkoutExercise> findByIdAndWorkoutDay_WorkoutPlan_User_Id(
            UUID id,
            UUID userId
    );

    @Query("""
            select e from WorkoutExercise e
            where e.workoutDay.workoutPlan.id = :planId
            order by e.workoutDay.dayNumber asc, e.exerciseOrder asc
            """)
    List<WorkoutExercise> findAllInPlan(@Param("planId") UUID planId);

}
