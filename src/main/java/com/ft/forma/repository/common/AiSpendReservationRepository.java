package com.ft.forma.repository.common;

import com.ft.forma.entity.common.AiSpendReservation;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.math.BigDecimal;
import java.util.UUID;

/** Read side of spend reservations (admin only). */
public interface AiSpendReservationRepository extends JpaRepository<AiSpendReservation, UUID> {

    Page<AiSpendReservation> findByStatus(String status, Pageable pageable);

    Page<AiSpendReservation> findByUnknownCostTrue(Pageable pageable);

    Page<AiSpendReservation> findByOverrunUsdGreaterThan(BigDecimal threshold, Pageable pageable);
}
