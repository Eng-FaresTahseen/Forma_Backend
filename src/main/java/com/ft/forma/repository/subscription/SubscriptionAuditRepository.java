package com.ft.forma.repository.subscription;

import com.ft.forma.entity.subscription.SubscriptionAudit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SubscriptionAuditRepository extends JpaRepository<SubscriptionAudit, UUID> {
    List<SubscriptionAudit> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);
}
