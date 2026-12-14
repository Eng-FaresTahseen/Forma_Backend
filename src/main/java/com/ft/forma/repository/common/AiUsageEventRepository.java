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

    boolean existsByOperationIdAndAttemptSeq(UUID operationId, Integer attemptSeq);

    /** 3C-2D: provider attempts stored for one user's logical operation (settlement precondition / metadata). */
    long countByUserIdAndOperationId(UUID userId, UUID operationId);

    /**
     * 3C-2E: provider cost of ALL stored attempts of one user's logical operation (internal; never exposed to a user API):
     * {sumCostUsd (null when no attempt has a cost), attemptsWithUnknownCost}.
     */
    @Query("""
            select sum(e.costUsd), sum(case when e.costStatus = 'UNKNOWN' then 1 else 0 end)
            from AiUsageEvent e
            where e.userId = :userId and e.operationId = :operationId
            """)
    List<Object[]> operationCost(@Param("userId") UUID userId, @Param("operationId") UUID operationId);

    /** 3C-2D: whether the operation has a successful attempt (the one the 3C-2B ledger charges the user for). */
    boolean existsByUserIdAndOperationIdAndAttemptStatus(UUID userId, UUID operationId, String attemptStatus);

    /**
     * One row per user and period over ACTUAL attempts only:
     * {inputTokens, outputTokens, totalTokens, actualAttempts}. total = provider total when it
     * reported one, else input + output. Legacy (pre-3B-1) rows have no accuracy and are excluded.
     */
    @Query("""
            select coalesce(sum(e.inputTokens), 0), coalesce(sum(e.outputTokens), 0),
                   coalesce(sum(coalesce(e.totalTokens, e.inputTokens + e.outputTokens)), 0), count(e)
            from AiUsageEvent e
            where e.userId = :userId and e.createdAt >= :from and e.createdAt < :to
              and e.usageAccuracy = 'ACTUAL'
            """)
    List<Object[]> actualTokenTotals(@Param("userId") UUID userId, @Param("from") Instant from,
                                     @Param("to") Instant to);

    /** Attempts in the period whose usage is not ACTUAL (failed, unreported, estimated, legacy). */
    @Query("""
            select count(e) from AiUsageEvent e
            where e.userId = :userId and e.createdAt >= :from and e.createdAt < :to
              and (e.usageAccuracy is null or e.usageAccuracy <> 'ACTUAL')
            """)
    long countNonActual(@Param("userId") UUID userId, @Param("from") Instant from, @Param("to") Instant to);

    // ------------------------------------------------------------------ 3B-2 cost aggregates (admin/internal only)
    // Row shape after the key columns: attempts, providerReportedUsd, calculatedUsd, unknownCostAttempts,
    // noUsageAttempts, actualInputTokens, actualOutputTokens. Sums can be null: callers map null -> 0.

    String COST_METRICS = """
            count(e),
            sum(case when e.costStatus = 'PROVIDER_REPORTED' then e.costUsd end),
            sum(case when e.costStatus = 'CALCULATED' then e.costUsd end),
            sum(case when e.costStatus = 'UNKNOWN' then 1 else 0 end),
            sum(case when e.costStatus = 'NO_USAGE' then 1 else 0 end),
            sum(case when e.usageAccuracy = 'ACTUAL' then e.inputTokens end),
            sum(case when e.usageAccuracy = 'ACTUAL' then e.outputTokens end)
            """;

    @Query("select e.provider, e.model, " + COST_METRICS + """
            from AiUsageEvent e where e.createdAt >= :from and e.createdAt < :to
            group by e.provider, e.model order by e.provider, e.model
            """)
    List<Object[]> costByProviderModel(@Param("from") Instant from, @Param("to") Instant to);

    @Query("select e.feature, " + COST_METRICS + """
            from AiUsageEvent e where e.createdAt >= :from and e.createdAt < :to
            group by e.feature order by e.feature
            """)
    List<Object[]> costByFeature(@Param("from") Instant from, @Param("to") Instant to);

    /** Admin reporting only. Never expose to a normal user API. */
    @Query("select e.userId, " + COST_METRICS + """
            from AiUsageEvent e where e.createdAt >= :from and e.createdAt < :to
            group by e.userId order by e.userId
            """)
    List<Object[]> costByUser(@Param("from") Instant from, @Param("to") Instant to);

    @Query("select 'ALL', " + COST_METRICS + """
            from AiUsageEvent e where e.createdAt >= :from and e.createdAt < :to
            """)
    List<Object[]> costTotal(@Param("from") Instant from, @Param("to") Instant to);

    /** Key = UTC day, e.g. 2026-12-13. */
    @Query(value = """
            select to_char(created_at at time zone 'UTC', 'YYYY-MM-DD'),
                   count(*),
                   sum(case when cost_status = 'PROVIDER_REPORTED' then cost_usd end),
                   sum(case when cost_status = 'CALCULATED' then cost_usd end),
                   sum(case when cost_status = 'UNKNOWN' then 1 else 0 end),
                   sum(case when cost_status = 'NO_USAGE' then 1 else 0 end),
                   sum(case when usage_accuracy = 'ACTUAL' then input_tokens end),
                   sum(case when usage_accuracy = 'ACTUAL' then output_tokens end)
            from ai_usage_event where created_at >= :from and created_at < :to
            group by 1 order by 1
            """, nativeQuery = true)
    List<Object[]> costByDay(@Param("from") Instant from, @Param("to") Instant to);

    /** Key = UTC month, e.g. 2026-12. */
    @Query(value = """
            select to_char(created_at at time zone 'UTC', 'YYYY-MM'),
                   count(*),
                   sum(case when cost_status = 'PROVIDER_REPORTED' then cost_usd end),
                   sum(case when cost_status = 'CALCULATED' then cost_usd end),
                   sum(case when cost_status = 'UNKNOWN' then 1 else 0 end),
                   sum(case when cost_status = 'NO_USAGE' then 1 else 0 end),
                   sum(case when usage_accuracy = 'ACTUAL' then input_tokens end),
                   sum(case when usage_accuracy = 'ACTUAL' then output_tokens end)
            from ai_usage_event where created_at >= :from and created_at < :to
            group by 1 order by 1
            """, nativeQuery = true)
    List<Object[]> costByMonth(@Param("from") Instant from, @Param("to") Instant to);

    // ------------------------------------------------------------------ 3B-3 spend recovery

    /** {costStatus, costUsd} of one attempt, used to recover an abandoned spend reservation. Empty = no event stored. */
    @Query("select e.costStatus, e.costUsd from AiUsageEvent e where e.operationId = :op and e.attemptSeq = :seq")
    List<Object[]> costOfAttempt(@Param("op") UUID operationId, @Param("seq") Integer attemptSeq);
}
