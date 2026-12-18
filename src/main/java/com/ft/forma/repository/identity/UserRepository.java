package com.ft.forma.repository.identity;

import com.ft.forma.entity.identity.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {
    boolean existsByEmail(String email);
    boolean existsByEmailIgnoreCase(String email);
    boolean existsByPublicId(String publicId);
    Optional<User> findByGoogleSubject(String googleSubject);
    Optional<User> findByEmail(String email);
    Optional<User> findByEmailIgnoreCase(String email);
    Optional<User> findByPublicId(String publicId);

    /** The stored role of one user without loading the entity (empty = no such user). */
    @Query(value = "SELECT COALESCE(role, 'USER') FROM users WHERE id = :id", nativeQuery = true)
    Optional<String> findRoleNameById(@Param("id") UUID id);

    /** Email verification flag of one user without loading the entity (empty = no such user). */
    @Query(value = "SELECT COALESCE(email_verified, TRUE) FROM users WHERE id = :id", nativeQuery = true)
    Optional<Boolean> findEmailVerifiedById(@Param("id") UUID id);

    @Query(value = "SELECT EXISTS (SELECT 1 FROM users WHERE role = :role)", nativeQuery = true)
    boolean existsByRole(@Param("role") String role);

    /**
     * First-admin bootstrap: makes ONE existing user ADMIN, and only while no administrator
     * exists (a single atomic statement, safe if two instances start at the same time).
     * Returns the number of rows changed (1 or 0).
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE users SET role = 'ADMIN' WHERE id = :id "
            + "AND NOT EXISTS (SELECT 1 FROM users a WHERE a.role = 'ADMIN')", nativeQuery = true)
    int promoteToAdminIfNoAdmin(@Param("id") UUID id);
    /**
     * Row lock on one user (SELECT id ... FOR UPDATE). A native id-only query on purpose: locking the
     * entity would join the eager one-to-one relations, and PostgreSQL refuses FOR UPDATE on the
     * nullable side of an outer join. Load the entity AFTER this call, in the same transaction.
     */
    @Query(value = "SELECT id FROM users WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<UUID> lockById(@Param("id") UUID id);

    /** 3C-3C: users whose stored Forma Pro has an expiry that has been reached (expiry <= now). Read-only candidate list. */
    @Query("select u.id from User u where u.subscriptionPlan is not null and u.subscriptionExpiresAt is not null "
            + "and u.subscriptionExpiresAt <= :now order by u.subscriptionExpiresAt asc, u.id asc")
    List<UUID> findIdsWithExpiredStoredPro(@Param("now") Instant now, Pageable pageable);
}
