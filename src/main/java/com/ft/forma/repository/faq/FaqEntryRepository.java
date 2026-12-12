package com.ft.forma.repository.faq;

import com.ft.forma.entity.faq.FaqCategory;
import com.ft.forma.entity.faq.FaqEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface FaqEntryRepository extends JpaRepository<FaqEntry, UUID> {

    // Explicit finder methods instead of one "optional filter" query: null parameters in JPQL are a known
    // PostgreSQL type-inference trap and cannot be verified here (nothing is run in this milestone).
    Page<FaqEntry> findByActiveTrue(Pageable pageable);
    Page<FaqEntry> findByActiveTrueAndCategory(FaqCategory category, Pageable pageable);
    Page<FaqEntry> findByActive(boolean active, Pageable pageable);
    Page<FaqEntry> findByActiveAndCategory(boolean active, FaqCategory category, Pageable pageable);
    Page<FaqEntry> findByCategory(FaqCategory category, Pageable pageable);
}
