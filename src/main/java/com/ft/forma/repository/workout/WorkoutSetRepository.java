package com.ft.forma.repository.workout;

import com.ft.forma.entity.workout.WorkoutSet;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface WorkoutSetRepository
        extends JpaRepository<WorkoutSet, UUID> {

    List<WorkoutSet> findAllByWorkoutExercise_IdOrderBySetNumberAsc(
            UUID workoutExerciseId
    );

    /** Rows are {exerciseId (UUID), set (WorkoutSet)}, for the whole plan in one query. */
    @Query("""
            select s.workoutExercise.id, s from WorkoutSet s
            where s.workoutExercise.workoutDay.workoutPlan.id = :planId
            order by s.setNumber asc
            """)
    List<Object[]> findAllInPlan(@Param("planId") UUID planId);

}
