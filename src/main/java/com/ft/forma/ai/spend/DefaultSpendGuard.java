package com.ft.forma.ai.spend;

import com.ft.forma.ai.AiProviderType;
import com.ft.forma.ai.TokenUsage;
import com.ft.forma.ai.cost.AiCostCalculator;
import com.ft.forma.ai.cost.CostResult;
import com.ft.forma.ai.cost.PricingCatalogue;
import com.ft.forma.entity.identity.UserPlan;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Reservation lifecycle (3B-3) on top of a {@link SpendStore}:
 *
 *   admit  : estimate max exposure -> policy checks -> ONE short transaction reserves against the provider and
 *            overall daily/monthly rows (all or nothing) -> the caller then makes the provider call with no
 *            database connection held;
 *   settle : price the real usage with the 3B-2 calculator -> ONE short transaction moves the reservation
 *            into settled spend, releases the unused part and records any overrun (exactly once);
 *   recovery: reservations whose owner vanished are closed after their expiry, from the stored usage event
 *            when there is one, otherwise by assuming the maximum was spent (configurable).
 *
 * Log lines carry scope names, amounts and ids only: never prompts, user data, keys or provider bodies.
 */
public final class DefaultSpendGuard implements SpendGuard {

    private static final Logger log = LoggerFactory.getLogger(DefaultSpendGuard.class);
    private static final long REAP_INTERVAL_MS = 30_000L;
    private static final long LOG_DEDUPE_MS = 10 * 60_000L;

    private final SpendStore store;
    private final SpendSettings settings;
    private final SpendEstimator estimator;
    private final AiCostCalculator calculator;
    private final UsageLookup usageLookup;
    private final AtomicLong nextReapAt = new AtomicLong(0);
    private final Map<String, Long> lastLogged = new ConcurrentHashMap<>();

    public DefaultSpendGuard(SpendStore store, PricingCatalogue catalogue, SpendSettings settings, UsageLookup usageLookup) {
        this.store = store;
        this.settings = settings;
        this.estimator = new SpendEstimator(catalogue, settings);
        this.calculator = new AiCostCalculator(catalogue);
        this.usageLookup = usageLookup;
    }

    // ================================================================== admit

    @Override
    public Admission admit(AdmitCommand c) {
        Instant at = c.at();
        SpendEstimator.Estimate est = estimator.estimate(c.provider(), c.model(), c.request(), at);

        if (est.kind() == SpendEstimator.Kind.ZERO) {
            // Explicit zero price: no monetary exposure, nothing to reserve. Provider rate limits still apply (router/health).
            return Admission.granted(reservation(c, null, BigDecimal.ZERO, false));
        }

        BigDecimal amount;
        if (est.kind() == SpendEstimator.Kind.UNKNOWN) {
            BigDecimal flat = settings.unknownReserveUsd();
            if (settings.unknownPolicy() == SpendSettings.UnknownPricePolicy.RESERVE_FLAT && flat != null && flat.signum() > 0) {
                amount = flat.setScale(10, RoundingMode.UP); // explicit, operator-chosen conservative reserve
            } else {
                warnOnce("unknown-price:" + c.provider() + ":" + c.model(),
                        "AI spend guard: no price for {}:{}; paid attempt denied (fail closed). Add a verified price version or set an explicit flat reserve.",
                        c.provider(), c.model());
                return Admission.denied(DenyReason.UNKNOWN_PRICE);
            }
        } else {
            amount = est.maxUsd();
        }

        if (c.plan() == UserPlan.FREE || c.plan() == null) {
            BigDecimal cap = settings.freePlanMaxAttemptUsd();
            if (cap != null && amount.compareTo(cap) > 0) return Admission.denied(DenyReason.PLAN_POLICY);
            if (c.throttledEarlier() && !settings.freePaidFallbackAfterThrottle()) return Admission.denied(DenyReason.PLAN_POLICY);
        }

        if (settings.overallMissing()) {
            warnOnce("not-configured", "AI spend guard: overall daily/monthly ceilings are not configured (mode ENFORCE); paid AI attempts are denied. Set AI_BUDGET_DAILY_USD and AI_BUDGET_MONTHLY_USD.");
            return Admission.denied(DenyReason.NOT_CONFIGURED);
        }

        reapExpiredIfDue(at);

        var day = SpendPeriods.day(at, settings.zone());
        var month = SpendPeriods.month(at, settings.zone());
        SpendStore.ReserveResult rr;
        try {
            rr = store.reserve(new SpendStore.ReserveCommand(c.operationId(), c.attemptSeq(), c.provider().name(), c.model(),
                    amount, day, month, at, at.plus(settings.reservationTtl()), ceilings(c.provider()), settings.warnPercents()));
        } catch (RuntimeException e) {
            warnOnce("store-down", "AI spend guard: the spend ledger is unavailable ({}); paid attempts are denied (fail closed).",
                    e.getClass().getSimpleName());
            return Admission.denied(DenyReason.STORE_UNAVAILABLE);
        }

        switch (rr.status()) {
            case GRANTED, DUPLICATE_OPEN -> {
                logCrossings(rr.crossings());
                return Admission.granted(reservation(c, rr.reservationId(), amount, true));
            }
            case DENIED -> {
                DenyReason reason = reasonOf(rr.deniedScope());
                countDenial(rr.deniedScope(), at);
                warnOnce("denied:" + rr.deniedScope(), "AI spend guard: reservation denied, ceiling reached for {} (further denials in this window are not logged again).", rr.deniedScope());
                return Admission.denied(reason);
            }
            default -> { // DUPLICATE_CLOSED: the same (operation, attempt) was already spent; never double-spend
                warnOnce("dup-closed", "AI spend guard: attempt {}#{} was already settled; denied.", c.operationId(), c.attemptSeq());
                return Admission.denied(DenyReason.STORE_UNAVAILABLE);
            }
        }
    }

