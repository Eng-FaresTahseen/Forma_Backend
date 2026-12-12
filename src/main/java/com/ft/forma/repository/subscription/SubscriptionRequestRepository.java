package com.ft.forma.repository.subscription;

import com.ft.forma.entity.subscription.SubscriptionRequest;
import com.ft.forma.entity.subscription.SubscriptionRequestStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface SubscriptionRequestRepository extends JpaRepository<SubscriptionRequest, UUID> {

    boolean existsByUserIdAndStatus(UUID userId, SubscriptionRequestStatus status);

    Page<SubscriptionRequest> findByUserId(UUID userId, Pageable pageable);

    Optional<SubscriptionRequest> findByIdAndUserId(UUID id, UUID userId);

    Page<SubscriptionRequest> findByStatus(SubscriptionRequestStatus status, Pageable pageable);

    Page<SubscriptionRequest> findByUserIdAndStatus(UUID userId, SubscriptionRequestStatus status, Pageable pageable);

    /** Row lock (SELECT ... FOR UPDATE): serialises approve / reject / cancel of one request. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from SubscriptionRequest r where r.id = :id")
    Optional<SubscriptionRequest> findByIdForUpdate(@Param("id") UUID id);
}
