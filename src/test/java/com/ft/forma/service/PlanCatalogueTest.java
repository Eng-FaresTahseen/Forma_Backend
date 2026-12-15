package com.ft.forma.service;

import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.entity.subscription.SubscriptionAudit;
import com.ft.forma.dto.SubscriptionDtos.AuditView;
import com.ft.forma.repository.subscription.PlanDefinitionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Milestone 3C-1: plan catalogue records, PREMIUM->PRO aliasing, role/plan independence. MAX became an internal, hidden, admin-assigned tier in migration 021. */
class PlanCatalogueTest {

    private static final BigDecimal MONTHLY = new BigDecimal("149");
    private static final BigDecimal ANNUAL = new BigDecimal("1490");

    private static PlanDefinition byCode(List<PlanDefinition> l, String code) {
        return l.stream().filter(p -> p.getCode().equals(code)).findFirst().orElseThrow();
    }

    // ---- FREE / PRO / MAX records ----

    @Test
    void initialRecordsAreFreeProAndInternalMax() {
        List<PlanDefinition> d = PlanCatalogueSeeder.defaults("EGP", MONTHLY, ANNUAL);
        assertEquals(List.of("FREE", "PRO", "MAX"), d.stream().map(PlanDefinition::getCode).toList());

        PlanDefinition free = byCode(d, "FREE");
        assertEquals("Forma Free", free.getDisplayName());
        assertTrue(free.isActive());
        assertFalse(free.isPurchasable());

        PlanDefinition pro = byCode(d, "PRO");
        assertEquals("Forma Pro", pro.getDisplayName());
        assertTrue(pro.isActive() && pro.isPublicVisible() && pro.isPurchasable());
        assertEquals("EGP", pro.getCurrency());
        assertEquals(0, MONTHLY.compareTo(pro.getMonthlyPrice()));
        assertEquals(0, ANNUAL.compareTo(pro.getAnnualPrice()));

        PlanDefinition max = byCode(d, "MAX");
        assertEquals("Forma Max", max.getDisplayName());
        assertTrue(max.isActive(), "MAX is active so an administrator can assign it");
        assertFalse(max.isPublicVisible());
        assertFalse(max.isPurchasable());
        assertFalse(max.isAvailableForPurchase());
        assertFalse(max.isShownPublicly());
        assertEquals(0, BigDecimal.ZERO.compareTo(max.getMonthlyPrice()), "internal tier: nobody is charged");
        assertEquals(0, BigDecimal.ZERO.compareTo(max.getAnnualPrice()));
    }

    @Test
    void displayOrderIsFreeProMax() {
        List<PlanDefinition> d = PlanCatalogueSeeder.defaults("EGP", MONTHLY, ANNUAL);
        assertTrue(byCode(d, "FREE").getDisplayOrder() < byCode(d, "PRO").getDisplayOrder());
        assertTrue(byCode(d, "PRO").getDisplayOrder() < byCode(d, "MAX").getDisplayOrder());
    }

    @Test
    void seedPricesComeFromTheArgumentsNotFromConstants() {
        List<PlanDefinition> d = PlanCatalogueSeeder.defaults("USD", new BigDecimal("9"), new BigDecimal("90"));
        assertEquals("USD", byCode(d, "PRO").getCurrency());
        assertEquals(0, new BigDecimal("9").compareTo(byCode(d, "PRO").getMonthlyPrice()));
        assertEquals(0, new BigDecimal("90").compareTo(byCode(d, "PRO").getAnnualPrice()));
    }

    @Test
    void seederInsertsOnlyMissingRowsAndNeverOverwrites() {
        PlanDefinitionRepository repo = mock(PlanDefinitionRepository.class);
        when(repo.existsById("FREE")).thenReturn(true);
        when(repo.existsById("PRO")).thenReturn(true); // e.g. price edited in the database
        when(repo.existsById("MAX")).thenReturn(false);
        new PlanCatalogueSeeder(repo, "EGP", MONTHLY, ANNUAL).run(new DefaultApplicationArguments());
        verify(repo, times(1)).save(any());
        verify(repo).save(argThat(p -> "MAX".equals(p.getCode()) && p.isActive() && !p.isPublicVisible() && !p.isPurchasable()));
    }

    @Test
    void seederFailureDoesNotBlockStartup() {
        PlanDefinitionRepository repo = mock(PlanDefinitionRepository.class);
        when(repo.existsById(any())).thenThrow(new IllegalStateException("db down"));
        assertDoesNotThrow(() -> new PlanCatalogueSeeder(repo, "EGP", MONTHLY, ANNUAL).run(new DefaultApplicationArguments()));
    }

    // ---- catalogue service ----

    @Test
    void publicPlansHideMaxAndMaxIsNotPurchasable() {
        PlanDefinitionRepository repo = mock(PlanDefinitionRepository.class);
        List<PlanDefinition> all = PlanCatalogueSeeder.defaults("EGP", MONTHLY, ANNUAL);
        when(repo.findAllByOrderByDisplayOrderAscCodeAsc()).thenReturn(all);
        when(repo.findById("PRO")).thenReturn(Optional.of(byCode(all, "PRO")));
        when(repo.findById("MAX")).thenReturn(Optional.of(byCode(all, "MAX")));
        PlanCatalogueService svc = new PlanCatalogueService(repo);

        assertEquals(List.of("FREE", "PRO"), svc.publicPlans().stream().map(PlanDefinition::getCode).toList());
        assertTrue(svc.isPurchasable("PRO"));
        assertTrue(svc.isPurchasable("premium"), "the legacy spelling resolves to PRO");
        assertFalse(svc.isPurchasable("MAX"));
        assertFalse(svc.isPurchasable("NOPE"));
        assertFalse(svc.isPurchasable(null));
        verify(repo, never()).findById("PREMIUM");
    }

