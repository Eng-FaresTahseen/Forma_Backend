package com.ft.forma.repository.support;

import com.ft.forma.entity.support.SupportMessage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** PUBLIC messages only. Internal notes have their own repository. */
public interface SupportMessageRepository extends JpaRepository<SupportMessage, UUID> {
    Page<SupportMessage> findByTicketId(UUID ticketId, Pageable pageable);
}
