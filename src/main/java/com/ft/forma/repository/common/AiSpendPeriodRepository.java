package com.ft.forma.repository.common;

import com.ft.forma.entity.common.AiSpendPeriod;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

/** Read side of the 3B-3 spend ledger (admin only). Writes go through PostgresSpendStore. */
public interface AiSpendPeriodRepository extends JpaRepository<AiSpendPeriod, AiSpendPeriod.Pk> {

    List<AiSpendPeriod> findByPeriodTypeAndPeriodStart(String periodType, LocalDate periodStart);

    Page<AiSpendPeriod> findByScope(String scope, Pageable pageable);

    Page<AiSpendPeriod> findByPeriodType(String periodType, Pageable pageable);

    Page<AiSpendPeriod> findByScopeAndPeriodType(String scope, String periodType, Pageable pageable);
}
