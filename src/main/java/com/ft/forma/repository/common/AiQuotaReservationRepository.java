package com.ft.forma.repository.common;

import com.ft.forma.entity.common.AiQuotaReservation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Reservation persistence. Every state change is ONE atomic conditional statement (status gate in the WHERE clause), so a
 * reservation can leave RESERVED exactly once no matter how many callers / instances race. Lookups are always scoped by
 * user id.
 */
public interface AiQuotaReservationRepository extends JpaRepository<AiQuotaReservation, UUID> {

    Optional<AiQuotaReservation> findByIdAndUserId(UUID id, UUID userId);

    Optional<AiQuotaReservation> findByUserIdAndIdempotencyKey(UUID userId, String idempotencyKey);

    String INSERT_SQL = """
            insert into ai_quota_reservation (id, user_id, ledger_id, feature, reserved_tokens, reserved_cost_usd, status,
                                              idempotency_key, created_at, expires_at)
            values (:id, :userId, :ledgerId, :feature, :tokens, :cost, 'RESERVED', cast(:key as varchar), now(), :expiresAt)
            on conflict (user_id, idempotency_key) do nothing
            """;

    String RELEASE_SQL = """
            update ai_quota_reservation set status = 'RELEASED', closed_at = now()
             where id = :id and user_id = :userId and status = 'RESERVED'
            """;

    String RELEASE_EXPIRED_SQL = """
            update ai_quota_reservation set status = 'RELEASED', closed_at = now()
             where id = :id and status = 'RESERVED' and expires_at <= :now
            """;

    /** Inserts a RESERVED row. 0 = an identical (user, idempotency_key) already exists (replay). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = INSERT_SQL, nativeQuery = true)
    int insertReserved(@Param("id") UUID id, @Param("userId") UUID userId, @Param("ledgerId") UUID ledgerId,
                       @Param("feature") String feature, @Param("tokens") long tokens, @Param("cost") BigDecimal cost,
                       @Param("key") String key, @Param("expiresAt") Instant expiresAt);

    /** RESERVED -> RELEASED for the OWNER only. 1 = this call released it; 0 = not found / not owner / already closed. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = RELEASE_SQL, nativeQuery = true)
    int markReleased(@Param("id") UUID id, @Param("userId") UUID userId);

    /** RESERVED -> RELEASED only if genuinely expired. 1 = released by this call. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = RELEASE_EXPIRED_SQL, nativeQuery = true)
    int markExpiredReleased(@Param("id") UUID id, @Param("now") Instant now);

    String SETTLE_SQL = """
            update ai_quota_reservation
               set status = 'SETTLED', closed_at = now(), operation_id = :op, outcome = :outcome,
                   usage_accuracy = :accuracy, cost_status = :costStatus,
                   actual_input_tokens = :inTok, actual_output_tokens = :outTok, actual_total_tokens = :totTok,
                   actual_cost_usd = :cost, token_delta = :tokDelta, cost_delta_usd = :costDelta,
                   released_tokens = :relTok, released_cost_usd = :relCost,
                   overage_tokens = :ovTok, overage_cost_usd = :ovCost, provider_attempts = :attempts
             where id = :id and user_id = :userId and status = 'RESERVED'
            """;

    /**
     * RESERVED -> SETTLED for the OWNER only, in ONE gated statement (the row lock makes a concurrent settle / release /
     * expiry wait, then match 0 rows). 1 = this call settled it. A second settlement of the same logical operation by
     * the same user violates uk_ai_quota_res_user_operation and the whole transaction rolls back.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = SETTLE_SQL, nativeQuery = true)
    int markSettled(@Param("id") UUID id, @Param("userId") UUID userId, @Param("op") UUID operationId,
                    @Param("outcome") String outcome, @Param("accuracy") String usageAccuracy,
                    @Param("costStatus") String costStatus, @Param("inTok") Long inputTokens,
                    @Param("outTok") Long outputTokens, @Param("totTok") Long totalTokens,
                    @Param("cost") BigDecimal actualCost, @Param("tokDelta") Long tokenDelta,
                    @Param("costDelta") BigDecimal costDelta, @Param("relTok") Long releasedTokens,
                    @Param("relCost") BigDecimal releasedCost, @Param("ovTok") long overageTokens,
                    @Param("ovCost") BigDecimal overageCost, @Param("attempts") Integer providerAttempts);

    /** Monitoring: settled reservations that exceeded what they reserved, newest first. */
    @Query(value = "select * from ai_quota_reservation where status = 'SETTLED' and (overage_tokens > 0 or overage_cost_usd > 0) "
            + "and closed_at >= :since order by closed_at desc limit :limit", nativeQuery = true)
    List<AiQuotaReservation> findOverages(@Param("since") Instant since, @Param("limit") int limit);

    /** Candidates for the reaper (bounded, oldest first). The gate statement above decides who actually releases. */
    @Query(value = "select id from ai_quota_reservation where status = 'RESERVED' and expires_at <= :now order by expires_at limit :limit",
            nativeQuery = true)
    List<UUID> findExpiredIds(@Param("now") Instant now, @Param("limit") int limit);
}
