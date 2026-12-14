package com.ft.forma.service;

import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.entity.subscription.SubscriptionTerm;
import com.ft.forma.entity.subscription.SubscriptionTerm.Interval;
import com.ft.forma.entity.subscription.SubscriptionTerm.Source;
import com.ft.forma.entity.subscription.SubscriptionTerm.Status;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;

/**
 * Subscription term construction (3C-3A): calendar period arithmetic and the historical price snapshot. It builds
 * {@link SubscriptionTerm} objects but does NOT persist them or change any existing workflow (admin activation, request
 * approval and redemption still write only the user row + audit; wiring comes in 3C-3B). Plans and prices come from the
 * catalogue only; an inactive plan (MAX today) cannot get a term. An ADMIN role has no bearing here.
 */
@Service
public class SubscriptionTermService {

    private final PlanCatalogueService catalogue;
    private final ZoneId zone;
    private final Clock clock;

    @Autowired
    public SubscriptionTermService(PlanCatalogueService catalogue, @Value("${coach.quota-timezone:UTC}") String timezone) {
        this(catalogue, zoneOf(timezone), Clock.systemUTC());
    }

    SubscriptionTermService(PlanCatalogueService catalogue, ZoneId zone, Clock clock) {
        this.catalogue = catalogue;
        this.zone = zone;
        this.clock = clock;
    }

    private static ZoneId zoneOf(String tz) {
        try {
            return ZoneId.of(tz.trim());
        } catch (RuntimeException e) {
            return ZoneId.of("UTC");
        }
    }

    /**
     * End of the {@code termNumber}-th period (1-based) of an anchor start, in calendar units: MONTHLY = +N calendar months,
     * ANNUAL = +N calendar years, always computed from the ANCHOR so month-end dates do not drift (Jan 31 -> Feb 28 -> Mar 31).
     * 29 Feb + 1 year = 28 Feb. CUSTOM has no calendar rule.
     */
    public static Instant periodEnd(Instant anchorStart, Interval interval, ZoneId zone, int termNumber) {
        if (anchorStart == null || termNumber < 1) throw new IllegalArgumentException("A start and a positive term number are required.");
        ZonedDateTime s = anchorStart.atZone(zone);
        return switch (interval) {
            case MONTHLY -> s.plusMonths(termNumber).toInstant();
            case ANNUAL -> s.plusYears(termNumber).toInstant();
            case CUSTOM -> throw new IllegalArgumentException("A custom term has no calendar period; pass an explicit end.");
        };
    }

    /** A new MONTHLY or ANNUAL term starting now (or at {@code start}) with the catalogue price captured as a snapshot. */
    public SubscriptionTerm newTerm(UUID userId, String planCode, Interval interval, Source source, Instant start) {
        if (interval == Interval.CUSTOM) throw new IllegalArgumentException("Use newCustomTerm for a custom duration.");
        Instant now = clock.instant();
        Instant from = start == null ? now : start;
        PlanDefinition plan = activePlan(planCode);
        BigDecimal price = interval == Interval.MONTHLY ? plan.getMonthlyPrice() : plan.getAnnualPrice();
        if (price == null) throw new IllegalArgumentException("The plan has no " + interval + " price.");
        return new SubscriptionTerm(userId, plan.getCode(), interval, Status.ACTIVE, source, from, from,
                periodEnd(from, interval, zone, 1), now, price, plan.getCurrency(), now);
    }

    /** A custom-duration (admin / redemption style) term: explicit end, interval CUSTOM, price unknown (never guessed). */
    public SubscriptionTerm newCustomTerm(UUID userId, String planCode, Source source, Instant start, Instant end) {
        Instant now = clock.instant();
        Instant from = start == null ? now : start;
        if (end == null || !end.isAfter(from)) throw new IllegalArgumentException("The end must be after the start.");
        PlanDefinition plan = activePlan(planCode);
        return new SubscriptionTerm(userId, plan.getCode(), Interval.CUSTOM, Status.ACTIVE, source, from, from, end, now,
                null, null, now);
    }

    private PlanDefinition activePlan(String planCode) {
        PlanDefinition plan = catalogue.find(planCode)
                .orElseThrow(() -> new IllegalArgumentException("Unknown plan."));
        if (!plan.isActive()) throw new IllegalArgumentException("The plan is not active.");   // MAX stays unavailable
        return plan;
    }
}
