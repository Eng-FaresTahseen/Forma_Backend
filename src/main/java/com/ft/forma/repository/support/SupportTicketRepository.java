package com.ft.forma.repository.support;

import com.ft.forma.entity.support.SupportTicket;
import com.ft.forma.entity.support.SupportTicketStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface SupportTicketRepository extends JpaRepository<SupportTicket, UUID> {

    Page<SupportTicket> findByUserId(UUID userId, Pageable pageable);

    /** Ownership-checked read: another user's id is indistinguishable from an unknown id. */
    Optional<SupportTicket> findByIdAndUserId(UUID id, UUID userId);

    /** Used under the user-row lock for the open-ticket cap. */
    long countByUserIdAndStatusNot(UUID userId, SupportTicketStatus status);

    /** Row lock (SELECT ... FOR UPDATE): serialises messages, status changes, assignment and read markers of one ticket. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from SupportTicket t where t.id = :id")
    Optional<SupportTicket> findByIdForUpdate(@Param("id") UUID id);
}
