package com.ft.forma.repository.subscription;

import com.ft.forma.entity.subscription.SubscriptionTerm;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 3C-3A: read access to subscription terms (no write path is wired into the existing workflows yet). */
public interface SubscriptionTermRepository extends JpaRepository<SubscriptionTerm, UUID> {

    Optional<SubscriptionTerm> findFirstByUserIdAndStatus(UUID userId, SubscriptionTerm.Status status);

    List<SubscriptionTerm> findByUserIdOrderByCreatedAtDesc(UUID userId);
}
