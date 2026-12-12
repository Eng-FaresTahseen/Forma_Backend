package com.ft.forma.repository.support;

import com.ft.forma.entity.support.SupportInternalNote;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** Only AdminSupportService may use this repository. */
public interface SupportInternalNoteRepository extends JpaRepository<SupportInternalNote, UUID> {
    Page<SupportInternalNote> findByTicketId(UUID ticketId, Pageable pageable);
}
