package com.ft.forma.service;

import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.subscription.PlanDefinition;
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
 * Inserts the initial FREE / PRO / MAX catalogue rows that are MISSING (idempotent; never updates a row, so
 * edits made in the database survive). Migration 013 seeds the same rows in SQL; this runner covers databases
 * whose schema Hibernate created without running the script. Prices come from configuration (plans.seed.*),
 * not from business logic. MAX is seeded ACTIVE (so an administrator can assign it) but hidden and NOT purchasable, at
 * price 0.00: it is an internal testing tier, so a term needs a price snapshot but nobody is ever charged for it.
 */
@Component
@Order(10)
public class PlanCatalogueSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PlanCatalogueSeeder.class);

    private final PlanDefinitionRepository repository;
    private final String currency;
    private final BigDecimal proMonthly;
    private final BigDecimal proAnnual;

    public PlanCatalogueSeeder(PlanDefinitionRepository repository,
                               @Value("${plans.seed.currency:EGP}") String currency,
                               @Value("${plans.seed.pro.monthly-price:149}") BigDecimal proMonthly,
                               @Value("${plans.seed.pro.annual-price:1490}") BigDecimal proAnnual) {
        this.repository = repository;
        this.currency = currency;
        this.proMonthly = proMonthly;
        this.proAnnual = proAnnual;
    }

    static List<PlanDefinition> defaults(String currency, BigDecimal proMonthly, BigDecimal proAnnual) {
        return List.of(
                new PlanDefinition(PlanCodes.FREE, "Forma Free", "The free Forma plan.",
                        true, true, false, 10, currency, BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2)),
                new PlanDefinition(PlanCodes.PRO, "Forma Pro", "Forma Pro: higher AI coach limits and food-photo analysis.",
                        true, true, true, 20, currency, proMonthly, proAnnual),
                new PlanDefinition(PlanCodes.MAX, "Forma Max",
                        "Internal top tier with higher AI limits. Assigned by administrators only; not for sale.",
                        true, false, false, 30, currency, BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2)));
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            for (PlanDefinition p : defaults(currency, proMonthly, proAnnual)) {
                if (!repository.existsById(p.getCode())) {
                    repository.save(p);
                }
            }
        } catch (RuntimeException e) {
            log.warn("Could not seed the plan catalogue: {}", e.getClass().getSimpleName());
        }
    }
}
