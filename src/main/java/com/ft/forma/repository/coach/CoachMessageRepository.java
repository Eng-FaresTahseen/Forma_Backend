package com.ft.forma.repository.coach;

import com.ft.forma.entity.coach.CoachMessage;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CoachMessageRepository extends JpaRepository<CoachMessage, UUID> {

    Optional<CoachMessage> findByConversationIdAndClientMessageId(UUID conversationId, String clientMessageId);

    Optional<CoachMessage> findFirstByConversationIdAndReplyToSeq(UUID conversationId, Long replyToSeq);

    /** The newest messages first (for paging backwards through a conversation). */
    List<CoachMessage> findByConversationIdOrderBySeqDesc(UUID conversationId, Pageable pageable);

    List<CoachMessage> findByConversationIdAndSeqLessThanOrderBySeqDesc(
            UUID conversationId, long beforeSeq, Pageable pageable);

    /** Messages not covered by the summary yet, newest first (prompt context). */
    List<CoachMessage> findByConversationIdAndSeqGreaterThanOrderBySeqDesc(
            UUID conversationId, long afterSeq, Pageable pageable);

    /** Messages not covered by the summary yet, oldest first (summarisation input). */
    List<CoachMessage> findByConversationIdAndSeqGreaterThanOrderBySeqAsc(
            UUID conversationId, long afterSeq, Pageable pageable);

    @Modifying
    @Query("delete from CoachMessage m where m.conversationId = :conversationId")
    int deleteAllByConversation(@Param("conversationId") UUID conversationId);
}
