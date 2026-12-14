package com.ft.forma.repository.subscription;

import com.ft.forma.entity.subscription.SubscriptionTerm;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 3C-3A: read access to subscription terms (no write path is wired into the existing workflows yet). */
public interface SubscriptionTermRepository extends JpaRepository<SubscriptionTerm, UUID>, JpaSpecificationExecutor<SubscriptionTerm> {

    Optional<SubscriptionTerm> findFirstByUserIdAndStatus(UUID userId, SubscriptionTerm.Status status);

    List<SubscriptionTerm> findByUserIdOrderByCreatedAtDesc(UUID userId);

    /** 3C-3D: one user's terms, paged (the caller supplies the sort). */
    Page<SubscriptionTerm> findByUserId(UUID userId, Pageable pageable);

    /**
     * 3C-3C: users that have an ACTIVE term whose end has been reached (end <= now). A term without an end never expires.
     * Read-only candidate list, earliest end first (3C-3E1); the expiry itself is re-checked under the user row lock.
     */
    @Query("select t.userId from SubscriptionTerm t where t.status = :status "
            + "and t.currentPeriodEnd is not null and t.currentPeriodEnd <= :now "
            + "group by t.userId order by min(t.currentPeriodEnd) asc, t.userId asc")
    List<UUID> findUserIdsWithDueTerm(@Param("status") SubscriptionTerm.Status status, @Param("now") Instant now, Pageable pageable);
}
