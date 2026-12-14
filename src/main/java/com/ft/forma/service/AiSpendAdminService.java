package com.ft.forma.service;

import com.ft.forma.ai.AiProviderType;
import com.ft.forma.ai.spend.PeriodType;
import com.ft.forma.ai.spend.SpendPeriods;
import com.ft.forma.ai.spend.SpendSettings;
import com.ft.forma.ai.spend.SpendStore;
import com.ft.forma.dto.AdminSpendDtos.*;
import com.ft.forma.entity.common.AiSpendPeriod;
import com.ft.forma.entity.common.AiSpendReservation;
import com.ft.forma.repository.common.AiSpendPeriodRepository;
import com.ft.forma.repository.common.AiSpendReservationRepository;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Admin-only spend visibility (3B-3). Reached only through /api/admin/** (ADMIN role rule in
 * SecurityConfig); deliberately injected into no user-facing class. Read-only.
 */
@Service
public class AiSpendAdminService {

    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_PAGE = 100_000;
    private static final Set<String> KINDS = Set.of("ALL", "OPEN", "UNKNOWN_COST", "OVERRUN");

    private final AiSpendPeriodRepository periods;
    private final AiSpendReservationRepository reservations;
    private final SpendSettings settings;
    private final Clock clock;

    @Autowired
    public AiSpendAdminService(AiSpendPeriodRepository periods, AiSpendReservationRepository reservations, SpendSettings settings) {
        this(periods, reservations, settings, Clock.systemUTC());
    }

    AiSpendAdminService(AiSpendPeriodRepository periods, AiSpendReservationRepository reservations, SpendSettings settings, Clock clock) {
        this.periods = periods;
        this.reservations = reservations;
        this.settings = settings;
        this.clock = clock;
    }

    /** Current daily and monthly window: ALL plus every provider, with ceiling, reserved, settled and state. */
    @Transactional(readOnly = true)
    public Overview overview() {
        Instant now = clock.instant();
        LocalDate day = SpendPeriods.day(now, settings.zone());
        LocalDate month = SpendPeriods.month(now, settings.zone());
        List<ScopeState> daily = scopeStates(PeriodType.DAILY, day);
        List<ScopeState> monthly = scopeStates(PeriodType.MONTHLY, month);
        long open = reservations.findByStatus("RESERVED", PageRequest.of(0, 1)).getTotalElements();
        boolean configured = settings.overallDaily() != null && settings.overallMonthly() != null;
        String note = settings.mode() == SpendSettings.Mode.DEV_UNLIMITED
                ? "DEV_UNLIMITED: missing ceilings mean no limit. Not for production."
                : configured ? null
                : "Overall daily/monthly ceilings are not configured: every paid provider attempt is denied (fail closed).";
        return new Overview(settings.mode().name(), settings.zone().getId(), configured, settings.warnPercents(), now,
                day, month, daily, monthly, open, note);
    }

    @Transactional(readOnly = true)
    public PeriodPage periodHistory(Integer page, Integer size, String scope, String periodType) {
        Pageable pageable = pageable(page, size, Sort.by(Sort.Direction.DESC, "periodStart").and(Sort.by("scope")));
        String sc = scope == null || scope.isBlank() ? null : scope.trim().toUpperCase(Locale.ROOT);
        String pt = periodType == null || periodType.isBlank() ? null : periodType.trim().toUpperCase(Locale.ROOT);
        if (sc != null && !sc.equals(SpendStore.OVERALL) && AiProviderType.parse(sc).isEmpty()) throw bad("scope must be ALL or a provider name.");
        if (pt != null && !pt.equals("DAILY") && !pt.equals("MONTHLY")) throw bad("periodType must be DAILY or MONTHLY.");
        Page<AiSpendPeriod> r = sc != null && pt != null ? periods.findByScopeAndPeriodType(sc, pt, pageable)
                : sc != null ? periods.findByScope(sc, pageable)
                : pt != null ? periods.findByPeriodType(pt, pageable)
                : periods.findAll(pageable);
        List<ScopeState> items = r.getContent().stream().map(this::toState).toList();
        return new PeriodPage(items, r.getNumber(), r.getSize(), r.getTotalElements(), r.getTotalPages());
    }

