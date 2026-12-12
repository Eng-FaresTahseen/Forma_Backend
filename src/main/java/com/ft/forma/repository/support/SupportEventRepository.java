package com.ft.forma.repository.support;

import com.ft.forma.entity.support.SupportEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SupportEventRepository extends JpaRepository<SupportEvent, UUID> {
    List<SupportEvent> findTop20ByTicketIdOrderByCreatedAtDescIdDesc(UUID ticketId);
}
