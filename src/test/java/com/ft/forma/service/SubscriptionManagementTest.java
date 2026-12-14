package com.ft.forma.service;

import com.ft.forma.controller.AdminSubscriptionController;
import com.ft.forma.controller.AdminUserController;
import com.ft.forma.controller.SubscriptionController;
import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.dto.SubscriptionDtos.SubscriptionChangeBody;
import com.ft.forma.dto.SubscriptionManagementDtos.*;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.entity.subscription.SubscriptionAudit;
import com.ft.forma.entity.subscription.SubscriptionAudit.Action;
import com.ft.forma.entity.subscription.SubscriptionTerm;
import com.ft.forma.entity.subscription.SubscriptionTerm.Interval;
import com.ft.forma.entity.subscription.SubscriptionTerm.Source;
import com.ft.forma.entity.subscription.SubscriptionTerm.Status;
import com.ft.forma.repository.admin.AdminQueryRepository;
import com.ft.forma.repository.admin.AdminQueryRepository.UserRow;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.subscription.SubscriptionAuditRepository;
import com.ft.forma.repository.subscription.SubscriptionRequestRepository;
import com.ft.forma.repository.subscription.SubscriptionTermRepository;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 3C-3D: subscription management APIs. Service-level tests with mocked repositories, the project's convention (no MockMvc in this
 * code base). What mocks cannot show (JPA filter predicates, the security filter chain, row locks) is in
 * docs/LOCAL_VERIFICATION_CHECKLIST_3C3D.md.
 */
class SubscriptionManagementTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final SubscriptionTermRepository terms = mock(SubscriptionTermRepository.class);
    private final SubscriptionAuditRepository audits = mock(SubscriptionAuditRepository.class);
    private final AdminQueryRepository queries = mock(AdminQueryRepository.class);
    private final PlanEntitlementService entitlements = mock(PlanEntitlementService.class);
    private final UserRepository users = mock(UserRepository.class);

    private final UUID me = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final UUID admin = UUID.randomUUID();

    private SubscriptionQueryService query;

    @BeforeEach
    void wire() {
        query = new SubscriptionQueryService(terms, audits, queries, LifecycleTestSupport.catalogue(), entitlements, CLOCK);
        when(entitlements.findEffective("PRO")).thenReturn(Optional.of(new PlanAiEntitlement("PRO", true, 400_000L, 300_000L, 100_000L,
                new BigDecimal("0.35"), FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.ENABLED, FeatureAccess.LIMITED)));
        when(entitlements.findEffective("FREE")).thenReturn(Optional.of(new PlanAiEntitlement("FREE", true, 60_000L, null, null,
                new BigDecimal("0.02"), FeatureAccess.LIMITED, FeatureAccess.DISABLED, FeatureAccess.DISABLED, FeatureAccess.LIMITED)));
    }

    private static UserRow row(UUID id, String plan, Instant expires) {
        return new UserRow(id, "ab12cd34", "Sam", "sam@example.com", "USER", plan, expires, NOW.minus(100, ChronoUnit.DAYS));
    }

    private static SubscriptionTerm term(UUID userId, Interval i, Status st, Instant start, Instant end) {
        return new SubscriptionTerm(userId, "PRO", i, st, Source.ADMIN, start, start, end, start,
                i == Interval.CUSTOM ? null : new BigDecimal("149.00"), i == Interval.CUSTOM ? null : "EGP", start);
    }

    private static ResponseStatusException status(int code, Runnable r) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, r::run);
        assertEquals(code, e.getStatusCode().value());
        return e;
    }

    // ---------------------------------------------- user: own subscription ----------------------------------------------

    @Test
    void userSeesTheirActiveSubscriptionWithTermExpiryAndEntitlements() {
        Instant end = NOW.plus(20, ChronoUnit.DAYS);
        when(queries.user(me)).thenReturn(Optional.of(row(me, "PRO", end)));
        SubscriptionTerm t = term(me, Interval.MONTHLY, Status.ACTIVE, NOW.minus(10, ChronoUnit.DAYS), end);
        when(terms.findFirstByUserIdAndStatus(me, Status.ACTIVE)).thenReturn(Optional.of(t));

        MySubscriptionView v = query.mine(me);

        assertEquals("PRO", v.plan());
        assertEquals("Pro", v.planName());
        assertEquals("ACTIVE", v.state());
        assertTrue(v.active());
        assertEquals(end, v.expiresAt());
        assertEquals("MONTHLY", v.term().billingInterval());
        assertEquals(end, v.term().periodEnd());
        assertEquals(new BigDecimal("149.00"), v.term().priceAmount());
        assertTrue(v.entitlements().enabled());
        assertEquals(400_000L, v.entitlements().monthlyTotalTokens());
        assertEquals("ENABLED", v.entitlements().features().coach());
        assertEquals("LIMITED", v.entitlements().features().foodImage());
    }

    @Test
    void anExpiredProIsShownAsFreeWithTheFreePlansEntitlements() {
        when(queries.user(me)).thenReturn(Optional.of(row(me, "PRO", NOW.minus(1, ChronoUnit.HOURS))));

        MySubscriptionView v = query.mine(me);

        assertEquals("FREE", v.plan());
        assertEquals("EXPIRED", v.state());
        assertFalse(v.active());
        assertNull(v.term());
        assertEquals(NOW.minus(1, ChronoUnit.HOURS), v.expiresAt());     // "expired on"
        assertEquals("FREE", v.entitlements().plan());
        assertEquals(60_000L, v.entitlements().monthlyTotalTokens());
        verify(entitlements, never()).findEffective("PRO");
    }

    @Test
    void aFreeUserHasNoSubscriptionState() {
        when(queries.user(me)).thenReturn(Optional.of(row(me, null, null)));
        MySubscriptionView v = query.mine(me);
        assertEquals("FREE", v.plan());
        assertEquals("NONE", v.state());
        assertNull(v.expiresAt());
        verify(terms, never()).findFirstByUserIdAndStatus(any(), any());
    }

    @Test
    void aPlanWithoutAnEntitlementRowGetsEverythingDenied() {
        when(entitlements.findEffective("FREE")).thenReturn(Optional.empty());
        when(queries.user(me)).thenReturn(Optional.of(row(me, null, null)));
        EntitlementsView e = query.myEntitlements(me);
        assertFalse(e.enabled());
        assertEquals(0, e.monthlyTotalTokens());
        assertEquals("DISABLED", e.features().coach());
    }

    @Test
    void entitlementsFollowTheEffectivePlanNotTheStoredOne() {
        when(queries.user(me)).thenReturn(Optional.of(row(me, "PRO", NOW.plus(5, ChronoUnit.DAYS))));
        assertEquals("PRO", query.myEntitlements(me).plan());
        when(queries.user(me)).thenReturn(Optional.of(row(me, "PRO", NOW.minus(5, ChronoUnit.DAYS))));
        assertEquals("FREE", query.myEntitlements(me).plan());
    }

    @Test
    void userHistoryIsPagedNewestFirstAndShowsAnEndedTermAsExpired() {
        SubscriptionTerm old = term(me, Interval.CUSTOM, Status.ACTIVE, NOW.minus(60, ChronoUnit.DAYS), NOW.minus(30, ChronoUnit.DAYS)); // sweep not run yet
        SubscriptionTerm canceled = term(me, Interval.MONTHLY, Status.CANCELED, NOW.minus(20, ChronoUnit.DAYS), NOW.plus(10, ChronoUnit.DAYS));
        when(terms.findByUserId(eq(me), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(canceled, old), PageRequest.of(0, 20), 2));

        PageOf<UserTermView> page = query.myHistory(me, null, null);

        assertEquals(2, page.totalItems());
        assertEquals("CANCELED", page.items().get(0).status());
        assertEquals("EXPIRED", page.items().get(1).status());
        ArgumentCaptor<Pageable> p = ArgumentCaptor.forClass(Pageable.class);
        verify(terms).findByUserId(eq(me), p.capture());
        assertEquals("createdAt: DESC", p.getValue().getSort().getOrderFor("createdAt").toString());
    }

    @Test
    void userHistoryPageSizeIsCapped() {
        status(400, () -> query.myHistory(me, 0, 51));
        status(400, () -> query.myHistory(me, -1, 10));
        verifyNoInteractions(terms);
    }

    // ---------------------------------------------- user: no access to another user ----------------------------------------------

    @Test
    void userQueriesAreAlwaysScopedToTheCallerOnly() {
        when(queries.user(me)).thenReturn(Optional.of(row(me, null, null)));
        when(terms.findByUserId(eq(me), any(Pageable.class))).thenReturn(Page.empty());

        query.mine(me);
        query.myEntitlements(me);
        query.myHistory(me, null, null);

        verify(queries, never()).user(other);
        verify(terms, never()).findByUserId(eq(other), any(Pageable.class));
        verify(terms, never()).findFirstByUserIdAndStatus(eq(other), any());
        verifyNoInteractions(audits);                                   // admin actor ids are never read for a user
    }

    @Test
    void theUserControllerCannotBeAimedAtAnotherUser() {
        RequestMapping base = SubscriptionController.class.getAnnotation(RequestMapping.class);
        assertEquals("/api/subscription", base.value()[0]);
        for (Method m : SubscriptionController.class.getDeclaredMethods()) {
            assertNotNull(m.getAnnotation(GetMapping.class), m.getName() + " must be read-only");
            for (Parameter p : m.getParameters()) {
                assertNotEquals(UUID.class, p.getType(), m.getName() + " must not accept a user id");
                assertNull(p.getAnnotation(PathVariable.class), m.getName());
                assertNull(p.getAnnotation(RequestBody.class), m.getName());
            }
        }
    }

    @Test
    void userViewsCarryNoAdminOrInternalFields() {
        for (Class<?> c : new Class<?>[]{MySubscriptionView.class, UserTermView.class, EntitlementsView.class, FeatureAccessView.class}) {
            for (var rc : c.getRecordComponents()) {
                String n = rc.getName().toLowerCase();
                assertFalse(n.contains("actor") || n.contains("note") || n.contains("userid") || n.contains("budget") || n.contains("email"),
                        c.getSimpleName() + "." + rc.getName());
            }
        }
    }

    // ---------------------------------------------- admin: list / filter / detail ----------------------------------------------

    @SuppressWarnings("unchecked")
    private Page<SubscriptionTerm> stubFindAll(List<SubscriptionTerm> rows) {
        Page<SubscriptionTerm> p = new PageImpl<>(rows, PageRequest.of(0, 20), rows.size());
        when(terms.findAll(any(Specification.class), any(Pageable.class))).thenReturn(p);
        return p;
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminListsSubscriptionsPagedWithTheirUsers() {
        SubscriptionTerm t = term(me, Interval.ANNUAL, Status.ACTIVE, NOW.minus(1, ChronoUnit.DAYS), NOW.plus(364, ChronoUnit.DAYS));
        stubFindAll(List.of(t));
        when(queries.users(any(java.util.Collection.class))).thenReturn(Map.of(me, row(me, "PRO", NOW.plus(364, ChronoUnit.DAYS))));

        PageOf<AdminSubscriptionView> page = query.adminList(null, null, null, null, null, null);

        assertEquals(1, page.totalItems());
        AdminSubscriptionView v = page.items().get(0);
        assertEquals(me.toString(), v.userId());
        assertEquals("sam@example.com", v.user().email());
        assertEquals("ANNUAL", v.billingInterval());
        assertEquals("ACTIVE", v.status());
        assertEquals("ADMIN", v.source());
    }

    @Test
    void adminFiltersAreValidated() {
        status(400, () -> query.adminList("BOGUS", null, null, null, null, null));
        status(400, () -> query.adminList(null, "PR O!", null, null, null, null));
        status(400, () -> query.adminList(null, null, null, "x".repeat(101), null, null));
        status(400, () -> query.adminList(null, null, null, null, 0, 101));
        verifyNoInteractions(terms);
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminSearchResolvesUsersFirstAndAnUnknownSearchIsAnEmptyPage() {
        when(queries.userIdsMatching("nobody", 500)).thenReturn(List.of());

        PageOf<AdminSubscriptionView> page = query.adminList("active", "pro", null, "  nobody ", null, null);

        assertEquals(0, page.totalItems());
        assertTrue(page.items().isEmpty());
        verify(terms, never()).findAll(any(Specification.class), any(Pageable.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminSearchByTextFiltersTheListThroughMatchingUsers() {
        when(queries.userIdsMatching("sam", 500)).thenReturn(List.of(me));
        stubFindAll(List.of(term(me, Interval.CUSTOM, Status.EXPIRED, NOW.minus(60, ChronoUnit.DAYS), NOW.minus(30, ChronoUnit.DAYS))));
        when(queries.users(any(java.util.Collection.class))).thenReturn(Map.of());

        PageOf<AdminSubscriptionView> page = query.adminList("expired", "PREMIUM", me, "sam", 0, 20);

        assertEquals(1, page.items().size());
        assertEquals("EXPIRED", page.items().get(0).status());
        assertEquals("FREE", page.items().get(0).user().plan());      // user row missing: safe fallback, no NPE
        verify(queries).userIdsMatching("sam", 500);
        verify(terms).findAll(any(Specification.class), any(Pageable.class));
    }

    @Test
    void adminDetailShowsTheTermAndItsAuditTrail() {
        UUID termId;
        SubscriptionTerm t = term(me, Interval.MONTHLY, Status.CANCELED, NOW.minus(5, ChronoUnit.DAYS), NOW.plus(25, ChronoUnit.DAYS));
        termId = t.getId();
        when(terms.findById(termId)).thenReturn(Optional.of(t));
        when(queries.user(me)).thenReturn(Optional.of(row(me, null, null)));
        SubscriptionAudit a = new SubscriptionAudit(me, admin, Action.DEACTIVATE, "PRO", NOW.plus(25, ChronoUnit.DAYS), "FREE", null,
                null, "refund", NOW, termId, "MONTHLY", new BigDecimal("149.00"), "EGP");
        ReflectionTestUtils.setField(a, "id", UUID.randomUUID()); // persisted audit rows always have a generated id
        when(audits.findByTermIdOrderByCreatedAtDesc(eq(termId), any(Pageable.class))).thenReturn(List.of(a));

        AdminSubscriptionDetail d = query.adminDetail(termId);

        assertEquals("CANCELED", d.subscription().status());
        assertEquals(1, d.audit().size());
        assertEquals(admin.toString(), d.audit().get(0).actorId());
        assertEquals("DEACTIVATE", d.audit().get(0).action());
        assertEquals(termId.toString(), d.audit().get(0).termId());
    }

    @Test
    void unknownSubscriptionOrUserIs404() {
        UUID id = UUID.randomUUID();
        when(terms.findById(id)).thenReturn(Optional.empty());
        when(queries.user(id)).thenReturn(Optional.empty());
        status(404, () -> query.adminDetail(id));
        status(404, () -> query.adminUserAudit(id, null, null));
        status(404, () -> query.mine(id));
    }

    @Test
    void adminUserAuditIsPagedMostRecentFirst() {
        when(queries.user(me)).thenReturn(Optional.of(row(me, null, null)));
        SubscriptionAudit a = new SubscriptionAudit(me, SubscriptionLifecycleService.SYSTEM_ACTOR, Action.EXPIRED, "PRO", NOW, "FREE", null,
                null, "Subscription period ended.", NOW);
        ReflectionTestUtils.setField(a, "id", UUID.randomUUID()); // persisted audit rows always have a generated id
        when(audits.findByUserId(eq(me), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(a), PageRequest.of(0, 20), 1));

        PageOf<AdminAuditView> page = query.adminUserAudit(me, null, null);

        assertEquals(1, page.totalItems());
        assertEquals("EXPIRED", page.items().get(0).action());
        assertNull(page.items().get(0).termId());                        // rows before 3C-3B carry no term
    }

    // ---------------------------------------------- authorization ----------------------------------------------

    @Test
    void adminControllersLiveUnderTheAdminOnlyPrefixAndTheBrowsingOneIsReadOnly() {
        for (Class<?> c : new Class<?>[]{AdminSubscriptionController.class, AdminUserController.class}) {
            assertTrue(c.getAnnotation(RequestMapping.class).value()[0].startsWith("/api/admin/"), c.getSimpleName());
        }
        for (Method m : AdminSubscriptionController.class.getDeclaredMethods()) {
            assertNotNull(m.getAnnotation(GetMapping.class), m.getName() + " must be a GET");
        }
    }

    @Test
    void securityConfigRestrictsTheAdminPrefixToTheAdminRoleAndEverythingElseToSignedInUsers() throws Exception {
        String src = Files.readString(Path.of("src/main/java/com/ft/forma/config/SecurityConfig.java"));
        assertTrue(src.contains("requestMatchers(\"/api/admin/**\").hasRole(\"ADMIN\")"));
        assertTrue(src.contains(".anyRequest().authenticated()"));
        assertFalse(src.contains("/api/subscription"), "the user subscription endpoints must not be opened up");
    }

    @Test
    void theUserSideNeverReceivesTheAdminServiceOrAdminDtos() throws Exception {
        String src = Files.readString(Path.of("src/main/java/com/ft/forma/controller/SubscriptionController.java"));
        assertFalse(src.contains("SubscriptionService") || src.contains("AdminSubscriptionView") || src.contains("AdminAuditView"));
    }

    // ---------------------------------------------- admin: activation / change / audit via the central service ----------------------------------------------

    private final User user = new User("ab12cd34", "Sam", "hash", "sam@example.com");

    private SubscriptionService adminService() {
        ReflectionTestUtils.setField(user, "id", me);
        when(users.lockById(me)).thenReturn(Optional.of(me));
        when(users.findById(me)).thenReturn(Optional.of(user));
        SubscriptionLifecycleService lifecycle = LifecycleTestSupport.lifecycle(users, audits, terms, NOW);
        return new SubscriptionService(users, mock(SubscriptionRequestRepository.class), lifecycle, queries, CLOCK);
    }

    @Test
    void adminActivatesAMonthlyTermThroughTheCentralService() {
        SubscriptionService svc = adminService();

        TermChangeView v = svc.activateTerm(admin, me, new PlanTermBody("pro", "monthly", "gift"));

        assertEquals("PRO", v.plan());
        assertEquals("MONTHLY", v.billingInterval());
        assertEquals(new BigDecimal("149.00"), v.priceAmount());       // catalogue snapshot, not a client value
        assertEquals(NOW, v.periodStart());
        assertTrue(v.periodEnd().isAfter(NOW));
        assertFalse(v.extended());
        assertTrue(user.hasStoredPro());
        assertEquals(v.periodEnd(), user.getSubscriptionExpiresAt());
        ArgumentCaptor<SubscriptionTerm> t = ArgumentCaptor.forClass(SubscriptionTerm.class);
        verify(terms).save(t.capture());
        assertEquals(Source.ADMIN, t.getValue().getSource());
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits).save(a.capture());
        assertEquals(admin, a.getValue().getActorId());                // the responsible administrator
        assertEquals(me, a.getValue().getUserId());                    // the affected user
        assertEquals(t.getValue().getId(), a.getValue().getTermId());  // the affected subscription
        assertEquals(Action.ACTIVATE, a.getValue().getAction());       // the operation
        assertEquals(NOW, a.getValue().getCreatedAt());                // the timestamp
        assertEquals("gift", a.getValue().getNote());
    }

    @Test
    void activateTermRefusesCustomUnknownIntervalsInactivePlansAndWritesNothing() {
        SubscriptionService svc = adminService();

        status(400, () -> svc.activateTerm(admin, me, new PlanTermBody("PRO", "CUSTOM", null)));
        status(400, () -> svc.activateTerm(admin, me, new PlanTermBody("PRO", "weekly", null)));
        status(400, () -> svc.activateTerm(admin, me, new PlanTermBody("MAX", "MONTHLY", null)));      // inactive plan
        status(400, () -> svc.activateTerm(admin, me, new PlanTermBody("FREE", "MONTHLY", null)));      // not a paid term
        status(404, () -> svc.activateTerm(admin, UUID.randomUUID(), new PlanTermBody("PRO", "MONTHLY", null)));

        verify(terms, never()).save(any());
        verify(audits, never()).save(any());
        assertFalse(user.hasStoredPro());
    }

    @Test
    void changePlanKeepsTheOldTermAndAuditsTheAdmin() {
        SubscriptionService svc = adminService();
        Instant end = NOW.plus(10, ChronoUnit.DAYS);
        SubscriptionTerm monthly = term(me, Interval.MONTHLY, Status.ACTIVE, NOW.minus(20, ChronoUnit.DAYS), end);
        user.grantPro(end);
        when(terms.findFirstByUserIdAndStatus(me, Status.ACTIVE)).thenReturn(Optional.of(monthly));

        TermChangeView v = svc.changePlan(admin, me, new PlanTermBody("PRO", "ANNUAL", null));

        assertEquals("ANNUAL", v.billingInterval());
        assertTrue(v.replacedPrevious());
        assertEquals(Status.CANCELED, monthly.getStatus());            // history preserved, not deleted
        assertEquals(end, monthly.getCurrentPeriodEnd());
        verify(terms, never()).delete(any(SubscriptionTerm.class));
        verify(terms, never()).deleteById(any());
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits).save(a.capture());
        assertEquals(Action.PLAN_CHANGED, a.getValue().getAction());
        assertEquals(admin, a.getValue().getActorId());
        assertEquals(me, a.getValue().getUserId());
        assertEquals("ANNUAL", a.getValue().getBillingInterval());
        assertEquals(new BigDecimal("1490.00"), a.getValue().getPriceAmount());
    }

    @Test
    void changePlanToTheSamePlanAndIntervalIs409AndChangesNothing() {
        SubscriptionService svc = adminService();
        Instant end = NOW.plus(10, ChronoUnit.DAYS);
        SubscriptionTerm monthly = term(me, Interval.MONTHLY, Status.ACTIVE, NOW.minus(20, ChronoUnit.DAYS), end);
        user.grantPro(end);
        when(terms.findFirstByUserIdAndStatus(me, Status.ACTIVE)).thenReturn(Optional.of(monthly));

        status(409, () -> svc.changePlan(admin, me, new PlanTermBody("PRO", "MONTHLY", null)));

        assertEquals(Status.ACTIVE, monthly.getStatus());
        verify(audits, never()).save(any());
    }

    @Test
    void changePlanWithoutAnActiveSubscriptionIs409() {
        SubscriptionService svc = adminService();
        status(409, () -> svc.changePlan(admin, me, new PlanTermBody("PRO", "ANNUAL", null)));
        verify(audits, never()).save(any());
    }

    @Test
    void adminRevocationEndsTheTermKeepsItAndIsAudited() {
        SubscriptionService svc = adminService();
        Instant end = NOW.plus(10, ChronoUnit.DAYS);
        SubscriptionTerm t = term(me, Interval.MONTHLY, Status.ACTIVE, NOW.minus(20, ChronoUnit.DAYS), end);
        user.grantPro(end);
        when(terms.findFirstByUserIdAndStatus(me, Status.ACTIVE)).thenReturn(Optional.of(t));

        svc.changeSubscription(admin, me, new SubscriptionChangeBody("DEACTIVATE", null, null, "refund"));

        assertEquals(Status.CANCELED, t.getStatus());
        assertNotNull(t.getCanceledAt());
        assertFalse(user.hasStoredPro());
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits).save(a.capture());
        assertEquals(Action.DEACTIVATE, a.getValue().getAction());
        assertEquals(admin, a.getValue().getActorId());
        assertEquals(t.getId(), a.getValue().getTermId());
        assertEquals("refund", a.getValue().getNote());
        assertEquals(end, a.getValue().getPreviousExpiresAt());
    }

    @Test
    void adminExtendIsAuditedWithPreviousAndNewEnd() {
        SubscriptionService svc = adminService();
        Instant end = NOW.plus(10, ChronoUnit.DAYS);
        SubscriptionTerm t = term(me, Interval.CUSTOM, Status.ACTIVE, NOW.minus(20, ChronoUnit.DAYS), end);
        user.grantPro(end);
        when(terms.findFirstByUserIdAndStatus(me, Status.ACTIVE)).thenReturn(Optional.of(t));

        svc.changeSubscription(admin, me, new SubscriptionChangeBody("EXTEND", null, 30, null));

        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits).save(a.capture());
        assertEquals(Action.EXTEND, a.getValue().getAction());
        assertEquals(admin, a.getValue().getActorId());
        assertEquals(end, a.getValue().getPreviousExpiresAt());
        assertEquals(end.plus(30, ChronoUnit.DAYS), a.getValue().getNewExpiresAt());
        assertEquals(t.getId(), a.getValue().getTermId());
        assertEquals(Status.ACTIVE, t.getStatus());                    // same term, history intact
    }

    @Test
    void auditRowsCarryNoSensitiveFields() {
        for (var rc : AdminAuditView.class.getRecordComponents()) {
            String n = rc.getName().toLowerCase();
            assertFalse(n.contains("email") || n.contains("password") || n.contains("token") || n.contains("code"), rc.getName());
        }
    }

    // ---------------------------------------------- request validation ----------------------------------------------

    @Test
    void planTermBodyIsValidated() {
        Validator v = Validation.buildDefaultValidatorFactory().getValidator();
        assertTrue(v.validate(new PlanTermBody("PRO", "monthly", null)).isEmpty());
        assertTrue(v.validate(new PlanTermBody("PRO", "ANNUAL", "ok")).isEmpty());
        assertFalse(v.validate(new PlanTermBody("", "MONTHLY", null)).isEmpty());
        assertFalse(v.validate(new PlanTermBody("PRO", null, null)).isEmpty());
        assertFalse(v.validate(new PlanTermBody("PRO", "CUSTOM", null)).isEmpty());
        assertFalse(v.validate(new PlanTermBody("PRO", "MONTHLY", "x".repeat(501))).isEmpty());
        assertFalse(v.validate(new PlanTermBody("P".repeat(17), "MONTHLY", null)).isEmpty());
    }

    @Test
    void theAdminTermBodyCarriesNoUserIdPriceOrDates() {
        List<String> names = Arrays.stream(PlanTermBody.class.getRecordComponents()).map(c -> c.getName()).toList();
        assertEquals(List.of("planCode", "billingInterval", "note"), names);
    }
}
