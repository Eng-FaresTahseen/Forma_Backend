package com.ft.forma.repository.common;

import com.ft.forma.entity.common.AiUsageEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AiUsageEventRepository extends JpaRepository<AiUsageEvent, UUID> {

    /**
     * Per provider and model since a moment: {provider, model, attempts, successes,
     * inputTokens, outputTokens}. Foundation for the Milestone 2 admin analytics.
     */
    @Query("""
            select e.provider, e.model, count(e),
                   sum(case when e.success = true then 1 else 0 end),
                   sum(e.inputTokens), sum(e.outputTokens)
            from AiUsageEvent e
            where e.createdAt >= :since
            group by e.provider, e.model
            order by count(e) desc
            """)
    List<Object[]> summarySince(@Param("since") Instant since);

    long countByUserIdAndCreatedAtGreaterThanEqual(UUID userId, Instant since);
}
