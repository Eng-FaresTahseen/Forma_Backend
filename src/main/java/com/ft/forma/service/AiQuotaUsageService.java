package com.ft.forma.service;

import com.ft.forma.dto.CoachDtos.MonthlyUsage;
import com.ft.forma.entity.common.AiUsageLedger;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.repository.identity.UserRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 3C-2E: the caller's OWN current-month AI allowance for the usage API. Reads only data keyed by the authenticated user id
 * (there is no user-id parameter anywhere), re-derives the current ledger from ai_usage_event (3C-2B: SET, idempotent), and
 * exposes token numbers and booleans only: no money, prices, provider data or other users.
 */
@Service
public class AiQuotaUsageService {

    private static final Logger log = LoggerFactory.getLogger(AiQuotaUsageService.class);

    private final UserRepository users;
    private final PlanEntitlementService entitlements;
    private final PlanCatalogueService catalogue;
    private final AiUsageLedgerService ledgers;

    public AiQuotaUsageService(UserRepository users, PlanEntitlementService entitlements, PlanCatalogueService catalogue,
                               AiUsageLedgerService ledgers) {
        this.users = users;
        this.entitlements = entitlements;
        this.catalogue = catalogue;
        this.ledgers = ledgers;
    }

    /** The user's current-month allowance, or empty when the user is unknown. Never throws for ledger problems. */
    public Optional<MonthlyUsage> currentMonth(UUID userId) {
        User user = users.findById(userId).orElse(null);
        if (user == null) return Optional.empty();
        String planCode = user.getEffectivePlan().name();
        PlanAiEntitlement ent = entitlements.findEffective(planCode).orElse(null);
        String display = catalogue.find(planCode).map(PlanDefinition::getDisplayName).orElse(planCode);

        AiUsageLedgerPeriods.Period period = ledgers.currentPeriod();
        AiUsageLedger ledger = null;
        try {
            ledger = ledgers.refresh(userId, period);   // derived from the events: always the true monthly totals
        } catch (RuntimeException e) {
            log.warn("AI usage ledger refresh failed for the usage API: {}", e.getClass().getSimpleName());
            ledger = ledgers.findCurrent(userId).orElse(null);
        }
        long in = ledger == null ? 0 : ledger.getInputTokens();
        long out = ledger == null ? 0 : ledger.getOutputTokens();
        long total = ledger == null ? 0 : ledger.getTotalTokens();
        BigDecimal cost = ledger == null || ledger.getProviderCostUsd() == null ? BigDecimal.ZERO : ledger.getProviderCostUsd();

        return Optional.of(build(planCode, display, period, in, out, total, cost, ent));
    }

    static MonthlyUsage build(String planCode, String display, AiUsageLedgerPeriods.Period period, long in, long out,
                              long total, BigDecimal costUsed, PlanAiEntitlement ent) {
        Long limit = ent == null || ent.getMonthlyTotalTokens() <= 0 ? null : ent.getMonthlyTotalTokens();
        Long remaining = limit == null ? null : Math.max(0, limit - total);
        double pct = percent(total, limit);
        boolean tokensExhausted = ent == null || (limit != null && total >= limit);
        boolean costExhausted = ent != null && ent.getMonthlyCostBudgetUsd() != null
                && costUsed.compareTo(ent.getMonthlyCostBudgetUsd()) >= 0;
        Map<String, String> features = new LinkedHashMap<>();
        features.put("COACH", name(ent == null ? null : ent.getCoachAccess()));
        features.put("WORKOUT_PLAN", name(ent == null ? null : ent.getWorkoutPlanAccess()));
        features.put("NUTRITION_PLAN", name(ent == null ? null : ent.getNutritionPlanAccess()));
        features.put("FOOD_IMAGE", name(ent == null ? null : ent.getFoodImageAccess()));
        return new MonthlyUsage(planCode, display, period.start(), period.end(), in, out, total, limit, remaining, pct,
                tokensExhausted, tokensExhausted || costExhausted, features);
    }

    /** total / limit x 100, clamped to 0..100, 2 decimals; 0 for a missing or zero limit. The stored totals are never clamped. */
    static double percent(long total, Long limit) {
        if (limit == null || limit <= 0 || total <= 0) return 0.0;
        double p = BigDecimal.valueOf(total).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(limit), 2, RoundingMode.HALF_UP).doubleValue();
        return Math.min(100.0, Math.max(0.0, p));
    }

    private static String name(FeatureAccess a) {
        return a == null ? FeatureAccess.DISABLED.name() : a.name();
    }
}
