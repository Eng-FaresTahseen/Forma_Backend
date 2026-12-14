package com.ft.forma.service;

import com.ft.forma.entity.common.AiUsageLedger;
import com.ft.forma.repository.common.AiUsageLedgerRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistent monthly AI usage ledger (Milestone 3C-2B). INTERNAL service: no controller, and the caller must pass the
 * authenticated user's id from the server-side security context, never a client-supplied id. Nothing here enforces a
 * limit, reserves quota or hooks into AI calls; later milestones call {@link #refresh} before they read.
 */
@Service
public class AiUsageLedgerService {

    private static final Logger log = LoggerFactory.getLogger(AiUsageLedgerService.class);

    private final AiUsageLedgerRepository repository;
    private final ZoneId zone;
    private final Clock clock;

    @Autowired
    public AiUsageLedgerService(AiUsageLedgerRepository repository,
                                @Value("${coach.quota-timezone:UTC}") String timezone) {
        this(repository, resolve(timezone), Clock.systemUTC());
    }

    AiUsageLedgerService(AiUsageLedgerRepository repository, ZoneId zone, Clock clock) {
        this.repository = repository;
        this.zone = zone;
        this.clock = clock;
    }

    private static ZoneId resolve(String timezone) {
        try {
            return ZoneId.of(timezone.trim());
        } catch (RuntimeException e) {
            log.warn("Ledger: unknown time zone '{}', using UTC.", timezone);
            return ZoneId.of("UTC");
        }
    }

    public ZoneId zone() {
        return zone;
    }

    public AiUsageLedgerPeriods.Period currentPeriod() {
        return AiUsageLedgerPeriods.at(clock.instant(), zone);
    }

    public AiUsageLedgerPeriods.Period period(YearMonth month) {
        return AiUsageLedgerPeriods.of(month, zone);
    }

    /** The user's stored ledger for the current period, if any (no side effects). */
    @Transactional(readOnly = true)
    public Optional<AiUsageLedger> findCurrent(UUID userId) {
        return find(userId, currentPeriod());
    }

    /** A historical (or current) month, if a ledger exists (no side effects). */
    @Transactional(readOnly = true)
    public Optional<AiUsageLedger> findForMonth(UUID userId, YearMonth month) {
        return find(userId, period(month));
    }

    private Optional<AiUsageLedger> find(UUID userId, AiUsageLedgerPeriods.Period p) {
        return repository.findByUserIdAndPeriodStart(userId, p.start());
    }

    /** Returns the current-period ledger, creating an empty one when absent. Race-safe (ON CONFLICT DO NOTHING). */
    @Transactional
    public AiUsageLedger getOrCreateCurrent(UUID userId) {
        return getOrCreate(userId, currentPeriod());
    }

    @Transactional
    public AiUsageLedger getOrCreate(UUID userId, AiUsageLedgerPeriods.Period p) {
        repository.insertIfAbsent(userId, p.start(), p.end());
        return find(userId, p).orElseThrow(() -> new IllegalStateException("ledger row missing after insert"));
    }

    /**
     * Recomputes the user's ledger for the period from ai_usage_event (SET, not ADD: safe to repeat, never
     * double-counts) and returns it. A period with no events yields an empty ledger.
     */
    @Transactional
    public AiUsageLedger refresh(UUID userId, AiUsageLedgerPeriods.Period p) {
        repository.refreshUser(userId, p.start(), p.end());
        return getOrCreate(userId, p);
    }

    @Transactional
    public AiUsageLedger refreshCurrent(UUID userId) {
        return refresh(userId, currentPeriod());
    }

    /** Backfill / month close: recomputes every user with events in the month. Returns the rows written. */
    @Transactional
    public int refreshAllUsers(YearMonth month) {
        AiUsageLedgerPeriods.Period p = period(month);
        return repository.refreshAllUsers(p.start(), p.end());
    }
}
