package com.ft.forma.service;

import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.repository.subscription.PlanAiEntitlementRepository;
import com.ft.forma.repository.subscription.PlanDefinitionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Milestone 3C-2A: entitlement defaults, lookup through the catalogue, MAX stays inactive, role independent of plan.
 * Mockito only (no database): SQL/constraints are NOT covered here; see the 3C-2A report.
 */
class PlanEntitlementTest {

    private static final BigDecimal MONTHLY = new BigDecimal("149");
    private static final BigDecimal ANNUAL = new BigDecimal("1490");

    private PlanAiEntitlementRepository entRepo;
    private PlanDefinitionRepository catRepo;
    private PlanEntitlementService service;
    /** In-memory stand-in for the two tables. */
    private final Map<String, PlanAiEntitlement> entRows = new HashMap<>();
    private final Map<String, PlanDefinition> catRows = new HashMap<>();

    private static List<PlanAiEntitlement> defaults() {
        return PlanEntitlementSeeder.defaults(60_000L, new BigDecimal("0.02"), 400_000L, new BigDecimal("0.35"));
    }

    @BeforeEach
    void setUp() {
        entRepo = mock(PlanAiEntitlementRepository.class);
        catRepo = mock(PlanDefinitionRepository.class);
        for (PlanDefinition p : PlanCatalogueSeeder.defaults("EGP", MONTHLY, ANNUAL)) catRows.put(p.getCode(), p);
        when(catRepo.findById(anyString())).thenAnswer(i -> Optional.ofNullable(catRows.get(i.<String>getArgument(0))));
        when(catRepo.existsById(anyString())).thenAnswer(i -> catRows.containsKey(i.<String>getArgument(0)));
        when(entRepo.findById(anyString())).thenAnswer(i -> Optional.ofNullable(entRows.get(i.<String>getArgument(0))));
        when(entRepo.existsById(anyString())).thenAnswer(i -> entRows.containsKey(i.<String>getArgument(0)));
        when(entRepo.save(any(PlanAiEntitlement.class))).thenAnswer(i -> {
            PlanAiEntitlement e = i.getArgument(0);
            entRows.put(e.getPlanCode(), e);
            return e;
        });
        service = new PlanEntitlementService(entRepo, new PlanCatalogueService(catRepo));
        new PlanEntitlementSeeder(entRepo, catRepo, 60_000L, new BigDecimal("0.02"), 400_000L, new BigDecimal("0.35"))
                .run(new DefaultApplicationArguments());
    }

    @Test
    void freeEntitlementIsRetrievedWithInitialValues() {
        PlanAiEntitlement e = service.findEffective("FREE").orElseThrow();
        assertEquals(60_000L, e.getMonthlyTotalTokens());
        assertEquals(0, new BigDecimal("0.02").compareTo(e.getMonthlyCostBudgetUsd()));
        assertNull(e.getMonthlyInputTokens());
        assertNull(e.getMonthlyOutputTokens());
        assertEquals(FeatureAccess.ENABLED, e.getCoachAccess());
        assertEquals(FeatureAccess.LIMITED, e.getWorkoutPlanAccess());
        assertEquals(FeatureAccess.LIMITED, e.getNutritionPlanAccess());
        assertEquals(FeatureAccess.LIMITED, e.getFoodImageAccess());
        assertTrue(e.isEnabled());
    }

    @Test
    void proEntitlementIsRetrievedWithInitialValuesAndLegacyAliasResolves() {
        PlanAiEntitlement e = service.findEffective("PRO").orElseThrow();
        assertEquals(400_000L, e.getMonthlyTotalTokens());
        assertEquals(0, new BigDecimal("0.35").compareTo(e.getMonthlyCostBudgetUsd()));
        assertEquals(FeatureAccess.ENABLED, e.getCoachAccess());
        assertEquals(FeatureAccess.ENABLED, e.getWorkoutPlanAccess());
        assertEquals(FeatureAccess.ENABLED, e.getNutritionPlanAccess());
        assertEquals(FeatureAccess.LIMITED, e.getFoodImageAccess(), "food images stay quota-limited");
        assertSame(e, service.findEffective("premium").orElseThrow(), "legacy PREMIUM resolves to PRO");
    }