    /** kind: ALL (default), OPEN (still reserved), UNKNOWN_COST, OVERRUN. */
    @Transactional(readOnly = true)
    public ReservationPage reservationList(Integer page, Integer size, String kind) {
        Pageable pageable = pageable(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        String k = kind == null || kind.isBlank() ? "ALL" : kind.trim().toUpperCase(Locale.ROOT);
        if (!KINDS.contains(k)) throw bad("kind must be one of ALL, OPEN, UNKNOWN_COST, OVERRUN.");
        Page<AiSpendReservation> r = switch (k) {
            case "OPEN" -> reservations.findByStatus("RESERVED", pageable);
            case "UNKNOWN_COST" -> reservations.findByUnknownCostTrue(pageable);
            case "OVERRUN" -> reservations.findByOverrunUsdGreaterThan(BigDecimal.ZERO, pageable);
            default -> reservations.findAll(pageable);
        };
        List<ReservationView> items = r.getContent().stream().map(AiSpendAdminService::toView).toList();
        return new ReservationPage(items, r.getNumber(), r.getSize(), r.getTotalElements(), r.getTotalPages());
    }

    // ------------------------------------------------------------------ mapping

    private List<ScopeState> scopeStates(PeriodType type, LocalDate start) {
        Map<String, AiSpendPeriod> byScope = new HashMap<>();
        for (AiSpendPeriod p : periods.findByPeriodTypeAndPeriodStart(type.name(), start)) byScope.put(p.getScope(), p);
        List<ScopeState> out = new ArrayList<>();
        List<String> scopes = new ArrayList<>();
        scopes.add(SpendStore.OVERALL);
        for (AiProviderType p : AiProviderType.values()) scopes.add(p.name());
        for (String scope : scopes) {
            AiSpendPeriod row = byScope.get(scope);
            out.add(row != null ? toState(row) : state(scope, type.name(), start, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    0, 0L, 0L, null));
        }
        return out;
    }

    private ScopeState toState(AiSpendPeriod p) {
        return state(p.getScope(), p.getPeriodType(), p.getPeriodStart(), p.getReservedUsd(), p.getSettledUsd(), p.getOverrunUsd(),
                p.getWarnLevel(), p.getUnknownCostCount(), p.getDeniedCount(), p.getFirstHardStopAt());
    }

    ScopeState state(String scope, String periodType, LocalDate start, BigDecimal reserved, BigDecimal settled, BigDecimal overrun,
                     int warnLevel, long unknownCount, long deniedCount, Instant firstHardStop) {
        PeriodType type = PeriodType.valueOf(periodType);
        AiProviderType provider = SpendStore.OVERALL.equals(scope) ? null : AiProviderType.parse(scope).orElse(null);
        BigDecimal ceiling = settings.ceiling(provider, type).orElse(null);
        BigDecimal committed = reserved.add(settled);
        String state;
        BigDecimal remaining = null;
        BigDecimal pct = null;
        if (ceiling == null) {
            state = settings.mode() == SpendSettings.Mode.DEV_UNLIMITED ? "UNLIMITED"
                    : provider == null ? "UNCONFIGURED" : "NO_CEILING";
        } else {
            remaining = ceiling.subtract(committed).max(BigDecimal.ZERO);
            pct = ceiling.signum() <= 0 ? BigDecimal.valueOf(100)
                    : committed.multiply(BigDecimal.valueOf(100)).divide(ceiling, 2, RoundingMode.HALF_UP);
            int level = SpendStore.levelFor(committed, ceiling, settings.warnPercents());
            state = level >= 100 ? "HARD_STOP" : level > 0 ? "WARNING" : "OK";
        }
        return new ScopeState(scope, periodType, start, ceiling, reserved, settled, committed, remaining, pct, state, warnLevel,
                overrun, unknownCount, deniedCount, firstHardStop);
    }

    private static ReservationView toView(AiSpendReservation r) {
        return new ReservationView(r.getId(), r.getOperationId(), r.getAttemptSeq(), r.getProvider(), r.getModel(), r.getStatus(),
                r.getReservedUsd(), r.getActualUsd(), r.getOverrunUsd(), r.isUnknownCost(), r.getResolution(),
                r.getCreatedAt(), r.getExpiresAt(), r.getSettledAt());
    }

    private static Pageable pageable(Integer page, Integer size, Sort sort) {
        int p = page == null ? 0 : page;
        int s = size == null ? 20 : size;
        if (p < 0 || p > MAX_PAGE) throw bad("page must be between 0 and " + MAX_PAGE + ".");
        if (s < 1 || s > MAX_PAGE_SIZE) throw bad("size must be between 1 and " + MAX_PAGE_SIZE + ".");
        return PageRequest.of(p, s, sort);
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
