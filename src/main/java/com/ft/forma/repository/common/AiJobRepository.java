package com.ft.forma.repository.common;

import com.ft.forma.ai.scheduler.AiJobStatus;
import com.ft.forma.entity.common.AiJob;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Native SQL for the shared AI scheduler. Every statement uses the database clock (now()), and every
 * state change is a conditional UPDATE (WHERE status = ...) so concurrent instances can never move a
 * ticket twice. Methods must run inside a transaction (PostgresTicketStore opens a short one).
 */
public interface AiJobRepository extends JpaRepository<AiJob, UUID> {

    // ---------------------------------------------------------------- global serialisation

    /** Blocks until this transaction owns the scheduler lock; released automatically at commit/rollback. */
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(CAST(:key AS bigint))) AS l", nativeQuery = true)
    int lockScheduler(@Param("key") long key);

    /** Non-blocking variant: false when another transaction is already dispatching. */
    @Query(value = "SELECT pg_try_advisory_xact_lock(CAST(:key AS bigint))", nativeQuery = true)
    boolean tryLockScheduler(@Param("key") long key);

    /**
     * Cheap pre-check for pollers (no lock): true when a slot is free OR some lease/wait has expired, i.e. a
     * dispatch could change something. While the system is saturated and healthy, polling stays two tiny reads.
     */
    @Query(value = """
            SELECT (SELECT count(*) FROM ai_job WHERE status IN ('GRANTED', 'RUNNING')) < CAST(:max AS bigint)
                OR EXISTS (SELECT 1 FROM ai_job WHERE status IN ('GRANTED', 'RUNNING') AND lease_expires_at <= now())
                OR EXISTS (SELECT 1 FROM ai_job WHERE status = 'QUEUED' AND deadline_at <= now())
            """, nativeQuery = true)
    boolean dispatchPossible(@Param("max") int max);

    // ---------------------------------------------------------------- reaping

    @Modifying
    @Query(value = """
            UPDATE ai_job
               SET status = 'EXPIRED', outcome = 'LEASE_EXPIRED', finished_at = now(), lease_expires_at = NULL
             WHERE status IN ('GRANTED', 'RUNNING') AND lease_expires_at <= now()
            """, nativeQuery = true)
    int expireLeases();

    @Modifying
    @Query(value = """
            UPDATE ai_job
               SET status = 'TIMED_OUT', outcome = 'WAIT_EXPIRED', finished_at = now()
             WHERE status = 'QUEUED' AND deadline_at <= now()
            """, nativeQuery = true)
    int expireWaiting();

    // ---------------------------------------------------------------- counts (inside the scheduler lock)

    long countByStatusIn(Collection<AiJobStatus> statuses);

    long countByStatus(AiJobStatus status);

    long countByStatusAndPlan(AiJobStatus status, String plan);

    long countByUserIdAndStatusIn(UUID userId, Collection<AiJobStatus> statuses);

    // ---------------------------------------------------------------- admission

    @Modifying
    @Query(value = """
            INSERT INTO ai_job (id, user_id, plan, feature, capability, priority_boost_seconds, status,
                                owner_instance, enqueued_at, deadline_at, attempts)
            VALUES (:id, :userId, :plan, :feature, :capability, :boost, 'QUEUED',
                    :owner, now(), now() + (CAST(:waitSeconds AS double precision) * INTERVAL '1 second'), 0)
            """, nativeQuery = true)
    int insertQueued(@Param("id") UUID id, @Param("userId") UUID userId, @Param("plan") String plan,
                     @Param("feature") String feature, @Param("capability") String capability,
                     @Param("boost") int boost, @Param("owner") String owner,
                     @Param("waitSeconds") double waitSeconds);

    /** A request that was refused at the door (queue full / user limit): kept only as an operational record. */
    @Modifying
    @Query(value = """
            INSERT INTO ai_job (id, user_id, plan, feature, capability, priority_boost_seconds, status,
                                owner_instance, enqueued_at, deadline_at, finished_at, attempts, outcome)
            VALUES (:id, :userId, :plan, :feature, :capability, :boost, 'REJECTED',
                    :owner, now(), now(), now(), 0, :outcome)
            """, nativeQuery = true)
    int insertRejected(@Param("id") UUID id, @Param("userId") UUID userId, @Param("plan") String plan,
                       @Param("feature") String feature, @Param("capability") String capability,
                       @Param("boost") int boost, @Param("owner") String owner,
                       @Param("outcome") String outcome);

    // ---------------------------------------------------------------- dispatch

    /**
     * Every ticket still waiting (the queue is bounded by ai.scheduler.max-queue-depth), locked with
     * SKIP LOCKED so a row an owner is cancelling at this very moment is simply left for the next round.
     * Columns: id, seconds waited (database clock), priority_boost_seconds.
     */
    @Query(value = """
            SELECT id,
                   CAST(EXTRACT(EPOCH FROM (now() - enqueued_at)) AS double precision),
                   priority_boost_seconds
              FROM ai_job
             WHERE status = 'QUEUED' AND deadline_at > now()
               FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Object[]> lockQueued();

    @Modifying
    @Query(value = """
            UPDATE ai_job
               SET status = 'GRANTED', claimed_at = now(), attempts = attempts + 1,
                   lease_expires_at = now() + (CAST(:leaseSeconds AS double precision) * INTERVAL '1 second')
             WHERE id IN (:ids) AND status = 'QUEUED'
            """, nativeQuery = true)
    int grant(@Param("ids") Collection<UUID> ids, @Param("leaseSeconds") double leaseSeconds);

    // ---------------------------------------------------------------- owner transitions

    @Query(value = "SELECT status FROM ai_job WHERE id = :id", nativeQuery = true)
    Optional<String> findStatusById(@Param("id") UUID id);

    @Modifying
    @Query(value = """
            UPDATE ai_job
               SET status = 'RUNNING', started_at = now(),
                   lease_expires_at = now() + (CAST(:leaseSeconds AS double precision) * INTERVAL '1 second')
             WHERE id = :id AND status = 'GRANTED' AND lease_expires_at > now()
            """, nativeQuery = true)
    int markRunning(@Param("id") UUID id, @Param("leaseSeconds") double leaseSeconds);

    @Modifying
    @Query(value = """
            UPDATE ai_job
               SET status = :status, outcome = :outcome, finished_at = now(), lease_expires_at = NULL
             WHERE id = :id AND status IN ('QUEUED', 'GRANTED')
            """, nativeQuery = true)
    int abandon(@Param("id") UUID id, @Param("status") String status, @Param("outcome") String outcome);

    @Modifying
    @Query(value = """
            UPDATE ai_job
               SET status = :status, outcome = :outcome, finished_at = now(), lease_expires_at = NULL
             WHERE id = :id AND status IN ('GRANTED', 'RUNNING')
            """, nativeQuery = true)
    int finish(@Param("id") UUID id, @Param("status") String status, @Param("outcome") String outcome);

    // ---------------------------------------------------------------- retention

    @Modifying
    @Query(value = """
            DELETE FROM ai_job
             WHERE id IN (SELECT id FROM ai_job
                           WHERE finished_at IS NOT NULL
                             AND finished_at < now() - (CAST(:retentionSeconds AS double precision) * INTERVAL '1 second')
                           LIMIT :batch)
            """, nativeQuery = true)
    int deleteFinishedOlderThan(@Param("retentionSeconds") double retentionSeconds, @Param("batch") int batch);
}
