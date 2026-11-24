package com.ft.forma.repository.nutrition;

import com.ft.forma.entity.nutrition.NutritionLog;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from NutritionLog l where l.user.id = :userId and l.logDate = :logDate")
    Optional<NutritionLog> findForUpdate(
            @Param("userId") UUID userId,
            @Param("logDate") LocalDate logDate
    );

    List<NutritionLog> findAllByUser_IdAndLogDateBetweenOrderByLogDateDesc(
            UUID userId,
            LocalDate from,
            LocalDate to
    );

}

