package com.ft.forma.service;

import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.entity.subscription.SubscriptionAudit;
import com.ft.forma.entity.subscription.SubscriptionAudit.Action;
import com.ft.forma.entity.subscription.SubscriptionTerm;
import com.ft.forma.entity.subscription.SubscriptionTerm.Interval;
import com.ft.forma.entity.subscription.SubscriptionTerm.Source;
import com.ft.forma.entity.subscription.SubscriptionTerm.Status;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.subscription.SubscriptionAuditRepository;
import com.ft.forma.repository.subscription.SubscriptionTermRepository;
import com.ft.forma.service.SubscriptionActivationService.ActivationRequest;
import com.ft.forma.service.SubscriptionActivationService.ActivationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Focused unit tests for {@link SubscriptionActivationService} (Milestone 3C-3B1).
 */
class SubscriptionActivationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    private UserRepository users;
    private PlanCatalogueService catalogue;
    private SubscriptionTermService termService;
    private SubscriptionTermRepository terms;
    private SubscriptionAuditRepository audits;
    private SubscriptionActivationService service;

    private UUID userId;
    private UUID adminId;
    private User user;

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        catalogue = mock(PlanCatalogueService.class);
        terms = mock(SubscriptionTermRepository.class);
        audits = mock(SubscriptionAuditRepository.class);
        termService = new SubscriptionTermService(catalogue, ZoneOffset.UTC, Clock.fixed(NOW, ZoneOffset.UTC));
        service = new SubscriptionActivationService(users, catalogue, termService, terms, audits,
                Clock.fixed(NOW, ZoneOffset.UTC));

        userId = UUID.randomUUID();
        adminId = UUID.randomUUID();
        user = new User("ab12cd34", "Sam", "hash", "sam@example.com");
        ReflectionTestUtils.setField(user, "id", userId);

        when(users.lockById(userId)).thenReturn(Optional.of(userId));
        when(users.findById(userId)).thenReturn(Optional.of(user));
        when(users.save(any(User.class))).thenAnswer(inv -> (User) inv.getArguments()[0]);
        when(terms.findFirstByUserIdAndStatus(userId, Status.ACTIVE)).thenReturn(Optional.empty());
        when(terms.saveAndFlush(any(SubscriptionTerm.class))).thenAnswer(inv -> (SubscriptionTerm) inv.getArguments()[0]);
        when(audits.save(any(SubscriptionAudit.class))).thenAnswer(inv -> (SubscriptionAudit) inv.getArguments()[0]);

        when(catalogue.find("PRO")).thenReturn(Optional.of(
                new PlanDefinition("PRO", "Forma Pro", null, true, true, true, 20, "EGP",
                        new BigDecimal("149.00"), new BigDecimal("1490.00"))));
        when(catalogue.find("FREE")).thenReturn(Optional.of(
                new PlanDefinition("FREE", "Forma Free", null, true, true, false, 10, "EGP",
                        BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2))));
        when(catalogue.find("MAX")).thenReturn(Optional.of(
                new PlanDefinition("MAX", "Forma Max", null, false, false, false, 30, "EGP", null, null)));
    }

    @Test
    void successfulMonthlyProActivation() {
        ActivationResult result = service.activateSubscription(
                new ActivationRequest(userId, "PRO", Interval.MONTHLY, Source.PURCHASE));

        SubscriptionTerm term = result.term();
        assertEquals(userId, term.getUserId());
        assertEquals(PlanCodes.PRO, term.getPlanCode());
        assertEquals(Interval.MONTHLY, term.getBillingInterval());
        assertEquals(Status.ACTIVE, term.getStatus());
        assertEquals(Source.PURCHASE, term.getSource());
        assertEquals(NOW, term.getStartedAt());
        assertEquals(Instant.parse("2027-01-14T10:00:00Z"), term.getCurrentPeriodEnd());
        assertEquals(new BigDecimal("149.00"), term.getPriceAmount());
        assertEquals("EGP", term.getPriceCurrency());

        assertTrue(user.hasStoredPro());
        assertEquals(UserPlan.PRO, user.getEffectivePlan());
        assertEquals(Instant.parse("2027-01-14T10:00:00Z"), user.getSubscriptionExpiresAt());
        assertEquals(Instant.parse("2027-01-14T10:00:00Z"), result.effectiveExpiresAt());
        verify(users).save(user);
    }

    @Test
    void successfulAnnualProActivation() {
        ActivationResult result = service.activateSubscription(
                new ActivationRequest(userId, "PRO", Interval.ANNUAL, Source.ADMIN, null, null, adminId, null, "Annual grant"));

        SubscriptionTerm term = result.term();
        assertEquals(Interval.ANNUAL, term.getBillingInterval());
        assertEquals(Source.ADMIN, term.getSource());
        assertEquals(Instant.parse("2027-12-14T10:00:00Z"), term.getCurrentPeriodEnd());
        assertEquals(new BigDecimal("1490.00"), term.getPriceAmount());
        assertEquals("EGP", term.getPriceCurrency());
        assertEquals(Instant.parse("2027-12-14T10:00:00Z"), user.getSubscriptionExpiresAt());
    }

    @Test
    void calendarValidityDatesHandleMonthEndAndLeapYear() {
        Instant jan31 = Instant.parse("2027-01-31T08:00:00Z");
        ActivationResult monthEnd = service.activateSubscription(
                new ActivationRequest(userId, "PRO", Interval.MONTHLY, Source.PURCHASE, jan31, null, userId, null, null));
        assertEquals(Instant.parse("2027-02-28T08:00:00Z"), monthEnd.term().getCurrentPeriodEnd());

        // Reset user/mock state for leap-year annual check
        User leapUser = new User("cd34ef56", "Leap", "hash", "leap@example.com");
        UUID leapUserId = UUID.randomUUID();
        ReflectionTestUtils.setField(leapUser, "id", leapUserId);
        when(users.lockById(leapUserId)).thenReturn(Optional.of(leapUserId));
        when(users.findById(leapUserId)).thenReturn(Optional.of(leapUser));
        when(terms.findFirstByUserIdAndStatus(leapUserId, Status.ACTIVE)).thenReturn(Optional.empty());

        Instant feb29 = Instant.parse("2024-02-29T09:00:00Z");
        ActivationResult leapAnnual = service.activateSubscription(
                new ActivationRequest(leapUserId, "PRO", Interval.ANNUAL, Source.PURCHASE, feb29, null, leapUserId, null, null));
        assertEquals(Instant.parse("2025-02-28T09:00:00Z"), leapAnnual.term().getCurrentPeriodEnd());
    }

    @Test
    void invalidPlanIsRejected() {
        when(catalogue.find("UNKNOWN")).thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.activateSubscription(new ActivationRequest(userId, "UNKNOWN", Interval.MONTHLY, Source.PURCHASE)));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(terms, never()).saveAndFlush(any());
        verify(users, never()).save(any());
        verify(audits, never()).save(any());
    }

    @Test
    void inactivePlanIsRejected() {
        when(catalogue.find("PRO")).thenReturn(Optional.of(
                new PlanDefinition("PRO", "Forma Pro", null, false, false, false, 20, "EGP",
                        new BigDecimal("149.00"), new BigDecimal("1490.00"))));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.activateSubscription(new ActivationRequest(userId, "PRO", Interval.MONTHLY, Source.ADMIN)));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(terms, never()).saveAndFlush(any());
        verify(users, never()).save(any());
        verify(audits, never()).save(any());
    }

    @Test
    void maxActivationIsRejectedWhileInactiveAndAdminRoleDoesNotGrantPlan() throws Exception {
        ReflectionTestUtils.setField(user, "role", UserRole.ADMIN);
        assertEquals(UserRole.ADMIN, user.getRole());
        assertEquals(UserPlan.FREE, user.getEffectivePlan());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.activateSubscription(new ActivationRequest(userId, "MAX", Interval.MONTHLY, Source.ADMIN)));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertEquals(UserPlan.FREE, user.getEffectivePlan());
        verify(terms, never()).saveAndFlush(any());
        verify(audits, never()).save(any());
    }

    @Test
    void priceSnapshotIsPreservedAcrossCatalogueUpdates() {
        ActivationResult first = service.activateSubscription(
                new ActivationRequest(userId, "PRO", Interval.MONTHLY, Source.PURCHASE));
        assertEquals(new BigDecimal("149.00"), first.term().getPriceAmount());

        // Catalogue price increases later; the already-created term keeps its snapshot.
        when(catalogue.find("PRO")).thenReturn(Optional.of(
                new PlanDefinition("PRO", "Forma Pro", null, true, true, true, 20, "EGP",
                        new BigDecimal("199.00"), new BigDecimal("1990.00"))));
        assertEquals(new BigDecimal("149.00"), first.term().getPriceAmount());
        assertEquals("EGP", first.term().getPriceCurrency());
    }

    @Test
    void atomicAuditRecordCapturesPreviousAndNewState() {
        Instant oldExpired = Instant.parse("2026-11-01T00:00:00Z");
        user.grantPro(oldExpired);

        ActivationResult result = service.activateSubscription(
                new ActivationRequest(userId, "PRO", Interval.MONTHLY, Source.ADMIN, null, null, adminId, null, "  Re-activated  "));

        SubscriptionAudit audit = result.audit();
        assertEquals(userId, audit.getUserId());
        assertEquals(adminId, audit.getActorId());
        assertEquals(Action.ACTIVATE, audit.getAction());
        assertEquals(PlanCodes.PRO, audit.getPreviousPlan());
        assertEquals(oldExpired, audit.getPreviousExpiresAt());
        assertEquals(PlanCodes.PRO, audit.getNewPlan());
        assertEquals(Instant.parse("2027-01-14T10:00:00Z"), audit.getNewExpiresAt());
        assertEquals("Re-activated", audit.getNote());
        assertEquals(NOW, audit.getCreatedAt());
        verify(audits).save(any(SubscriptionAudit.class));
    }

    @Test
    void failedActivationRollsBackTransactionAndDoesNotLeavePartialState() throws Exception {
        Method m = SubscriptionActivationService.class.getMethod("activateSubscription", ActivationRequest.class);
        assertTrue(m.isAnnotationPresent(Transactional.class), "activateSubscription must be @Transactional");

        // Simulate failure when writing audit after term + user save
        when(audits.save(any(SubscriptionAudit.class))).thenThrow(new RuntimeException("audit db failure"));

        // Wire a Spring ProxyFactory with TransactionInterceptor to verify rollback occurs on exception
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        TransactionStatus txStatus = new SimpleTransactionStatus();
        when(txManager.getTransaction(any(TransactionDefinition.class))).thenReturn(txStatus);

        var proxyFactory = new org.springframework.aop.framework.ProxyFactory(service);
        proxyFactory.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(
                txManager, new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        SubscriptionActivationService proxied = (SubscriptionActivationService) proxyFactory.getProxy();

        assertThrows(RuntimeException.class, () ->
                proxied.activateSubscription(new ActivationRequest(userId, "PRO", Interval.MONTHLY, Source.PURCHASE)));

        verify(txManager).rollback(txStatus);
        verify(txManager, never()).commit(any());
    }

    @Test
    void conflictingActiveOrConcurrentActivationIsRejectedWithUserLockFirst() {
        // Case 1: Existing active term blocks activation with 409 CONFLICT
        SubscriptionTerm existingActive = termService.newTerm(userId, "PRO", Interval.MONTHLY, Source.PURCHASE, NOW);
        when(terms.findFirstByUserIdAndStatus(userId, Status.ACTIVE)).thenReturn(Optional.of(existingActive));

        ResponseStatusException conflictEx = assertThrows(ResponseStatusException.class, () ->
                service.activateSubscription(new ActivationRequest(userId, "PRO", Interval.ANNUAL, Source.PURCHASE)));
        assertEquals(HttpStatus.CONFLICT, conflictEx.getStatusCode());

        InOrder order = inOrder(users, terms);
        order.verify(users).lockById(userId);
        order.verify(users).findById(userId);
        order.verify(terms).findFirstByUserIdAndStatus(userId, Status.ACTIVE);
        verify(terms, never()).saveAndFlush(any());
        verify(audits, never()).save(any());

        // Case 2: Concurrent race hitting DB unique index uk_subterm_one_active maps to 409 CONFLICT without updating user/audit
        when(terms.findFirstByUserIdAndStatus(userId, Status.ACTIVE)).thenReturn(Optional.empty());
        when(terms.saveAndFlush(any(SubscriptionTerm.class))).thenThrow(new DataIntegrityViolationException("uk_subterm_one_active"));

        ResponseStatusException raceEx = assertThrows(ResponseStatusException.class, () ->
                service.activateSubscription(new ActivationRequest(userId, "PRO", Interval.MONTHLY, Source.PURCHASE)));
        assertEquals(HttpStatus.CONFLICT, raceEx.getStatusCode());
        verify(users, never()).save(any());
        verify(audits, never()).save(any());
    }
}
