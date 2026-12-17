package com.ft.forma.repository.identity;

import com.ft.forma.entity.identity.PasswordResetChallenge;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface PasswordResetChallengeRepository extends JpaRepository<PasswordResetChallenge, UUID> {

    Optional<PasswordResetChallenge> findByUserId(UUID userId);

    /**
     * Atomic single-use consume: one conditional UPDATE. It succeeds (returns 1) only if the row is still unconsumed,
     * unexpired, under the attempt limit and holds exactly this hash. Two concurrent requests presenting the same valid
     * code cannot both get 1: the database serialises the two statements on the row, and the second one no longer
     * matches "consumed_at IS NULL". The caller runs it in the same transaction as the password update.
     * The persistence context is not cleared on purpose: the caller does not save the (now stale) challenge entity.
     */
    @Modifying(flushAutomatically = true)
    @Query("update PasswordResetChallenge c set c.consumedAt = :now "
            + "where c.id = :id and c.consumedAt is null and c.codeHash = :hash "
            + "and c.expiresAt > :now and c.failedAttempts < :maxAttempts")
    int consumeIfValid(@Param("id") UUID id,
                       @Param("hash") String hash,
                       @Param("now") Instant now,
                       @Param("maxAttempts") int maxAttempts);
}
