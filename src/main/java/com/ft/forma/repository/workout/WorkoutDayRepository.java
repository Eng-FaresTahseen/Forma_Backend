package com.ft.forma.repository.workout;

import com.ft.forma.entity.workout.WorkoutDay;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkoutDayRepository
        extends JpaRepository<WorkoutDay, UUID> {

    List<WorkoutDay> findAllByWorkoutPlan_IdOrderByDayNumberAsc(
            UUID workoutPlanId
    );

    Optional<WorkoutDay> findByWorkoutPlan_IdAndDayNumber(
            UUID workoutPlanId,
            int dayNumber
    );

}