    // ---- aliasing / migration compatibility ----

    @Test
    void legacyPremiumNormalisesToProAndNothingElseChanges() {
        assertEquals("PRO", PlanCodes.normalize("PREMIUM"));
        assertEquals("PRO", PlanCodes.normalize(" premium "));
        assertEquals("PRO", PlanCodes.normalize("pro"));
        assertEquals("FREE", PlanCodes.normalize("free"));
        assertEquals("MAX", PlanCodes.normalize("MAX"));
        assertNull(PlanCodes.normalize(null));
        assertNull(PlanCodes.normalize("  "));
        assertTrue(PlanCodes.isPro("PREMIUM") && PlanCodes.isPro("PRO"));
        assertFalse(PlanCodes.isPro("MAX") || PlanCodes.isPro("FREE") || PlanCodes.isPro(null));
    }

    @Test
    void storedPremiumAndProBehaveTheSameIncludingExpiry() {
        for (String stored : List.of("PREMIUM", "PRO")) {
            User active = userWith(stored, Instant.now().plusSeconds(3600));
            User noExpiry = userWith(stored, null);
            User expired = userWith(stored, Instant.now().minusSeconds(3600));
            assertEquals(UserPlan.PRO, active.getEffectivePlan(), stored);
            assertEquals(UserPlan.PRO, noExpiry.getEffectivePlan(), stored);
            assertEquals(UserPlan.FREE, expired.getEffectivePlan(), stored);
            assertTrue(active.hasStoredPro() && expired.hasStoredPro());
        }
    }

    @Test
    void grantWritesProNeverPremiumAndKeepsTheExpiry() {
        User u = userWith("PREMIUM", null);
        Instant expiry = Instant.now().plusSeconds(86_400);
        u.grantPro(expiry);
        assertEquals("PRO", ReflectionTestUtils.getField(u, "subscriptionPlan"));
        assertEquals(expiry, u.getSubscriptionExpiresAt());
    }

    @Test
    void storedMaxIsATierWhileActiveAndFallsBackToFreeWhenExpired() {
        User active = userWith("MAX", Instant.now().plusSeconds(3600));
        assertEquals(UserPlan.MAX, active.getEffectivePlan());
        assertFalse(active.hasStoredPro(), "MAX is not PRO");
        assertTrue(active.hasStoredPaidPlan());
        assertEquals("MAX", active.getStoredPaidPlanCode());

        User expired = userWith("MAX", Instant.now().minusSeconds(3600));
        assertEquals(UserPlan.FREE, expired.getEffectivePlan(), "an expired MAX counts as FREE");

        assertEquals(UserPlan.FREE, userWith("GOLD", null).getEffectivePlan(), "an unknown stored plan fails safe to FREE");
        assertEquals(List.of(UserPlan.FREE, UserPlan.PRO, UserPlan.MAX), List.of(UserPlan.values()));
        assertFalse(UserPlan.FREE.isPaid());
        assertTrue(UserPlan.PRO.isPaid() && UserPlan.MAX.isPaid());
    }

    // ---- role vs plan ----

    @Test
    void adminRoleIsIndependentFromThePlan() {
        User admin = userWith(null, null);
        ReflectionTestUtils.setField(admin, "role", UserRole.ADMIN);
        assertEquals(UserRole.ADMIN, admin.getRole());
        assertEquals(UserPlan.FREE, admin.getEffectivePlan(), "an administrator is not given any paid plan");
        assertFalse(admin.hasStoredPro());

        admin.grantPro(Instant.now().plusSeconds(3600));
        assertEquals(UserRole.ADMIN, admin.getRole(), "plan changes never touch the role");
        admin.revokePro();
        assertEquals(UserRole.ADMIN, admin.getRole());
        assertEquals(UserPlan.FREE, admin.getEffectivePlan());

        User plain = userWith("PRO", null);
        assertEquals(UserRole.USER, plain.getRole(), "a Pro user is not an administrator");
    }

    // ---- audit history ----

    @Test
    void legacyAuditRowsAreReadAsProWithoutBeingModified() {
        Instant t = Instant.parse("2026-12-01T00:00:00Z");
        SubscriptionAudit old = new SubscriptionAudit(UUID.randomUUID(), UUID.randomUUID(), SubscriptionAudit.Action.ACTIVATE,
                "FREE", null, "PREMIUM", t.plusSeconds(100), null, "gift", t);
        ReflectionTestUtils.setField(old, "id", UUID.randomUUID());
        AuditView v = AuditView.from(old);
        assertEquals("PRO", v.newPlan());
        assertEquals("FREE", v.previousPlan());
        assertEquals(t.plusSeconds(100), v.newExpiresAt());
        assertEquals("PREMIUM", old.getNewPlan(), "the stored audit row itself is never rewritten");
    }

    private static User userWith(String plan, Instant expiry) {
        User u = new User("ab12cd34", "Sam", "hash", "sam@example.com");
        ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(u, "subscriptionPlan", plan);
        ReflectionTestUtils.setField(u, "subscriptionExpiresAt", expiry);
        return u;
    }
}
