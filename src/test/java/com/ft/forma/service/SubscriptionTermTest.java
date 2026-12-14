package com.ft.forma.service;

import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.entity.subscription.SubscriptionTerm;
import com.ft.forma.entity.subscription.SubscriptionTerm.Interval;
import com.ft.forma.entity.subscription.SubscriptionTerm.Source;
import com.ft.forma.entity.subscription.SubscriptionTerm.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 3C-3A: subscription term model (pure logic and static checks; no database). */
class SubscriptionTermTest {

    private static final ZoneId UTC = ZoneOffset.UTC;
    private static final UUID USER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    private PlanCatalogueService catalogue;
    private SubscriptionTermService service;

    private static PlanDefinition pro(String monthly, String annual) {
        return new PlanDefinition("PRO", "Pro", null, true, true, true, 2, "EGP", new BigDecimal(monthly), new BigDecimal(annual));
    }

    @BeforeEach
    void setUp() {
        catalogue = mock(PlanCatalogueService.class);
        when(catalogue.find("PRO")).thenReturn(Optional.of(pro("149.00", "1490.00")));
        when(catalogue.find("MAX")).thenReturn(Optional.of(
                new PlanDefinition("MAX", "Max", null, false, false, false, 3, "EGP", null, null)));
        service = new SubscriptionTermService(catalogue, UTC, Clock.fixed(NOW, UTC));
    }

    @Test
    void monthlyTermIsOneCalendarMonthWithTheCataloguePrice() {
        SubscriptionTerm t = service.newTerm(USER, "PRO", Interval.MONTHLY, Source.PURCHASE, null);
        assertEquals(Interval.MONTHLY, t.getBillingInterval());
        assertEquals(Status.ACTIVE, t.getStatus());
        assertEquals(NOW, t.getStartedAt());
        assertEquals(NOW, t.getCurrentPeriodStart());
        assertEquals(Instant.parse("2027-01-14T10:00:00Z"), t.getCurrentPeriodEnd());
        assertEquals(new BigDecimal("149.00"), t.getPriceAmount());
        assertEquals("EGP", t.getPriceCurrency());
        assertEquals(NOW, t.getActivatedAt());
    }

    @Test
    void annualTermIsOneCalendarYearWithTheAnnualPrice() {
        SubscriptionTerm t = service.newTerm(USER, "PRO", Interval.ANNUAL, Source.ADMIN, null);
        assertEquals(Instant.parse("2027-12-14T10:00:00Z"), t.getCurrentPeriodEnd());
        assertEquals(new BigDecimal("1490.00"), t.getPriceAmount());
    }

    @Test
    void monthBoundariesUseCalendarMonthsAnchoredToTheStartDay() {
        Instant jan31 = Instant.parse("2027-01-31T08:00:00Z");
        assertEquals(Instant.parse("2027-02-28T08:00:00Z"), SubscriptionTermService.periodEnd(jan31, Interval.MONTHLY, UTC, 1));
        assertEquals(Instant.parse("2028-02-29T08:00:00Z"),
                SubscriptionTermService.periodEnd(Instant.parse("2028-01-31T08:00:00Z"), Interval.MONTHLY, UTC, 1)); // leap Feb
        // no drift: the 2nd term still lands on the 31st, not on the 28th
        assertEquals(Instant.parse("2027-03-31T08:00:00Z"), SubscriptionTermService.periodEnd(jan31, Interval.MONTHLY, UTC, 2));
        assertEquals(Instant.parse("2027-01-01T00:00:00Z"),
                SubscriptionTermService.periodEnd(Instant.parse("2026-12-01T00:00:00Z"), Interval.MONTHLY, UTC, 1)); // year rollover
        // not a fixed 30-day approximation
        assertNotEquals(jan31.plusSeconds(30L * 86400), SubscriptionTermService.periodEnd(jan31, Interval.MONTHLY, UTC, 1));
    }

    @Test
    void yearBoundariesHandleLeapYears() {
        assertEquals(Instant.parse("2025-02-28T09:00:00Z"),
                SubscriptionTermService.periodEnd(Instant.parse("2024-02-29T09:00:00Z"), Interval.ANNUAL, UTC, 1));
        assertEquals(Instant.parse("2028-02-29T09:00:00Z"),   // 4 years from a leap day, anchored
                SubscriptionTermService.periodEnd(Instant.parse("2024-02-29T09:00:00Z"), Interval.ANNUAL, UTC, 4));
        // a year that contains 29 Feb is 366 days, one that does not is 365: calendar, not 365 days
        Instant s = Instant.parse("2027-06-01T00:00:00Z");
        assertEquals(366L * 86400, SubscriptionTermService.periodEnd(s, Interval.ANNUAL, UTC, 1).getEpochSecond() - s.getEpochSecond());
        Instant s2 = Instant.parse("2026-06-01T00:00:00Z");
        assertEquals(365L * 86400, SubscriptionTermService.periodEnd(s2, Interval.ANNUAL, UTC, 1).getEpochSecond() - s2.getEpochSecond());
    }

