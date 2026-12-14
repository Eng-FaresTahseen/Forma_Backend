package com.ft.forma.service;

import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.repository.subscription.PlanDefinitionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Read access to the plan catalogue. Services ask the catalogue "is this plan active / purchasable" instead of
 * scattering {@code plan == X} conditions. Read-only: plan management endpoints are out of scope for 3C-1.
 * The legacy code PREMIUM resolves to PRO.
 */
@Service
public class PlanCatalogueService {

    private final PlanDefinitionRepository repository;

    public PlanCatalogueService(PlanDefinitionRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Optional<PlanDefinition> find(String code) {
        String normalized = PlanCodes.normalize(code);
        return normalized == null ? Optional.empty() : repository.findById(normalized);
    }

    /** Every plan, in display order (internal/admin use; includes inactive and reserved plans). */
    @Transactional(readOnly = true)
    public List<PlanDefinition> all() {
        return repository.findAllByOrderByDisplayOrderAscCodeAsc();
    }

    /** What a customer may be shown: active and public, in display order. MAX is absent while it is inactive. */
    @Transactional(readOnly = true)
    public List<PlanDefinition> publicPlans() {
        return all().stream().filter(PlanDefinition::isShownPublicly).toList();
    }

    @Transactional(readOnly = true)
    public boolean isPurchasable(String code) {
        return find(code).map(PlanDefinition::isAvailableForPurchase).orElse(false);
    }
}
