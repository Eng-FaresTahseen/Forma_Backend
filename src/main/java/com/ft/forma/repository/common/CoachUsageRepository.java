package com.ft.forma.repository.common;

import com.ft.forma.entity.common.CoachUsage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public interface CoachUsageRepository extends JpaRepository<CoachUsage, UUID> {

    /** Adds 1 for today, creating the row on the first message. Atomic (one statement). */
    @Modifying
    @Query(value = """
            INSERT INTO coach_usage (id, user_id, usage_date, message_count)
            VALUES (gen_random_uuid(), :userId, :day, 1)
            ON CONFLICT (user_id, usage_date)
            DO UPDATE SET message_count = coach_usage.message_count + 1
            """, nativeQuery = true)
    void upsertIncrement(@Param("userId") UUID userId, @Param("day") LocalDate day);

    @Modifying
    @Query(value = """
            UPDATE coach_usage
            SET message_count = GREATEST(message_count - 1, 0)
            WHERE user_id = :userId AND usage_date = :day
            """, nativeQuery = true)
    void decrement(@Param("userId") UUID userId, @Param("day") LocalDate day);

    @Query(value = """
            SELECT message_count FROM coach_usage
            WHERE user_id = :userId AND usage_date = :day
            """, nativeQuery = true)
    Optional<Integer> findCount(@Param("userId") UUID userId, @Param("day") LocalDate day);
}
