package com.ft.forma.repository.coach.action;

import com.ft.forma.entity.coach.action.WorkoutAction;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface WorkoutActionRepository extends JpaRepository<WorkoutAction, UUID> {

    Optional<WorkoutAction> findByIdAndUserId(UUID id, UUID userId);

    /** Serializes confirm/reject requests for one action so concurrent requests cannot execute twice. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from WorkoutAction a where a.id = :id and a.userId = :userId")
    Optional<WorkoutAction> findByIdAndUserIdForUpdate(
            @Param("id") UUID id,
            @Param("userId") UUID userId
    );
}