    @Test
    void historicalPriceSnapshotSurvivesACataloguePriceChange() {
        SubscriptionTerm before = service.newTerm(USER, "PRO", Interval.MONTHLY, Source.PURCHASE, null);
        when(catalogue.find("PRO")).thenReturn(Optional.of(pro("199.00", "1990.00")));
        SubscriptionTerm after = service.newTerm(USER, "PRO", Interval.MONTHLY, Source.PURCHASE, null);
        assertEquals(new BigDecimal("149.00"), before.getPriceAmount());   // untouched: no recalculation path exists
        assertEquals(new BigDecimal("199.00"), after.getPriceAmount());
        assertTrue(Arrays.stream(SubscriptionTerm.class.getDeclaredMethods()).noneMatch(m -> m.getName().startsWith("set")));
    }

    @Test
    void legacyCustomDurationIsKeptCustomWithoutAGuessedPrice() {
        Instant end = Instant.parse("2027-03-09T12:34:56Z");
        SubscriptionTerm t = service.newCustomTerm(USER, "PRO", Source.REDEMPTION, null, end);
        assertEquals(Interval.CUSTOM, t.getBillingInterval());
        assertEquals(Source.REDEMPTION, t.getSource());
        assertNull(t.getPriceAmount());
        assertNull(t.getPriceCurrency());
        assertThrows(IllegalArgumentException.class, () -> SubscriptionTermService.periodEnd(NOW, Interval.CUSTOM, UTC, 1));
        assertThrows(IllegalArgumentException.class, () -> service.newCustomTerm(USER, "PRO", Source.ADMIN, NOW, NOW));
        assertThrows(IllegalArgumentException.class, () -> service.newTerm(USER, "PRO", Interval.CUSTOM, Source.ADMIN, null));
    }

    @Test
    void existingExpirationIsPreservedExactlyAndTheMigrationOnlyAddsData() throws Exception {
        Instant end = Instant.parse("2027-03-09T12:34:56.789Z");
        assertEquals(end, service.newCustomTerm(USER, "PRO", Source.ADMIN, NOW, end).getCurrentPeriodEnd());   // to the millisecond

        Path p = Path.of("db/migrations/018_subscription_terms.sql");
        String sql = Files.readString(p).toLowerCase();
        String code = sql.lines().filter(l -> !l.trim().startsWith("--")).reduce("", (a, b) -> a + b + "\n");
        assertFalse(code.contains("update users"), "migration must not rewrite users");
        assertFalse(code.contains("alter table users"));
        assertFalse(code.contains("delete from"));
        assertFalse(code.contains("drop "));
        assertTrue(code.contains("subscription_expires_at"));                     // copied, not changed
        assertTrue(code.contains("not exists (select 1 from subscription_term")); // no duplicate terms on a re-run
        assertTrue(code.contains("uk_subterm_one_active"));
    }

    @Test
    void adminRoleDoesNotGrantAnyPlan() throws Exception {
        User admin = new User("ab12cd34", "Ada", "hash", "ada@example.com");
        var f = User.class.getDeclaredField("role");
        f.setAccessible(true);
        f.set(admin, UserRole.ADMIN);
        assertEquals(UserRole.ADMIN, admin.getRole());
        assertEquals(UserPlan.FREE, admin.getEffectivePlan());
        assertEquals(UserPlan.FREE, PlanCodes.toUserPlan("MAX"));
        // a term is created for a plan code, never derived from a role
        assertFalse(Arrays.stream(SubscriptionTermService.class.getDeclaredMethods()).anyMatch(m -> m.toString().contains("UserRole")));
    }

    @Test
    void maxStaysInactiveAndGetsNoTerm() {
        assertThrows(IllegalArgumentException.class, () -> service.newTerm(USER, "MAX", Interval.MONTHLY, Source.ADMIN, null));
        assertThrows(IllegalArgumentException.class, () -> service.newCustomTerm(USER, "MAX", Source.ADMIN, NOW, NOW.plusSeconds(3600)));
        assertThrows(IllegalArgumentException.class, () -> service.newTerm(USER, "NOPE", Interval.MONTHLY, Source.ADMIN, null));
    }
}
