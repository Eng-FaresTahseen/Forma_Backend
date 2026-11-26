package com.ft.forma.repository.nutrition;

import com.ft.forma.entity.nutrition.NutritionLog;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NutritionLogRepository
        extends JpaRepository<NutritionLog, UUID> {

    Optional<NutritionLog> findByUser_IdAndLogDate(
            UUID userId,
            LocalDate logDate
    );

    List<NutritionLog> findAllByUser_IdOrderByLogDateDesc(UUID userId);

    List<NutritionLog> findAllByUser_IdAndLogDateBetween(
            UUID userId,
            LocalDate from,
            LocalDate to
    );

}
