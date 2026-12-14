package com.ft.forma.service;

import com.ft.forma.repository.common.CoachUsageRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

/** Counts coach messages per user per day. "Today" follows coach.quota-timezone. */
@Service
public class CoachQuotaService {

    private final CoachUsageRepository repository;
    private final ZoneId zone;

    public CoachQuotaService(
            CoachUsageRepository repository,
            @Value("${coach.quota-timezone:UTC}") String zoneId
    ) {
        this.repository = repository;
        ZoneId z;
        try {
            z = ZoneId.of(zoneId.trim());
        } catch (Exception e) {
            z = ZoneOffset.UTC; // a typo in the setting must not stop the app
        }
        this.zone = z;
    }

    private LocalDate today() {
        return LocalDate.now(zone);
    }

    /**
     * Uses up one message and returns how many are used today INCLUDING this one.
     * Both statements run in one transaction: after our update we hold the row lock,
     * so the count we read is exactly ours even with parallel requests.
     */
    @Transactional
    public int consume(UUID userId) {
        LocalDate day = today();
        repository.upsertIncrement(userId, day);
        return repository.findCount(userId, day).orElse(1);
    }

    /** Gives one message back (the answer failed, or the limit was already reached). */
    @Transactional
    public void refund(UUID userId) {
        repository.decrement(userId, today());
    }

    @Transactional(readOnly = true)
    public int usedToday(UUID userId) {
        return repository.findCount(userId, today()).orElse(0);
    }

    /** Start of "today" (the same day the message allowance uses) as a UTC instant. */
    public java.time.Instant periodStart() {
        return today().atStartOfDay(zone).toInstant();
    }

    /** Start of tomorrow, the exclusive end of today's period. */
    public java.time.Instant periodEnd() {
        return today().plusDays(1).atStartOfDay(zone).toInstant();
    }
}