    @Test
    void noFeatureIsUnintentionallyUnlimitedOrDisabledForActivePlans() {
        for (PlanAiEntitlement e : defaults()) {
            assertTrue(e.getCoachAccess().isAllowed());
            assertTrue(e.getMonthlyTotalTokens() > 0);
            assertTrue(e.getMonthlyCostBudgetUsd().signum() > 0);
        }
    }

    @Test
    void maxIsEntitledButStaysHiddenAndNotPurchasable() {
        PlanDefinition max = catRows.get("MAX");
        assertTrue(max.isActive());
        assertFalse(max.isPurchasable());
        assertFalse(max.isShownPublicly());
        assertTrue(service.findEffective("MAX").isPresent(), "the seeder creates the MAX entitlement");
        assertEquals(List.of("FREE", "PRO"), defaults().stream().map(PlanAiEntitlement::getPlanCode).toList(),
                "the pre-MAX defaults() overload is unchanged");
    }

    @Test
    void unknownAndBlankPlansHaveNoEntitlement() {
        assertTrue(service.findEffective("GOLD").isEmpty());
        assertTrue(service.findEffective(null).isEmpty());
        assertTrue(service.find("  ").isEmpty());
    }

    @Test
    void disabledEntitlementOrInactivePlanGrantsNothing() {
        PlanAiEntitlement off = new PlanAiEntitlement("FREE", false, 1L, null, null, BigDecimal.ONE,
                FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.ENABLED);
        entRows.put("FREE", off);
        assertTrue(service.find("FREE").isPresent());
        assertTrue(service.findEffective("FREE").isEmpty(), "a disabled entitlement is not effective");

        // an entitlement row on a plan that is INACTIVE in the catalogue (e.g. MAX switched off) still grants nothing
        catRows.put("MAX", new PlanDefinition("MAX", "Forma Max", null, false, false, false, 30, "EGP", null, null));
        assertTrue(service.find("MAX").isPresent());
        assertTrue(service.findEffective("MAX").isEmpty());
    }

    @Test
    void seederIsIdempotentAndNeverOverwritesEditedRows() {
        PlanAiEntitlement edited = new PlanAiEntitlement("PRO", true, 999L, null, null, new BigDecimal("1.5"),
                FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.ENABLED);
        entRows.put("PRO", edited);
        new PlanEntitlementSeeder(entRepo, catRepo, 60_000L, new BigDecimal("0.02"), 400_000L, new BigDecimal("0.35"))
                .run(new DefaultApplicationArguments());
        assertSame(edited, entRows.get("PRO"));
        assertEquals(3, entRows.size());
    }

    @Test
    void seederSkipsPlansMissingFromTheCatalogue() {
        entRows.clear();
        catRows.remove("PRO");
        new PlanEntitlementSeeder(entRepo, catRepo, 60_000L, new BigDecimal("0.02"), 400_000L, new BigDecimal("0.35"))
                .run(new DefaultApplicationArguments());
        assertEquals(java.util.Set.of("FREE", "MAX"), entRows.keySet());
    }

    @Test
    void adminRoleStaysIndependentFromPlanAndEntitlements() {
        User admin = new User("ab12cd34", "Sam", "hash", "sam@example.com");
        ReflectionTestUtils.setField(admin, "id", java.util.UUID.randomUUID());
        ReflectionTestUtils.setField(admin, "role", UserRole.ADMIN);
        assertEquals(UserRole.ADMIN, admin.getRole());
        assertEquals(UserPlan.FREE, admin.getEffectivePlan(), "no automatic paid plan for an administrator");
        assertNotEquals(UserPlan.MAX, admin.getEffectivePlan(), "and certainly no MAX");
        admin.grantPro(Instant.now().plusSeconds(3600));
        assertEquals(UserRole.ADMIN, admin.getRole());
        assertEquals(UserPlan.PRO, admin.getEffectivePlan());
    }
}