    // ================================================================== settle / abandon

    @Override
    public void settle(Reservation r, boolean success, TokenUsage usage, Instant at) {
        try {
            CostResult cost = calculator.cost(r.provider(), r.model(), r.capability(), success, usage, at);
            if (!r.tracked()) {
                settleUntracked(r, cost, at);
                return;
            }
            BigDecimal actual;
            boolean unknown = false;
            boolean release = false;
            String resolution;
            switch (cost.status()) {
                case PROVIDER_REPORTED, CALCULATED -> {
                    actual = cost.costUsd();
                    release = actual.signum() == 0;
                    resolution = release ? "RELEASED_ZERO_COST" : "SETTLED";
                }
                case NO_USAGE -> {
                    actual = BigDecimal.ZERO;
                    release = true;
                    resolution = "RELEASED_NO_USAGE";
                }
                default -> { // UNKNOWN: billable or possibly billable, cost not established -> assume the reserved maximum
                    actual = r.amountUsd();
                    unknown = true;
                    resolution = "SETTLED_UNKNOWN_ASSUMED_MAX";
                }
            }
            closeAndReport(r, release, actual, unknown, resolution, at);
        } catch (RuntimeException e) {
            log.warn("AI spend guard: could not settle reservation {} ({}); it will be reconciled after it expires.",
                    r.id(), e.getClass().getSimpleName());
        }
    }

    @Override
    public void abandon(Reservation r, Instant at) {
        if (!r.tracked()) return;
        try {
            closeAndReport(r, false, r.amountUsd(), true, "SETTLED_ABANDONED_ASSUMED_MAX", at);
        } catch (RuntimeException e) {
            log.warn("AI spend guard: could not close abandoned reservation {} ({}).", r.id(), e.getClass().getSimpleName());
        }
    }

    private void closeAndReport(Reservation r, boolean release, BigDecimal actual, boolean unknown, String resolution, Instant at) {
        SpendStore.CloseResult cr = store.close(new SpendStore.CloseCommand(r.id(), release, actual, unknown, resolution, at,
                p -> ceilings(AiProviderType.valueOf(p)), settings.warnPercents()));
        if (!cr.applied()) return; // already closed: idempotent
        logCrossings(cr.crossings());
        if (cr.overrunUsd().signum() > 0) {
            log.warn("AI spend guard: OVERRUN provider={} model={} reservedUsd={} actualUsd={} overrunUsd={}",
                    r.provider(), r.model(), cr.reservedUsd().toPlainString(), actual.toPlainString(), cr.overrunUsd().toPlainString());
        }
        if (unknown) {
            log.warn("AI spend guard: UNKNOWN cost provider={} model={}; assumed the reserved maximum {} USD ({}).",
                    r.provider(), r.model(), actual.toPlainString(), resolution);
        }
    }

    private void settleUntracked(Reservation r, CostResult cost, Instant at) {
        if (!cost.isKnown() || cost.costUsd().signum() <= 0) return; // explicit zero price and nothing billed
        var day = SpendPeriods.day(at, settings.zone());
        var month = SpendPeriods.month(at, settings.zone());
        SpendStore.CloseResult cr = store.settleUnreserved(new SpendStore.UnreservedCommand(r.operationId(), r.attemptSeq(),
                r.provider().name(), r.model(), cost.costUsd(), day, month, at, ceilings(r.provider()), settings.warnPercents()));
        if (cr.applied()) {
            logCrossings(cr.crossings());
            log.warn("AI spend guard: billed cost {} USD on a zero-priced route provider={} model={} (recorded as overrun).",
                    cost.costUsd().toPlainString(), r.provider(), r.model());
        }
    }

    // ================================================================== recovery

    private void reapExpiredIfDue(Instant at) {
        long now = at.toEpochMilli();
        long due = nextReapAt.get();
        if (now < due || !nextReapAt.compareAndSet(due, now + REAP_INTERVAL_MS)) return;
        try {
            reapExpired(at);
        } catch (RuntimeException e) {
            log.warn("AI spend guard: reservation recovery failed ({}).", e.getClass().getSimpleName());
        }
    }

