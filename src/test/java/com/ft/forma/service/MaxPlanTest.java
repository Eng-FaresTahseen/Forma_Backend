package com.ft.forma.service;

import com.ft.forma.ai.AiCapability;
import com.ft.forma.ai.CapabilityDetector;
import com.ft.forma.ai.ModelSpec;
import com.ft.forma.ai.RoutingTable;
import com.ft.forma.ai.scheduler.AiJobQueuePolicy;
import com.ft.forma.dto.SubscriptionManagementDtos.PlanTermBody;
import com.ft.forma.dto.SubscriptionManagementDtos.TermChangeView;
import com.ft.forma.entity.common.AiQuotaReservation;
import com.ft.forma.entity.common.AiUsageLedger;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.entity.subscription.SubscriptionAudit;
import com.ft.forma.entity.subscription.SubscriptionAudit.Action;
import com.ft.forma.entity.subscription.SubscriptionTerm;
import com.ft.forma.entity.subscription.SubscriptionTerm.Interval;
import com.ft.forma.entity.subscription.SubscriptionTerm.Source;
import com.ft.forma.entity.subscription.SubscriptionTerm.Status;
import com.ft.forma.ai.TokenUsage;
import com.ft.forma.repository.admin.AdminQueryRepository;
import com.ft.forma.repository.common.AiQuotaReservationRepository;
import com.ft.forma.repository.common.AiUsageEventRepository;
import com.ft.forma.repository.common.AiUsageLedgerRepository;
import com.ft.forma.repository.common.ImageUsageRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.subscription.PlanAiEntitlementRepository;
import com.ft.forma.repository.subscription.PlanDefinitionRepository;
import com.ft.forma.repository.subscription.SubscriptionAuditRepository;
import com.ft.forma.repository.subscription.SubscriptionRequestRepository;
import com.ft.forma.repository.subscription.SubscriptionTermRepository;
import com.ft.forma.service.AiQuotaReservationService.Settlement;
import com.ft.forma.service.AiQuotaReservationService.SettlementOutcome;
import com.ft.forma.service.AiQuotaReservationService.SettlementRequest;
import com.ft.forma.service.SubscriptionLifecycleService.ActivationCommand;
import com.ft.forma.service.SubscriptionLifecycleService.ChangeCommand;
import com.ft.forma.service.SubscriptionLifecycleService.ExtensionCommand;
import com.ft.forma.service.SubscriptionLifecycleService.Outcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.ft.forma.service.AiQuotaException.Reason.COST_EXHAUSTED;
import static com.ft.forma.service.AiQuotaException.Reason.FEATURE_DISABLED;
import static com.ft.forma.service.AiQuotaException.Reason.PLAN_NOT_ENTITLED;
import static com.ft.forma.service.AiQuotaException.Reason.TOKENS_EXHAUSTED;
import static com.ft.forma.service.AiQuotaException.Reason.UNKNOWN_FEATURE;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * The internal MAX tier, end to end at service level and WITHOUT a database: entitlement resolution, quota reservation and
 * settlement, feature access, the admin grant through the lifecycle service (audited), expiry and the fall back to FREE.
 * What needs PostgreSQL (the atomic ledger UPDATE, row locks, the unique indexes, the migration itself) is NOT covered here.
 */
class MaxPlanTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final UUID USER = UUID.randomUUID(), LEDGER = UUID.randomUUID(), ADMIN = UUID.randomUUID(),
            RID = UUID.randomUUID(), OP = UUID.randomUUID();
    private static final BigDecimal PRO_MONTHLY = new BigDecimal("149"), PRO_ANNUAL = new BigDecimal("1490");

    // in-memory stand-ins for plan_catalogue and plan_ai_entitlement
    private final Map<String, PlanDefinition> catRows = new HashMap<>();
    private final Map<String, PlanAiEntitlement> entRows = new HashMap<>();
    private PlanAiEntitlementRepository entRepo;
    private PlanDefinitionRepository catRepo;
    private PlanEntitlementService entitlements;

    @BeforeEach
    void setUp() {
        entRepo = mock(PlanAiEntitlementRepository.class);
        catRepo = mock(PlanDefinitionRepository.class);
        for (PlanDefinition p : PlanCatalogueSeeder.defaults("EGP", PRO_MONTHLY, PRO_ANNUAL)) catRows.put(p.getCode(), p);
        when(catRepo.findById(anyString())).thenAnswer(i -> Optional.ofNullable(catRows.get(i.<String>getArgument(0))));
        when(catRepo.existsById(anyString())).thenAnswer(i -> catRows.containsKey(i.<String>getArgument(0)));
        when(entRepo.findById(anyString())).thenAnswer(i -> Optional.ofNullable(entRows.get(i.<String>getArgument(0))));
        when(entRepo.existsById(anyString())).thenAnswer(i -> entRows.containsKey(i.<String>getArgument(0)));
        when(entRepo.save(any(PlanAiEntitlement.class))).thenAnswer(i -> {
            PlanAiEntitlement e = i.getArgument(0);
            entRows.put(e.getPlanCode(), e);
            return e;
        });
        entitlements = new PlanEntitlementService(entRepo, new PlanCatalogueService(catRepo));
        // the seeder with its configured defaults: FREE 60k / 0.02, PRO 400k / 0.35, MAX 1.2M / 1.05
        new PlanEntitlementSeeder(entRepo, catRepo, 60_000L, new BigDecimal("0.02"), 400_000L, new BigDecimal("0.35"),
                1_200_000L, new BigDecimal("1.05")).run(new DefaultApplicationArguments());
    }

    private static User userWith(String plan, Instant expiry) {
        User u = new User("ab12cd34", "Sam", "hash", "sam@example.com");
        ReflectionTestUtils.setField(u, "id", USER);
        ReflectionTestUtils.setField(u, "subscriptionPlan", plan);
        ReflectionTestUtils.setField(u, "subscriptionExpiresAt", expiry);
        return u;
    }

    private static int rank(FeatureAccess a) {
        return a.ordinal();   // DISABLED < LIMITED < ENABLED
    }

    // =========================================================================================== 1. entitlement resolution

    @Test
    void maxEntitlementResolvesWithTheDocumentedInitialValues() {
        PlanAiEntitlement e = entitlements.findEffective("MAX").orElseThrow();
        assertEquals(1_200_000L, e.getMonthlyTotalTokens());
        assertEquals(0, new BigDecimal("1.05").compareTo(e.getMonthlyCostBudgetUsd()));
        assertNull(e.getMonthlyInputTokens());
        assertNull(e.getMonthlyOutputTokens());
        assertEquals(FeatureAccess.ENABLED, e.getCoachAccess());
        assertEquals(FeatureAccess.ENABLED, e.getWorkoutPlanAccess());
        assertEquals(FeatureAccess.ENABLED, e.getNutritionPlanAccess());
        assertEquals(FeatureAccess.ENABLED, e.getFoodImageAccess());
        assertSame(e, entitlements.findEffective("max").orElseThrow(), "the code is case-insensitive");
    }

    @Test
    void maxIsHigherThanProOnEveryAllowanceAndProAndFreeAreUnchanged() {
        PlanAiEntitlement pro = entitlements.findEffective("PRO").orElseThrow();
        PlanAiEntitlement max = entitlements.findEffective("MAX").orElseThrow();
        assertTrue(max.getMonthlyTotalTokens() > pro.getMonthlyTotalTokens());
        assertTrue(max.getMonthlyCostBudgetUsd().compareTo(pro.getMonthlyCostBudgetUsd()) > 0);
        assertTrue(rank(max.getCoachAccess()) >= rank(pro.getCoachAccess()));
        assertTrue(rank(max.getWorkoutPlanAccess()) >= rank(pro.getWorkoutPlanAccess()));
        assertTrue(rank(max.getNutritionPlanAccess()) >= rank(pro.getNutritionPlanAccess()));
        assertTrue(rank(max.getFoodImageAccess()) > rank(pro.getFoodImageAccess()), "MAX food images are ENABLED, PRO's are LIMITED");

        assertEquals(400_000L, pro.getMonthlyTotalTokens());
        assertEquals(0, new BigDecimal("0.35").compareTo(pro.getMonthlyCostBudgetUsd()));
        assertEquals(FeatureAccess.LIMITED, pro.getFoodImageAccess());
        assertEquals(60_000L, entitlements.findEffective("FREE").orElseThrow().getMonthlyTotalTokens());
    }

    @Test
    void maxSeedValuesAreConfigurableAndNeverOverwriteAnEditedRow() {
        entRows.clear();
        new PlanEntitlementSeeder(entRepo, catRepo, 60_000L, new BigDecimal("0.02"), 400_000L, new BigDecimal("0.35"),
                2_000_000L, new BigDecimal("2.50")).run(new DefaultApplicationArguments());
        assertEquals(2_000_000L, entitlements.findEffective("MAX").orElseThrow().getMonthlyTotalTokens());

        PlanAiEntitlement edited = new PlanAiEntitlement("MAX", true, 5L, null, null, BigDecimal.ONE,
                FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.ENABLED);
        entRows.put("MAX", edited);
        new PlanEntitlementSeeder(entRepo, catRepo, 60_000L, new BigDecimal("0.02"), 400_000L, new BigDecimal("0.35"),
                9_000_000L, new BigDecimal("9")).run(new DefaultApplicationArguments());
        assertSame(edited, entRows.get("MAX"));
    }

    @Test
    void maxFollowsTheCatalogueSwitchAndTheEnabledFlag() {
        // plan switched off in the catalogue
        catRows.put("MAX", new PlanDefinition("MAX", "Forma Max", null, false, false, false, 30, "EGP", null, null));
        assertTrue(entitlements.find("MAX").isPresent());
        assertTrue(entitlements.findEffective("MAX").isEmpty());
        // plan active again, entitlement disabled
        catRows.put("MAX", new PlanDefinition("MAX", "Forma Max", null, true, false, false, 30, "EGP", BigDecimal.ZERO, BigDecimal.ZERO));
        assertTrue(entitlements.findEffective("MAX").isPresent());
        entRows.put("MAX", new PlanAiEntitlement("MAX", false, 1L, null, null, BigDecimal.ONE,
                FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.ENABLED));
        assertTrue(entitlements.findEffective("MAX").isEmpty());
    }

    @Test
    void maxStaysHiddenAndNotPurchasable() {
        PlanDefinition max = catRows.get("MAX");
        assertTrue(max.isActive());
        assertFalse(max.isPublicVisible());
        assertFalse(max.isPurchasable());
        PlanCatalogueService cat = new PlanCatalogueService(catRepo);
        assertFalse(cat.isPurchasable("MAX"));
        when(catRepo.findAllByOrderByDisplayOrderAscCodeAsc()).thenReturn(List.copyOf(catRows.values()));
        assertFalse(cat.publicPlans().stream().anyMatch(p -> p.getCode().equals("MAX")));
    }

    // =========================================================================================== 2. tier resolution and fallback

    @Test
    void maxUserIsMaxWhileActiveAndFreeAfterExpiry() {
        assertEquals(UserPlan.MAX, userWith("MAX", Instant.now().plusSeconds(3600)).getEffectivePlan());
        assertEquals(UserPlan.MAX, userWith("MAX", null).getEffectivePlan(), "no expiry = no end");
        assertEquals(UserPlan.FREE, userWith("MAX", Instant.now().minusSeconds(1)).getEffectivePlan());
        assertEquals(UserPlan.FREE, userWith(null, null).getEffectivePlan());
        assertEquals(UserPlan.FREE, userWith("GOLD", null).getEffectivePlan(), "unknown stored plans fail safe to FREE");
    }

    @Test
    void adminRoleNeverReceivesMaxAutomatically() {
        User admin = userWith(null, null);
        ReflectionTestUtils.setField(admin, "role", UserRole.ADMIN);
        assertEquals(UserPlan.FREE, admin.getEffectivePlan());
        assertFalse(admin.hasStoredPaidPlan());
        admin.grantPlan("MAX", Instant.now().plusSeconds(3600));          // only an explicit, audited grant does this
        assertEquals(UserPlan.MAX, admin.getEffectivePlan());
        assertEquals(UserRole.ADMIN, admin.getRole(), "a plan never touches the role");
        admin.revokePro();
        assertEquals(UserPlan.FREE, admin.getEffectivePlan());
    }

    @Test
    void grantPlanRefusesFreeAndUnknownCodes() {
        User u = userWith(null, null);
        assertThrows(IllegalArgumentException.class, () -> u.grantPlan("FREE", null));
        assertThrows(IllegalArgumentException.class, () -> u.grantPlan("GOLD", null));
        assertThrows(IllegalArgumentException.class, () -> u.grantPlan(null, null));
        assertFalse(u.hasStoredPaidPlan());
        u.grantPlan("premium", null);
        assertEquals("PRO", u.getStoredPaidPlanCode(), "the legacy spelling is normalised");
    }

    // =========================================================================================== 3. per-request limits and routing

    @Test
    void maxPerRequestLimitsAreHigherThanProAndConfigurable() {
        CoachPlans plans = new CoachPlans("gemini-3.5-flash-lite", "", 10, 6, 800, 100, 12, 1500, "gemini-3.5-flash", "LOW");
        CoachPlans.PlanLimits pro = plans.forPlan(UserPlan.PRO), max = plans.forPlan(UserPlan.MAX);
        assertEquals("MAX", max.name());
        assertTrue(max.dailyMessages() > pro.dailyMessages());
        assertTrue(max.historyTurns() > pro.historyTurns());
        assertTrue(max.maxOutputTokens() > pro.maxOutputTokens());
        assertEquals(300, max.dailyMessages());
        assertEquals(20, max.historyTurns());
        assertEquals(3000, max.maxOutputTokens());
        assertEquals("gemini-3.5-flash", max.model(), "MAX uses the PRO model unless it has its own");
        assertEquals("LOW", max.thinkingLevel());
        assertEquals(100, pro.dailyMessages(), "PRO is unchanged");
        assertEquals(10, plans.forPlan(UserPlan.FREE).dailyMessages());
        assertEquals(10, plans.forPlan(null).dailyMessages());

        CoachPlans custom = new CoachPlans("m", "", 10, 6, 800, 100, 12, 1500, "", "", 500, 30, 4000, "own-model", "HIGH");
        assertEquals(500, custom.forPlan(UserPlan.MAX).dailyMessages());
        assertEquals(30, custom.forPlan(UserPlan.MAX).historyTurns());
        assertEquals(4000, custom.forPlan(UserPlan.MAX).maxOutputTokens());
        assertEquals("own-model", custom.forPlan(UserPlan.MAX).model());
        assertEquals("HIGH", custom.forPlan(UserPlan.MAX).thinkingLevel());
    }

    @Test
    void maxFoodImageDailyLimitIsHigherThanPro() {
        ImageUsageRepository repo = mock(ImageUsageRepository.class);
        ImageQuotaService q = new ImageQuotaService(repo, "UTC", 0, 5);
        assertEquals(0, q.dailyLimit(UserPlan.FREE));
        assertEquals(5, q.dailyLimit(UserPlan.PRO));
        assertEquals(15, q.dailyLimit(UserPlan.MAX));
        assertEquals(40, new ImageQuotaService(repo, "UTC", 0, 5, 40).dailyLimit(UserPlan.MAX));
    }

    @Test
    void maxUsesTheProRoutesUnlessItHasItsOwn() {
        CapabilityDetector det = new CapabilityDetector(Set.of());
        RoutingTable same = new RoutingTable("groq:small", "gemini:pro-model,groq:big", "", "", det);
        assertEquals(same.chain(UserPlan.PRO, AiCapability.TEXT), same.chain(UserPlan.MAX, AiCapability.TEXT));
        assertEquals(same.chain(UserPlan.PRO, AiCapability.VISION), same.chain(UserPlan.MAX, AiCapability.VISION));
        assertEquals(List.of("groq:small"), same.chain(UserPlan.FREE, AiCapability.TEXT).stream().map(ModelSpec::id).toList());

        RoutingTable own = new RoutingTable("groq:small", "gemini:pro-model", "", "", "groq:max-model", "", det);
        assertEquals(List.of("groq:max-model"), own.chain(UserPlan.MAX, AiCapability.TEXT).stream().map(ModelSpec::id).toList());
        assertEquals(List.of("gemini:pro-model"), own.chain(UserPlan.PRO, AiCapability.TEXT).stream().map(ModelSpec::id).toList(),
                "PRO is untouched by a MAX route");
    }

    @Test
    void maxIsQueuedLikeAPaidPlan() {
        assertEquals(15, AiJobQueuePolicy.boostSeconds(UserPlan.MAX, 15));
        assertEquals(15, AiJobQueuePolicy.boostSeconds(UserPlan.PRO, 15));
        assertEquals(0, AiJobQueuePolicy.boostSeconds(UserPlan.FREE, 15));
        assertEquals(0, AiJobQueuePolicy.boostSeconds(null, 15));
    }

    // =========================================================================================== 4. quota reservation with MAX

    private UserRepository users;
    private AiUsageLedgerService ledgers;
    private AiUsageLedgerRepository ledgerRepo;
    private AiQuotaReservationRepository repo;
    private AiUsageEventRepository events;
    private AiQuotaReservationService quota;

    /** The real entitlement service over the in-memory tables, and mocked ledger/reservation tables. */
    private void quotaFixture() {
        users = mock(UserRepository.class);
        ledgers = mock(AiUsageLedgerService.class);
        ledgerRepo = mock(AiUsageLedgerRepository.class);
        repo = mock(AiQuotaReservationRepository.class);
        events = mock(AiUsageEventRepository.class);
        AiUsageLedger ledger = mock(AiUsageLedger.class);
        when(ledger.getId()).thenReturn(LEDGER);
        when(ledger.getTotalTokens()).thenReturn(0L);
        when(ledger.getPendingTokens()).thenReturn(0L);
        when(ledger.getPeriodStart()).thenReturn(Instant.parse("2026-12-01T00:00:00Z"));
        when(ledger.getPeriodEnd()).thenReturn(Instant.parse("2027-01-01T00:00:00Z"));
        when(ledgers.currentPeriod()).thenReturn(new AiUsageLedgerPeriods.Period(
                Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2027-01-01T00:00:00Z")));
        when(ledgers.getOrCreate(any(), any())).thenReturn(ledger);
        when(ledgerRepo.findById(LEDGER)).thenReturn(Optional.of(ledger));
        when(ledgerRepo.subtractPending(any(), anyLong(), any())).thenReturn(1);
        when(repo.insertReserved(any(), eq(USER), eq(LEDGER), anyString(), anyLong(), any(), any(), any())).thenReturn(1);
        when(repo.findById(any())).thenAnswer(i -> Optional.of(reservation(i.getArgument(0), AiQuotaReservation.Status.RESERVED)));
        // The atomic SQL check of an EMPTY ledger, emulated: tokens <= token allowance AND cost <= cost allowance.
        when(ledgerRepo.addPending(eq(LEDGER), anyLong(), any(), anyLong(), any())).thenAnswer(i -> {
            long tokens = i.getArgument(1);
            BigDecimal cost = i.getArgument(2);
            long tokenLimit = i.getArgument(3);
            BigDecimal costLimit = i.getArgument(4);
            return tokens <= tokenLimit && cost.compareTo(costLimit) <= 0 ? 1 : 0;
        });
        quota = new AiQuotaReservationService(users, entitlements, ledgers, ledgerRepo, repo, events,
                Duration.ofSeconds(300), null, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static AiQuotaReservation reservation(UUID id, AiQuotaReservation.Status st) {
        Map<String, Object> v = new HashMap<>();
        v.put("getId", id);
        v.put("getUserId", USER);
        v.put("getLedgerId", LEDGER);
        v.put("getFeature", "COACH_CHAT");
        v.put("getReservedTokens", 2000L);
        v.put("getReservedCostUsd", new BigDecimal("0.002").setScale(10));
        v.put("getStatus", st);
        return mock(AiQuotaReservation.class, inv -> v.containsKey(inv.getMethod().getName())
                ? v.get(inv.getMethod().getName()) : RETURNS_DEFAULTS.answer(inv));
    }

    private void userIs(String plan, Instant expiry) {
        when(users.findById(USER)).thenReturn(Optional.of(userWith(plan, expiry)));
    }

    @Test
    void anActiveMaxUserReservesAgainstTheMaxAllowances() {
        quotaFixture();
        userIs("MAX", Instant.now().plusSeconds(3600));
        // 500,000 tokens / USD 0.50 is more than PRO's whole month, but inside MAX
        var r = quota.reserve(USER, "COACH_CHAT", 500_000, new BigDecimal("0.50"), "k1");
        assertEquals(AiQuotaReservation.Status.RESERVED, r.status());
        verify(ledgerRepo).addPending(eq(LEDGER), eq(500_000L), argThat(c -> c.compareTo(new BigDecimal("0.50")) == 0),
                eq(1_200_000L), argThat(c -> c.compareTo(new BigDecimal("1.05")) == 0));
    }

    @Test
    void theSameRequestIsRefusedForPro() {
        quotaFixture();
        userIs("PRO", Instant.now().plusSeconds(3600));
        var e = assertThrows(AiQuotaException.class, () -> quota.reserve(USER, "COACH_CHAT", 500_000, new BigDecimal("0.30"), null));
        assertEquals(TOKENS_EXHAUSTED, e.reason());
        verify(ledgerRepo).addPending(eq(LEDGER), eq(500_000L), any(), eq(400_000L), any());
    }

    @Test
    void maxCostAllowanceIsEnforcedToo() {
        quotaFixture();
        userIs("MAX", null);
        var e = assertThrows(AiQuotaException.class, () -> quota.reserve(USER, "COACH_CHAT", 1_000, new BigDecimal("2.00"), null));
        assertEquals(COST_EXHAUSTED, e.reason(), "tokens fit, the USD 1.05 allowance does not");
    }

    @Test
    void anExpiredMaxUserReservesAgainstFree() {
        quotaFixture();
        userIs("MAX", Instant.now().minusSeconds(60));
        quota.reserve(USER, "COACH_CHAT", 1_000, new BigDecimal("0.001"), null);
        verify(ledgerRepo).addPending(eq(LEDGER), eq(1_000L), any(), eq(60_000L), argThat(c -> c.compareTo(new BigDecimal("0.02")) == 0));
        var e = assertThrows(AiQuotaException.class, () -> quota.reserve(USER, "COACH_CHAT", 100_000, new BigDecimal("0.001"), null));
        assertEquals(TOKENS_EXHAUSTED, e.reason(), "100,000 tokens fit MAX but not FREE");
    }

    // =========================================================================================== 5. feature access

    @Test
    void maxMayUseEveryAiFeatureAndUnknownFeaturesStayDenied() {
        quotaFixture();
        userIs("MAX", null);
        for (String feature : List.of("COACH_CHAT", "COACH_SUMMARY", "COACH_WORKOUT_PLAN", "COACH_NUTRITION_PLAN", "FOOD_IMAGE_ANALYSIS")) {
            assertDoesNotThrow(() -> quota.reserve(USER, feature, 1_000, new BigDecimal("0.001"), null), feature);
        }
        assertEquals(UNKNOWN_FEATURE, assertThrows(AiQuotaException.class,
                () -> quota.reserve(USER, "SOMETHING_ELSE", 1_000, new BigDecimal("0.001"), null)).reason());
    }

    @Test
    void aDisabledMaxFeatureIsDeniedBeforeAnyReservation() {
        quotaFixture();
        userIs("MAX", null);
        entRows.put("MAX", new PlanAiEntitlement("MAX", true, 1_200_000L, null, null, new BigDecimal("1.05"),
                FeatureAccess.ENABLED, FeatureAccess.DISABLED, FeatureAccess.ENABLED, FeatureAccess.ENABLED));
        var e = assertThrows(AiQuotaException.class, () -> quota.reserve(USER, "COACH_WORKOUT_PLAN", 1_000, new BigDecimal("0.001"), null));
        assertEquals(FEATURE_DISABLED, e.reason());
        verifyNoInteractions(repo);
        assertDoesNotThrow(() -> quota.reserve(USER, "COACH_CHAT", 1_000, new BigDecimal("0.001"), null));
    }

    @Test
    void maxWithoutAnEffectiveEntitlementIsDenied() {
        quotaFixture();
        userIs("MAX", null);
        catRows.put("MAX", new PlanDefinition("MAX", "Forma Max", null, false, false, false, 30, "EGP", null, null));   // switched off
        assertEquals(PLAN_NOT_ENTITLED, assertThrows(AiQuotaException.class,
                () -> quota.reserve(USER, "COACH_CHAT", 1_000, new BigDecimal("0.001"), null)).reason());
        verifyNoInteractions(repo, ledgerRepo);
    }

    // =========================================================================================== 6. settlement of a MAX reservation

    @Test
    void aMaxReservationIsSettledLikeAnyOtherAndGivesAllPendingBackOnce() {
        quotaFixture();
        userIs("MAX", null);
        var reserved = quota.reserve(USER, "COACH_CHAT", 2_000, new BigDecimal("0.002"), "k");
        assertEquals(AiQuotaReservation.Status.RESERVED, reserved.status());

        // the stored reservation as RESERVED, then as SETTLED once markSettled has run
        AiQuotaReservation open = reservation(RID, AiQuotaReservation.Status.RESERVED);
        when(repo.findByIdAndUserId(RID, USER)).thenReturn(Optional.of(open));
        when(events.countByUserIdAndOperationId(USER, OP)).thenReturn(1L);
        when(events.existsByUserIdAndOperationIdAndAttemptStatus(USER, OP, "SUCCESS")).thenReturn(true);
        Map<String, Object> settled = new HashMap<>();
        settled.put("getId", RID);
        settled.put("getUserId", USER);
        settled.put("getLedgerId", LEDGER);
        settled.put("getFeature", "COACH_CHAT");
        settled.put("getStatus", AiQuotaReservation.Status.SETTLED);
        settled.put("getReservedTokens", 2000L);
        settled.put("getReservedCostUsd", new BigDecimal("0.002").setScale(10));
        settled.put("getOperationId", OP);
        settled.put("getOutcome", "SUCCESS");
        settled.put("getUsageAccuracy", "ACTUAL");
        settled.put("getCostStatus", "KNOWN");
        settled.put("getActualTotalTokens", 800L);
        settled.put("getTokenDelta", -1200L);
        AiQuotaReservation done = mock(AiQuotaReservation.class, inv -> settled.containsKey(inv.getMethod().getName())
                ? settled.get(inv.getMethod().getName()) : RETURNS_DEFAULTS.answer(inv));
        when(repo.markSettled(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                anyLong(), any(), any())).thenReturn(1);
        when(repo.findById(RID)).thenReturn(Optional.of(done));

        Settlement s = quota.settle(USER, RID, new SettlementRequest(OP, 300L, 500L, 800L, new BigDecimal("0.001"),
                TokenUsage.Accuracy.ACTUAL, false));
        assertEquals(SettlementOutcome.SUCCESS, s.outcome());
        assertEquals(800L, s.chargedTokens());
        // refresh runs twice by design: once in reserve() before the atomic reservation, once in settle() to re-derive the ledger from the stored events
        verify(ledgers, times(2)).refresh(eq(USER), any());
        verify(ledgerRepo, times(1)).subtractPending(eq(LEDGER), eq(2000L), argThat(c -> c.compareTo(new BigDecimal("0.002")) == 0));
    }

    // =========================================================================================== 7. admin grant, expiry, fallback

    private final UserRepository lcUsers = mock(UserRepository.class);
    private final SubscriptionAuditRepository audits = mock(SubscriptionAuditRepository.class);
    private final SubscriptionTermRepository terms = mock(SubscriptionTermRepository.class);
    private final UUID uid = UUID.randomUUID();
    private final User target = new User("cd34ef56", "Lee", "hash", "lee@example.com");

    { ReflectionTestUtils.setField(target, "id", uid); }

    /** Catalogue as migration 021 leaves it: PRO purchasable and public, MAX active, hidden, not purchasable, price 0.00. */
    private static PlanCatalogueService lifecycleCatalogue(boolean maxActive) {
        PlanCatalogueService c = mock(PlanCatalogueService.class);
        when(c.find("PRO")).thenReturn(Optional.of(new PlanDefinition("PRO", "Pro", null, true, true, true, 20, "EGP",
                new BigDecimal("149.00"), new BigDecimal("1490.00"))));
        when(c.find("MAX")).thenReturn(Optional.of(new PlanDefinition("MAX", "Max", null, maxActive, false, false, 30, "EGP",
                maxActive ? new BigDecimal("0.00") : null, maxActive ? new BigDecimal("0.00") : null)));
        when(c.find("FREE")).thenReturn(Optional.of(new PlanDefinition("FREE", "Free", null, true, true, false, 10, "EGP",
                BigDecimal.ZERO, BigDecimal.ZERO)));
        return c;
    }

    private SubscriptionLifecycleService lifecycle(Instant now, boolean maxActive) {
        when(lcUsers.lockById(uid)).thenReturn(Optional.of(uid));
        when(lcUsers.findById(uid)).thenReturn(Optional.of(target));
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        return new SubscriptionLifecycleService(lcUsers, audits, terms,
                new SubscriptionTermService(lifecycleCatalogue(maxActive), ZoneOffset.UTC, clock), clock);
    }

    private ActivationCommand grant(String plan, Interval i, Source s, Instant end, Action a) {
        return new ActivationCommand(uid, plan, i, s, null, end, ADMIN, a, null, "internal testing");
    }

    private static ResponseStatusException status(int code, Runnable r) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, r::run);
        assertEquals(code, e.getStatusCode().value());
        return e;
    }

    private SubscriptionAudit lastAudit() {
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits, atLeastOnce()).save(a.capture());
        return a.getAllValues().get(a.getAllValues().size() - 1);
    }

    @Test
    void anAdministratorGrantsMaxThroughTheLifecycleServiceWithATermAndAnAuditRow() {
        Outcome o = lifecycle(NOW, true).activate(grant("MAX", Interval.MONTHLY, Source.ADMIN, null, Action.ACTIVATE));
        assertEquals("MAX", o.planCode());
        assertEquals(Instant.parse("2027-01-14T10:00:00Z"), o.periodEnd());
        assertEquals(0, BigDecimal.ZERO.compareTo(o.priceAmount()), "internal tier: nobody is charged");
        assertEquals(UserPlan.MAX, target.getEffectivePlan());
        assertEquals("MAX", target.getStoredPaidPlanCode());
        assertEquals(o.periodEnd(), target.getSubscriptionExpiresAt());
        verify(terms).save(argThat((SubscriptionTerm t) -> "MAX".equals(t.getPlanCode()) && t.getStatus() == Status.ACTIVE));

        SubscriptionAudit a = lastAudit();
        assertEquals(Action.ACTIVATE, a.getAction());
        assertEquals("FREE", a.getPreviousPlan());
        assertEquals("MAX", a.getNewPlan());
        assertEquals(ADMIN, a.getActorId());
    }

    @Test
    void theExistingAdminEndpointServiceGrantsMaxFromOneRequestBody() {
        SubscriptionLifecycleService lc = lifecycle(NOW, true);
        SubscriptionService api = new SubscriptionService(lcUsers, mock(SubscriptionRequestRepository.class), lc,
                mock(AdminQueryRepository.class), Clock.fixed(NOW, ZoneOffset.UTC));
        TermChangeView v = api.activateTerm(ADMIN, uid, new PlanTermBody("max", "MONTHLY", "Internal testing"));
        assertEquals("MAX", v.plan());
        assertEquals("MONTHLY", v.billingInterval());
        assertEquals("MAX", v.user().plan());
        assertEquals("ACTIVE", v.user().subscriptionState());
        assertEquals(UserPlan.MAX, target.getEffectivePlan());
        assertEquals(Action.ACTIVATE, lastAudit().getAction());
    }

    @Test
    void maxCannotBeGrantedByRequestsCodesPaymentsOrWhileInactive() {
        SubscriptionLifecycleService lc = lifecycle(NOW, true);
        Instant end = NOW.plus(30, ChronoUnit.DAYS);
        status(400, () -> lc.activate(grant("MAX", Interval.CUSTOM, Source.REQUEST_APPROVAL, end, Action.REQUEST_APPROVED)));
        status(400, () -> lc.activate(grant("MAX", Interval.CUSTOM, Source.REDEMPTION, end, Action.CODE_REDEEMED)));
        status(400, () -> lc.activate(grant("MAX", Interval.MONTHLY, Source.PURCHASE, null, Action.ACTIVATE)));
        status(400, () -> lc.activate(grant("FREE", Interval.MONTHLY, Source.ADMIN, null, Action.ACTIVATE)));
        assertFalse(target.hasStoredPaidPlan());
        verify(audits, never()).save(any());

        status(400, () -> lifecycle(NOW, false).activate(grant("MAX", Interval.MONTHLY, Source.ADMIN, null, Action.ACTIVATE)));
        assertFalse(target.hasStoredPaidPlan(), "an inactive MAX plan is refused");
    }

    @Test
    void aProCodeNeverExtendsOrReplacesAnActiveMax() {
        SubscriptionLifecycleService lc = lifecycle(NOW, true);
        lc.activate(grant("MAX", Interval.MONTHLY, Source.ADMIN, null, Action.ACTIVATE));
        SubscriptionTerm maxTerm = capturedTerm();
        when(terms.findFirstByUserIdAndStatus(uid, Status.ACTIVE)).thenReturn(Optional.of(maxTerm));
        Instant before = target.getSubscriptionExpiresAt();

        status(409, () -> lc.grantOrExtend(grant("PRO", Interval.CUSTOM, Source.REDEMPTION, NOW.plus(60, ChronoUnit.DAYS), Action.CODE_REDEEMED)));
        assertEquals(UserPlan.MAX, target.getEffectivePlan());
        assertEquals(before, target.getSubscriptionExpiresAt(), "nothing moved");
    }

    @Test
    void anAdministratorCanChangeBetweenProAndMaxAndExtendMax() {
        SubscriptionLifecycleService lc = lifecycle(NOW, true);
        lc.activate(grant("PRO", Interval.MONTHLY, Source.ADMIN, null, Action.ACTIVATE));
        SubscriptionTerm proTerm = capturedTerm();   // read the saved term BEFORE starting the stubbing
        when(terms.findFirstByUserIdAndStatus(uid, Status.ACTIVE)).thenReturn(Optional.of(proTerm));
        assertEquals(UserPlan.PRO, target.getEffectivePlan());

        Outcome up = lc.changePlan(new ChangeCommand(uid, "MAX", Interval.MONTHLY, ADMIN, "upgrade for testing"));
        assertEquals("MAX", up.planCode());
        assertEquals(UserPlan.MAX, target.getEffectivePlan());
        SubscriptionAudit a = lastAudit();
        assertEquals(Action.PLAN_CHANGED, a.getAction());
        assertEquals("PRO", a.getPreviousPlan());
        assertEquals("MAX", a.getNewPlan());

        SubscriptionTerm maxTermAfterChange = capturedTerm();   // read the saved term BEFORE starting the stubbing
        when(terms.findFirstByUserIdAndStatus(uid, Status.ACTIVE)).thenReturn(Optional.of(maxTermAfterChange));
        status(409, () -> lc.changePlan(new ChangeCommand(uid, "MAX", Interval.MONTHLY, ADMIN, null)));   // already MAX monthly

        Outcome ext = lc.extend(new ExtensionCommand(uid, null, ADMIN, Action.EXTEND, null, "one more month"));
        assertTrue(ext.extended());
        assertEquals("MAX", ext.planCode());
        assertEquals(UserPlan.MAX, target.getEffectivePlan(), "extending MAX keeps MAX");
        assertEquals("MAX", lastAudit().getNewPlan());
    }

    @Test
    void anExpiredMaxIsClosedBySweepFallsBackToFreeAndIsAudited() {
        // MAX granted a month ago, its term ended at NOW - 1h; the sweep runs at NOW
        Instant start = NOW.minus(31, ChronoUnit.DAYS);
        SubscriptionLifecycleService lc = lifecycle(NOW, true);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        SubscriptionTerm t = new SubscriptionTermService(lifecycleCatalogue(true), ZoneOffset.UTC, clock)
                .newCustomTerm(uid, "MAX", Source.ADMIN, start, NOW.minus(1, ChronoUnit.HOURS));
        when(terms.findFirstByUserIdAndStatus(uid, Status.ACTIVE)).thenReturn(Optional.of(t));
        target.grantPlan("MAX", NOW.minus(1, ChronoUnit.HOURS));

        assertEquals(UserPlan.FREE, target.getEffectivePlan(), "already FREE at read time, before the sweep");
        assertTrue(lc.expireIfDue(uid));
        assertFalse(target.hasStoredPaidPlan());
        assertEquals(UserPlan.FREE, target.getEffectivePlan());
        assertEquals(Status.EXPIRED, t.getStatus());
        SubscriptionAudit a = lastAudit();
        assertEquals(Action.EXPIRED, a.getAction());
        assertEquals("MAX", a.getPreviousPlan());
        assertEquals("FREE", a.getNewPlan());
        assertEquals(SubscriptionLifecycleService.SYSTEM_ACTOR, a.getActorId());

        when(terms.findFirstByUserIdAndStatus(uid, Status.ACTIVE)).thenReturn(Optional.empty());
        assertFalse(lc.expireIfDue(uid), "a second sweep changes nothing");
    }

    @Test
    void aRunningMaxIsNotTouchedByTheSweepAndDeactivationReturnsToFree() {
        SubscriptionLifecycleService lc = lifecycle(NOW, true);
        lc.activate(grant("MAX", Interval.MONTHLY, Source.ADMIN, null, Action.ACTIVATE));
        SubscriptionTerm runningTerm = capturedTerm();   // read the saved term BEFORE starting the stubbing
        when(terms.findFirstByUserIdAndStatus(uid, Status.ACTIVE)).thenReturn(Optional.of(runningTerm));
        assertFalse(lc.expireIfDue(uid));
        assertEquals(UserPlan.MAX, target.getEffectivePlan());

        lc.deactivate(uid, ADMIN, "test over");
        assertFalse(target.hasStoredPaidPlan());
        assertEquals(UserPlan.FREE, target.getEffectivePlan());
        SubscriptionAudit a = lastAudit();
        assertEquals(Action.DEACTIVATE, a.getAction());
        assertEquals("MAX", a.getPreviousPlan());
        assertEquals("FREE", a.getNewPlan());
    }

    @Test
    void subscriptionStateTreatsMaxAsAPaidTier() {
        assertEquals("ACTIVE", SubscriptionService.stateOf("MAX", NOW.plusSeconds(60), NOW));
        assertEquals("ACTIVE", SubscriptionService.stateOf("MAX", null, NOW));
        assertEquals("EXPIRED", SubscriptionService.stateOf("MAX", NOW.minusSeconds(60), NOW));
        assertEquals("NONE", SubscriptionService.stateOf(null, null, NOW));
        assertEquals("NONE", SubscriptionService.stateOf("GOLD", null, NOW));
        assertEquals("ACTIVE", SubscriptionService.stateOf("PRO", null, NOW), "PRO is unchanged");
    }

    /** The term most recently passed to {@code terms.save}. */
    private SubscriptionTerm capturedTerm() {
        ArgumentCaptor<SubscriptionTerm> c = ArgumentCaptor.forClass(SubscriptionTerm.class);
        verify(terms, atLeastOnce()).save(c.capture());
        return c.getAllValues().get(c.getAllValues().size() - 1);
    }
}
