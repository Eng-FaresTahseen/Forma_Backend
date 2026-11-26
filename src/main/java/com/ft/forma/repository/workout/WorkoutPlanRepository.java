package com.ft.forma.repository.workout;

import com.ft.forma.entity.workout.WorkoutPlan;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface WorkoutPlanRepository
        extends JpaRepository<WorkoutPlan, UUID> {

    Optional<WorkoutPlan> findByUser_Id(UUID userId);

    boolean existsByUser_Id(UUID userId);

}