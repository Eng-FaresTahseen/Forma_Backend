package com.ft.forma.service;

import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.repository.subscription.PlanAiEntitlementRepository;
import com.ft.forma.repository.subscription.PlanDefinitionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

/**
 * Inserts the initial FREE / PRO entitlement rows that are MISSING (idempotent; never updates a row, so edits made
 * in the database survive). Migration 014 seeds the same rows in SQL; this runner covers databases whose schema
 * Hibernate created without the script. Numbers come from configuration (plans.seed.ai.*). They are PROVISIONAL
 * launch defaults, not verified against provider prices. MAX is never seeded. Runs after the catalogue seeder.
 */
@Component
@Order(20)
public class PlanEntitlementSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PlanEntitlementSeeder.class);

    private final PlanAiEntitlementRepository repository;
    private final PlanDefinitionRepository catalogue;
    private final long freeTokens;
    private final BigDecimal freeBudget;
    private final long proTokens;
    private final BigDecimal proBudget;

    public PlanEntitlementSeeder(PlanAiEntitlementRepository repository, PlanDefinitionRepository catalogue,
                                 @Value("${plans.seed.ai.free.monthly-tokens:60000}") long freeTokens,
                                 @Value("${plans.seed.ai.free.monthly-cost-usd:0.02}") BigDecimal freeBudget,
                                 @Value("${plans.seed.ai.pro.monthly-tokens:400000}") long proTokens,
                                 @Value("${plans.seed.ai.pro.monthly-cost-usd:0.35}") BigDecimal proBudget) {
        this.repository = repository;
        this.catalogue = catalogue;
        this.freeTokens = freeTokens;
        this.freeBudget = freeBudget;
        this.proTokens = proTokens;
        this.proBudget = proBudget;
    }

    static List<PlanAiEntitlement> defaults(long freeTokens, BigDecimal freeBudget, long proTokens, BigDecimal proBudget) {
        return List.of(
                new PlanAiEntitlement(PlanCodes.FREE, true, freeTokens, null, null, freeBudget,
                        FeatureAccess.ENABLED, FeatureAccess.LIMITED, FeatureAccess.LIMITED, FeatureAccess.LIMITED),
                new PlanAiEntitlement(PlanCodes.PRO, true, proTokens, null, null, proBudget,
                        FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.LIMITED));
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            for (PlanAiEntitlement e : defaults(freeTokens, freeBudget, proTokens, proBudget)) {
                if (catalogue.existsById(e.getPlanCode()) && !repository.existsById(e.getPlanCode())) {
                    repository.save(e);
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Could not seed the plan AI entitlements: {}", ex.getClass().getSimpleName());
        }
    }
}
