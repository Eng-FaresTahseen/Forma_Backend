package com.ft.forma.repository.common;

import com.ft.forma.entity.common.ImageUsage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public interface ImageUsageRepository extends JpaRepository<ImageUsage, UUID> {

    /**
     * Reserves one analysis ONLY if fewer than :limit are used today. One atomic statement:
     * the first use of the day inserts the row; later uses update it under the row lock and the
     * WHERE is re-checked against the committed value, so parallel requests can never go over.
     * Returns 1 when reserved, 0 when the limit was already reached. Callers must pass :limit >= 1
     * (a limit of 0 is refused before this runs).
     */
    @Modifying
    @Query(value = """
            INSERT INTO image_usage (id, user_id, usage_date, usage_count)
            VALUES (gen_random_uuid(), :userId, :day, 1)
            ON CONFLICT (user_id, usage_date)
            DO UPDATE SET usage_count = image_usage.usage_count + 1
            WHERE image_usage.usage_count < :limit
            """, nativeQuery = true)
    int reserve(@Param("userId") UUID userId, @Param("day") LocalDate day, @Param("limit") int limit);

    @Modifying
    @Query(value = """
            UPDATE image_usage
            SET usage_count = GREATEST(usage_count - 1, 0)
            WHERE user_id = :userId AND usage_date = :day
            """, nativeQuery = true)
    void decrement(@Param("userId") UUID userId, @Param("day") LocalDate day);

    @Query(value = """
            SELECT usage_count FROM image_usage
            WHERE user_id = :userId AND usage_date = :day
            """, nativeQuery = true)
    Optional<Integer> findCount(@Param("userId") UUID userId, @Param("day") LocalDate day);
}
