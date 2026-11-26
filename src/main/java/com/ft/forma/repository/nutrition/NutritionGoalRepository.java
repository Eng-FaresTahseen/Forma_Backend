package com.ft.forma.repository.nutrition;

import com.ft.forma.entity.nutrition.NutritionGoal;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface NutritionGoalRepository
        extends JpaRepository<NutritionGoal, UUID> {

    Optional<NutritionGoal> findByUser_Id(UUID userId);

    boolean existsByUser_Id(UUID userId);

}