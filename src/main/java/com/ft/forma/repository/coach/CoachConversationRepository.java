package com.ft.forma.repository.coach;

import com.ft.forma.entity.coach.CoachConversation;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every lookup takes the user id: a conversation of another user is simply "not found". */
public interface CoachConversationRepository extends JpaRepository<CoachConversation, UUID> {

    Optional<CoachConversation> findByIdAndUserId(UUID id, UUID userId);

    /** Row lock: appends to one conversation are serialised so seq numbers never collide. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CoachConversation c where c.id = :id and c.userId = :userId")
    Optional<CoachConversation> lockByIdAndUserId(@Param("id") UUID id, @Param("userId") UUID userId);

    List<CoachConversation> findByUserIdAndArchivedOrderByUpdatedAtDesc(
            UUID userId, boolean archived, Pageable pageable);

    /**
     * Stores a new summary only if nobody else moved summaryThroughSeq meanwhile (duplicate or
     * concurrent requests): returns 1 when applied, 0 when it was a no-op.
     */
    @Modifying
    @Query("""
            update CoachConversation c
               set c.summary = :summary, c.summaryThroughSeq = :newThrough
             where c.id = :id
               and c.summaryThroughSeq = :expected
               and :newThrough > c.summaryThroughSeq
            """)
    int applySummary(@Param("id") UUID id,
                     @Param("expected") long expected,
                     @Param("newThrough") long newThrough,
                     @Param("summary") String summary);
}
