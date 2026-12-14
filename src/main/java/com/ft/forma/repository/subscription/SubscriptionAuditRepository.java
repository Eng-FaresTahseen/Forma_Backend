package com.ft.forma.repository.subscription;

import com.ft.forma.entity.subscription.SubscriptionAudit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SubscriptionAuditRepository extends JpaRepository<SubscriptionAudit, UUID> {
    List<SubscriptionAudit> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    /** 3C-3D: the audit rows that touched one term (rows written before 3C-3B carry no term id). */
    List<SubscriptionAudit> findByTermIdOrderByCreatedAtDesc(UUID termId, Pageable pageable);

    /** 3C-3D: one user's audit trail, paged (the caller supplies the sort). */
    Page<SubscriptionAudit> findByUserId(UUID userId, Pageable pageable);
}
