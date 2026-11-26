package com.ft.forma.repository.progress;

import com.ft.forma.entity.progress.WeightLog;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WeightLogRepository extends JpaRepository<WeightLog, UUID> {

    Optional<WeightLog> findByUser_IdAndLogDate(UUID userId, LocalDate logDate);

    List<WeightLog> findAllByUser_IdAndLogDateGreaterThanEqualOrderByLogDateAsc(
            UUID userId,
            LocalDate from
    );

    Optional<WeightLog> findFirstByUser_IdOrderByLogDateDesc(UUID userId);

}
