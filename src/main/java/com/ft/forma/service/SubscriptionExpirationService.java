package com.ft.forma.service;

import com.ft.forma.entity.subscription.SubscriptionTerm;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.subscription.SubscriptionTermRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Transaction boundaries for subscription expiry (Milestone 3C-3C). The decision and the writes live in
 * {@link SubscriptionLifecycleService#expireIfDue}; this bean only finds candidates and gives each user ONE short transaction
 * of its own, so a failure for one user never rolls back or blocks the others. A separate bean from the scheduler on purpose
 * (the {@code @Transactional} proxy is not applied to self-calls).
 */
@Service
public class SubscriptionExpirationService {

    private final SubscriptionLifecycleService lifecycle;
    private final SubscriptionTermRepository terms;
    private final UserRepository users;

    public SubscriptionExpirationService(SubscriptionLifecycleService lifecycle, SubscriptionTermRepository terms, UserRepository users) {
        this.lifecycle = lifecycle;
        this.terms = terms;
        this.users = users;
    }

    /**
     * Candidates only: users with an ACTIVE term that has ended, plus users whose stored Pro expiry has passed (covers a user row
     * with no term). At most {@code limit} per source. The real decision is re-made under the user lock.
     */
    @Transactional(readOnly = true)
    public Set<UUID> findDueUserIds(Instant now, int limit) {
        PageRequest page = PageRequest.of(0, Math.max(1, limit));
        Set<UUID> ids = new LinkedHashSet<>(terms.findUserIdsWithDueTerm(SubscriptionTerm.Status.ACTIVE, now, page));
        ids.addAll(users.findIdsWithExpiredStoredPro(now, page));
        return ids;
    }

    /** One user, one transaction. Returns true when this call changed something (false = nothing was due, already processed, or the user is gone). */
    @Transactional
    public boolean expireUser(UUID userId) {
        return lifecycle.expireIfDue(userId);
    }
}
