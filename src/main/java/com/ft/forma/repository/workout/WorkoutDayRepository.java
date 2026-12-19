package com.ft.forma.repository.workout;

import com.ft.forma.entity.workout.WorkoutDay;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkoutDayRepository
        extends JpaRepository<WorkoutDay, UUID> {

    List<WorkoutDay> findAllByWorkoutPlan_IdOrderByDayNumberAsc(
            UUID workoutPlanId
    );

    /** Bulk delete of every day in a plan (run after its exercises are gone). */
    @Modifying(flushAutomatically = true)
    @Query("delete from WorkoutDay d where d.workoutPlan.id = :planId")
    int deleteAllInPlan(@Param("planId") UUID planId);

    Optional<WorkoutDay> findByWorkoutPlan_IdAndDayNumber(
            UUID workoutPlanId,
            int dayNumber
    );

}
