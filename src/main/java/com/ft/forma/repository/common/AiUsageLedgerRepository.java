package com.ft.forma.repository.common;

import com.ft.forma.entity.common.AiUsageLedger;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Ledger persistence. Writes are single atomic SQL statements (INSERT ... ON CONFLICT) so concurrent callers can never
 * create a duplicate (user, period) row, and the refresh SETS totals recomputed from ai_usage_event (never adds), so it
 * is idempotent. Aggregation runs in the database, one statement, no rows loaded into Java.
 *
 * Rules (documented in docs/AI_USAGE_LEDGER_3C2B.md):
 *  - rows without user_id or operation_id (system / pre-3B-1 events) are excluded: they cannot be attributed or grouped;
 *  - USER dimension = the first successful attempt of each operation, tokens only when usage_accuracy = 'ACTUAL';
 *  - PROVIDER dimension = every attempt; cost = PROVIDER_REPORTED/CALCULATED cost_usd; UNKNOWN counted, never zero.
 */
public interface AiUsageLedgerRepository extends JpaRepository<AiUsageLedger, UUID> {

    Optional<AiUsageLedger> findByUserIdAndPeriodStart(UUID userId, Instant periodStart);

    /** Creates an empty ledger if absent. Returns 1 when inserted, 0 when it already existed (race-safe). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            insert into ai_usage_ledger (id, user_id, period_start, period_end, created_at, updated_at)
            values (gen_random_uuid(), :userId, :periodStart, :periodEnd, now(), now())
            on conflict (user_id, period_start) do nothing
            """, nativeQuery = true)
    int insertIfAbsent(@Param("userId") UUID userId, @Param("periodStart") Instant periodStart,
                       @Param("periodEnd") Instant periodEnd);

    String UPSERT_HEAD = """
            with ev as (
              select user_id, operation_id, attempt_seq, attempt_status, usage_accuracy,
                     input_tokens, output_tokens, total_tokens, cost_status, cost_usd
              from ai_usage_event
              where created_at >= :periodStart and created_at < :periodEnd
                and user_id is not null and operation_id is not null
            """;

    String UPSERT_TAIL = """
            ),
            done as (
              select distinct on (user_id, operation_id)
                     user_id, usage_accuracy, input_tokens, output_tokens, total_tokens
              from ev where attempt_status = 'SUCCESS'
              order by user_id, operation_id, attempt_seq
            ),
            att as (
              select user_id, count(*) as attempts,
                     coalesce(sum(case when cost_status in ('PROVIDER_REPORTED','CALCULATED') then cost_usd end), 0) as cost,
                     sum(case when cost_status = 'UNKNOWN' then 1 else 0 end) as unknown_attempts
              from ev group by user_id
            ),
            dn as (
              select user_id, count(*) as ops,
                     sum(case when usage_accuracy = 'ACTUAL' then 0 else 1 end) as unmetered,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL' then input_tokens end), 0) as in_tok,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL' then output_tokens end), 0) as out_tok,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL'
                                       then coalesce(total_tokens, input_tokens + output_tokens) end), 0) as tot_tok
              from done group by user_id
            )
            insert into ai_usage_ledger (id, user_id, period_start, period_end, input_tokens, output_tokens, total_tokens,
                   completed_operations, unmetered_operations, provider_attempts, provider_cost_usd,
                   unknown_cost_attempts, created_at, updated_at)
            select gen_random_uuid(), a.user_id, :periodStart, :periodEnd,
                   coalesce(d.in_tok, 0), coalesce(d.out_tok, 0), coalesce(d.tot_tok, 0),
                   coalesce(d.ops, 0), coalesce(d.unmetered, 0), a.attempts, a.cost, a.unknown_attempts, now(), now()
            from att a
            join users u on u.id = a.user_id
            left join dn d on d.user_id = a.user_id
            on conflict (user_id, period_start) do update set
                   input_tokens = excluded.input_tokens, output_tokens = excluded.output_tokens,
                   total_tokens = excluded.total_tokens, completed_operations = excluded.completed_operations,
                   unmetered_operations = excluded.unmetered_operations, provider_attempts = excluded.provider_attempts,
                   provider_cost_usd = excluded.provider_cost_usd, unknown_cost_attempts = excluded.unknown_cost_attempts,
                   updated_at = now()
            """;

    /**
     * Recomputes ONE user's ledger for the period (insert or overwrite). Idempotent. A user with no event in the period
     * gets no row from this statement (use insertIfAbsent for an empty ledger). Every attempt row counts as an
     * attempt, so completed operations always have at least one attempt and join into att.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = UPSERT_HEAD + " and user_id = :userId " + UPSERT_TAIL, nativeQuery = true)
    int refreshUser(@Param("userId") UUID userId, @Param("periodStart") Instant periodStart,
                    @Param("periodEnd") Instant periodEnd);

    /** Same recomputation for every user with events in the period (backfill / month close). Idempotent. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = UPSERT_HEAD + UPSERT_TAIL, nativeQuery = true)
    int refreshAllUsers(@Param("periodStart") Instant periodStart, @Param("periodEnd") Instant periodEnd);

    // ------------------------------------------------------------------ 3C-2C pending amounts

    String ADD_PENDING_SQL = """
            update ai_usage_ledger
               set pending_tokens = pending_tokens + :tokens, pending_cost_usd = pending_cost_usd + :cost, updated_at = now()
             where id = :ledgerId
               and total_tokens + pending_tokens + :tokens <= :tokenLimit
               and provider_cost_usd + pending_cost_usd + :cost <= :costLimit
            """;

    String SUBTRACT_PENDING_SQL = """
            update ai_usage_ledger
               set pending_tokens = pending_tokens - :tokens, pending_cost_usd = pending_cost_usd - :cost, updated_at = now()
             where id = :ledgerId
            """;

    /**
     * ATOMIC check-and-reserve: the row lock taken by this UPDATE serialises concurrent reservations of one user, and the
     * WHERE clause is re-evaluated against the committed row, so capacity available once can be reserved once. Returns 1
     * when reserved, 0 when EITHER the token or the cost allowance would be exceeded (nothing changed).
     * available = limit - used (settled, from the ledger) - pending.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = ADD_PENDING_SQL, nativeQuery = true)
    int addPending(@Param("ledgerId") UUID ledgerId, @Param("tokens") long tokens, @Param("cost") java.math.BigDecimal cost,
                   @Param("tokenLimit") long tokenLimit, @Param("costLimit") java.math.BigDecimal costLimit);

    /** Gives pending amounts back. A CHECK (pending >= 0) makes any double release fail loudly instead of going negative. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = SUBTRACT_PENDING_SQL, nativeQuery = true)
    int subtractPending(@Param("ledgerId") UUID ledgerId, @Param("tokens") long tokens, @Param("cost") java.math.BigDecimal cost);
}