    /** Closes expired reservations. Safe to run on any instance at any time: closing is conditional and idempotent. */
    public int reapExpired(Instant now) {
        int closed = 0;
        for (SpendStore.OpenReservation o : store.findExpired(now, settings.reapBatch())) {
            Optional<UsageLookup.RecordedCost> ev = usageLookup.find(o.operationId(), o.attemptSeq());
            BigDecimal actual;
            boolean release = false;
            boolean unknown = false;
            String resolution;
            if (ev.isPresent() && ("PROVIDER_REPORTED".equals(ev.get().costStatus()) || "CALCULATED".equals(ev.get().costStatus()))
                    && ev.get().costUsd() != null) {
                actual = ev.get().costUsd();
                release = actual.signum() == 0;
                resolution = "EXPIRED_RECONCILED";
            } else if (ev.isPresent() && "NO_USAGE".equals(ev.get().costStatus())) {
                actual = BigDecimal.ZERO;
                release = true;
                resolution = "EXPIRED_RELEASED_NO_USAGE";
            } else if (ev.isEmpty() && settings.expiredNoEvent() == SpendSettings.ExpiredNoEvent.RELEASE) {
                actual = BigDecimal.ZERO;
                release = true;
                resolution = "EXPIRED_RELEASED_NO_EVENT";
            } else { // UNKNOWN cost, uncosted event, or no event at all: the attempt may have been billed
                actual = o.reservedUsd();
                unknown = true;
                resolution = ev.isPresent() ? "EXPIRED_ASSUMED_MAX_UNKNOWN" : "EXPIRED_ASSUMED_MAX_NO_EVENT";
            }
            SpendStore.CloseResult cr = store.close(new SpendStore.CloseCommand(o.id(), release, actual, unknown, resolution, now,
                    p -> ceilings(AiProviderType.valueOf(p)), settings.warnPercents()));
            if (cr.applied()) {
                closed++;
                logCrossings(cr.crossings());
                log.info("AI spend guard: recovered expired reservation {} as {}.", o.id(), resolution);
            }
        }
        return closed;
    }

    // ================================================================== helpers

    SpendStore.Ceilings ceilings(AiProviderType provider) {
        return new SpendStore.Ceilings(
                settings.ceiling(provider, PeriodType.DAILY).orElse(null),
                settings.ceiling(provider, PeriodType.MONTHLY).orElse(null),
                settings.ceiling(null, PeriodType.DAILY).orElse(null),
                settings.ceiling(null, PeriodType.MONTHLY).orElse(null));
    }

    private Reservation reservation(AdmitCommand c, UUID id, BigDecimal amount, boolean tracked) {
        return new Reservation(id, c.operationId(), c.attemptSeq(), c.provider(), c.model(), c.request().capability(), amount, tracked,
                SpendPeriods.day(c.at(), settings.zone()), SpendPeriods.month(c.at(), settings.zone()));
    }

    private static DenyReason reasonOf(String deniedScope) {
        boolean overall = deniedScope != null && deniedScope.startsWith(SpendStore.OVERALL + ":");
        boolean daily = deniedScope != null && deniedScope.endsWith(":DAILY");
        if (overall) return daily ? DenyReason.OVERALL_DAILY : DenyReason.OVERALL_MONTHLY;
        return daily ? DenyReason.PROVIDER_DAILY : DenyReason.PROVIDER_MONTHLY;
    }

    private void countDenial(String deniedScope, Instant at) {
        try {
            if (deniedScope == null) return;
            String[] parts = deniedScope.split(":");
            PeriodType type = PeriodType.valueOf(parts[1]);
            store.recordDenial(parts[0], type, SpendPeriods.start(type, at, settings.zone()), at);
        } catch (RuntimeException e) {
            // visibility only
        }
    }

    /** Warning/hard-stop logs only on a threshold crossing: the store tells exactly one caller about each. */
    private void logCrossings(List<SpendStore.Crossing> crossings) {
        for (SpendStore.Crossing x : crossings) {
            if (x.percent() >= 100) {
                log.error("AI spend guard: HARD STOP scope={} period={} start={} committedUsd={} ceilingUsd={}",
                        x.scope(), x.type(), x.periodStart(), x.committed().toPlainString(), x.ceiling().toPlainString());
            } else {
                log.warn("AI spend guard: WARNING {}% scope={} period={} start={} committedUsd={} ceilingUsd={}",
                        x.percent(), x.scope(), x.type(), x.periodStart(), x.committed().toPlainString(), x.ceiling().toPlainString());
            }
        }
    }

    private void warnOnce(String key, String message, Object... args) {
        long now = System.currentTimeMillis();
        Long last = lastLogged.get(key);
        if (last != null && now - last < LOG_DEDUPE_MS) return;
        lastLogged.put(key, now);
        log.warn(message, args);
    }
}
