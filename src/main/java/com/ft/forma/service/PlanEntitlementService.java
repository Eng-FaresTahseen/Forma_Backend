package com.ft.forma.service;

import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.repository.subscription.PlanAiEntitlementRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * Read access to plan AI entitlements through the plan catalogue (Milestone 3C-2A). Later milestones ask this
 * service instead of writing {@code plan == FREE/PRO} conditions. Read-only; nothing enforces the values yet.
 * The legacy code PREMIUM resolves to PRO. A plan without a row (MAX) has no entitlements.
 */
@Service
public class PlanEntitlementService {

    private final PlanAiEntitlementRepository entitlements;
    private final PlanCatalogueService catalogue;

    public PlanEntitlementService(PlanAiEntitlementRepository entitlements, PlanCatalogueService catalogue) {
        this.entitlements = entitlements;
        this.catalogue = catalogue;
    }

    /** The stored row for a plan code, whatever its status (admin/diagnostic use). */
    @Transactional(readOnly = true)
    public Optional<PlanAiEntitlement> find(String planCode) {
        String normalized = PlanCodes.normalize(planCode);
        return normalized == null ? Optional.empty() : entitlements.findById(normalized);
    }

    /**
     * The entitlement a plan grants right now: the row exists, is enabled, AND the plan is active in the catalogue.
     * Empty for MAX (inactive, no row), unknown plans, disabled entitlements and inactive plans.
     */
    @Transactional(readOnly = true)
    public Optional<PlanAiEntitlement> findEffective(String planCode) {
        return find(planCode)
                .filter(PlanAiEntitlement::isEnabled)
                .filter(e -> catalogue.find(e.getPlanCode()).map(p -> p.isActive()).orElse(false));
    }
}
