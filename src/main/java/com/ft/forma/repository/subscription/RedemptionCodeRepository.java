package com.ft.forma.repository.subscription;

import com.ft.forma.entity.subscription.RedemptionCode;
import com.ft.forma.entity.subscription.RedemptionCodeStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface RedemptionCodeRepository extends JpaRepository<RedemptionCode, UUID> {

    boolean existsByCodeHash(String codeHash);

    /** Row lock (SELECT ... FOR UPDATE) by hash: serialises two simultaneous redemptions of the same code. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from RedemptionCode c where c.codeHash = :hash")
    Optional<RedemptionCode> findByCodeHashForUpdate(@Param("hash") String hash);

    /** Row lock by id: serialises revoke against redeem. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from RedemptionCode c where c.id = :id")
    Optional<RedemptionCode> findByIdForUpdate(@Param("id") UUID id);

    Page<RedemptionCode> findByStatus(RedemptionCodeStatus status, Pageable pageable);

    /** ACTIVE and not past its deadline. */
    @Query("select c from RedemptionCode c where c.status = :active and (c.redeemBefore is null or c.redeemBefore > :now)")
    Page<RedemptionCode> findUsable(@Param("active") RedemptionCodeStatus active, @Param("now") Instant now, Pageable pageable);

    /** ACTIVE but past its deadline (derived EXPIRED). */
    @Query("select c from RedemptionCode c where c.status = :active and c.redeemBefore is not null and c.redeemBefore <= :now")
    Page<RedemptionCode> findExpired(@Param("active") RedemptionCodeStatus active, @Param("now") Instant now, Pageable pageable);
}
