package com.ft.forma.service;

import com.ft.forma.dto.SubscriptionDtos.*;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.subscription.SubscriptionAudit;
import com.ft.forma.entity.subscription.SubscriptionRequest;
import com.ft.forma.entity.subscription.SubscriptionRequestStatus;
import com.ft.forma.repository.admin.AdminQueryRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.subscription.SubscriptionAuditRepository;
import com.ft.forma.repository.subscription.SubscriptionRequestRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Subscription lifecycle rules with mocked repositories (row locks / SQL are local-checklist items). */
class SubscriptionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

    private final UserRepository users = mock(UserRepository.class);
    private final SubscriptionRequestRepository requests = mock(SubscriptionRequestRepository.class);
    private final SubscriptionAuditRepository audits = mock(SubscriptionAuditRepository.class);
    private final AdminQueryRepository queries = mock(AdminQueryRepository.class);
    private final SubscriptionLifecycleService lifecycle = LifecycleTestSupport.lifecycle(users, audits, NOW);
    private final SubscriptionService service = new SubscriptionService(users, requests, lifecycle, queries,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID admin = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();

    private User user(UUID id) {
        User u = new User("ab12cd34", "Sam", "hash", "sam@example.com");
        ReflectionTestUtils.setField(u, "id", id);
        return u;
    }

    private SubscriptionRequest pendingFor(UUID userId) {
        SubscriptionRequest r = new SubscriptionRequest(userId, "please", NOW.minusSeconds(60));
        ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
        return r;
    }

    private void lockWorks(UUID id) {
        when(users.lockById(id)).thenReturn(Optional.of(id));
    }

    private static ResponseStatusException status(int code, Runnable r) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, r::run);
        assertEquals(code, e.getStatusCode().value());
        return e;
    }

    // ---- user side ----

    @Test
    void secondPendingRequestIsRefused() {
        lockWorks(owner);
        when(requests.existsByUserIdAndStatus(owner, SubscriptionRequestStatus.PENDING)).thenReturn(true);
        status(409, () -> service.submit(owner, "again"));
        verify(requests, never()).saveAndFlush(any());
    }

    @Test
    void submitOwnsTheRequestAndAlwaysAsksForPremium() {
        lockWorks(owner);
        when(requests.existsByUserIdAndStatus(owner, SubscriptionRequestStatus.PENDING)).thenReturn(false);
        when(requests.saveAndFlush(any())).thenAnswer(inv -> {
            SubscriptionRequest r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
            return r;
        });
        MyRequestView v = service.submit(owner, "  I train daily  ");
        assertEquals("PENDING", v.status());
        assertEquals("PRO", v.requestedPlan());
        assertEquals("I train daily", v.message());
        ArgumentCaptor<SubscriptionRequest> c = ArgumentCaptor.forClass(SubscriptionRequest.class);
        verify(requests).saveAndFlush(c.capture());
        assertEquals(owner, c.getValue().getUserId());
    }

    @Test
    void anotherUsersRequestIsNotFoundOnReadAndCancel() {
        SubscriptionRequest r = pendingFor(owner);
        UUID stranger = UUID.randomUUID();
        when(requests.findByIdAndUserId(r.getId(), stranger)).thenReturn(Optional.empty());
        when(requests.findByIdForUpdate(r.getId())).thenReturn(Optional.of(r));
        status(404, () -> service.getMine(stranger, r.getId()));
        status(404, () -> service.cancelMine(stranger, r.getId()));
        assertTrue(r.isPending());
    }

    @Test
    void ownerCanCancelPendingOnlyOnce() {
        SubscriptionRequest r = pendingFor(owner);
        when(requests.findByIdForUpdate(r.getId())).thenReturn(Optional.of(r));
        when(requests.save(r)).thenReturn(r);
        assertEquals("CANCELLED", service.cancelMine(owner, r.getId()).status());
        status(409, () -> service.cancelMine(owner, r.getId()));
    }

    // ---- admin approval ----

    @Test
    void approveGrantsPremiumAuditsAndCannotRepeat() {
        SubscriptionRequest r = pendingFor(owner);
        User u = user(owner);
        when(requests.findByIdForUpdate(r.getId())).thenReturn(Optional.of(r));
        lockWorks(owner);
        when(users.findById(owner)).thenReturn(Optional.of(u));

        AdminRequestView v = service.approve(admin, r.getId(), new ApproveBody(null, 30, "paid offline"));

        Instant expected = NOW.plus(30, ChronoUnit.DAYS);
        assertEquals("APPROVED", v.status());
        assertEquals(UserPlan.PRO, u.getEffectivePlan());
        assertEquals(expected, u.getSubscriptionExpiresAt());
        assertEquals(expected, r.getGrantedUntil());
        assertEquals(admin, r.getReviewedBy());
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits).save(a.capture());
        assertEquals(SubscriptionAudit.Action.REQUEST_APPROVED, a.getValue().getAction());
        assertEquals("FREE", a.getValue().getPreviousPlan());
        assertEquals(admin, a.getValue().getActorId());
        assertEquals(r.getId(), a.getValue().getRequestId());

        // second approval / rejection of the same request: 409, nothing else written
        status(409, () -> service.approve(admin, r.getId(), new ApproveBody(null, 30, null)));
        status(409, () -> service.reject(admin, r.getId(), new RejectBody("no")));
        verify(audits, times(1)).save(any());
    }

    @Test
    void adminCannotDecideTheirOwnRequest() {
        SubscriptionRequest r = pendingFor(admin);
        when(requests.findByIdForUpdate(r.getId())).thenReturn(Optional.of(r));
        status(403, () -> service.approve(admin, r.getId(), new ApproveBody(null, 30, null)));
        status(403, () -> service.reject(admin, r.getId(), new RejectBody(null)));
        assertTrue(r.isPending());
    }

    @Test
    void rejectDoesNotTouchThePlan() {
        SubscriptionRequest r = pendingFor(owner);
        when(requests.findByIdForUpdate(r.getId())).thenReturn(Optional.of(r));
        when(queries.user(owner)).thenReturn(Optional.empty());
        assertEquals("REJECTED", service.reject(admin, r.getId(), new RejectBody("not now")).status());
        verifyNoInteractions(audits);
        verify(users, never()).save(any());
    }

    // ---- expiry rules ----

    @Test
    void expiryMustBeInTheFutureAndExactlyOneFormIsRequired() {
        User u = user(owner);
        status(400, () -> service.extendedExpiry(u, NOW.minusSeconds(1), null, NOW));
        status(400, () -> service.extendedExpiry(u, NOW.plus(5, ChronoUnit.DAYS), 5, NOW));
        status(400, () -> service.extendedExpiry(u, null, null, NOW));
        status(400, () -> service.extendedExpiry(u, NOW.plus(4000, ChronoUnit.DAYS), null, NOW));
    }

    @Test
    void durationStacksOnActivePremiumButStartsFromNowWhenExpired() {
        User active = user(owner);
        active.grantPro(NOW.plus(10, ChronoUnit.DAYS));
        assertEquals(NOW.plus(40, ChronoUnit.DAYS), service.extendedExpiry(active, null, 30, NOW));

        User expired = user(UUID.randomUUID());
        expired.grantPro(NOW.minus(10, ChronoUnit.DAYS));
        assertEquals(UserPlan.FREE, expired.getEffectivePlan());
        assertEquals(NOW.plus(30, ChronoUnit.DAYS), service.extendedExpiry(expired, null, 30, NOW));
    }

    @Test
    void extensionNeverShortensAnActiveSubscription() {
        User active = user(owner);
        active.grantPro(NOW.plus(60, ChronoUnit.DAYS));
        status(409, () -> service.extendedExpiry(active, NOW.plus(20, ChronoUnit.DAYS), null, NOW));
        User unlimited = user(UUID.randomUUID());
        unlimited.grantPro(null);
        status(409, () -> service.extendedExpiry(unlimited, null, 30, NOW));
    }

    // ---- direct changes ----

    @Test
    void activateExtendDeactivateAreAuditedAndDeactivateReturnsToFree() {
        User u = user(owner);
        lockWorks(owner);
        when(users.findById(owner)).thenReturn(Optional.of(u));

        service.changeSubscription(admin, owner, new SubscriptionChangeBody("activate", null, 30, "gift"));
        assertEquals(UserPlan.PRO, u.getEffectivePlan());
        service.changeSubscription(admin, owner, new SubscriptionChangeBody("EXTEND", null, 10, null));
        assertEquals(NOW.plus(40, ChronoUnit.DAYS), u.getSubscriptionExpiresAt());
        service.changeSubscription(admin, owner, new SubscriptionChangeBody("DEACTIVATE", null, null, "refund"));
        assertEquals(UserPlan.FREE, u.getEffectivePlan());
        assertNull(u.getSubscriptionExpiresAt());
        verify(audits, times(3)).save(any());

        status(409, () -> service.changeSubscription(admin, owner, new SubscriptionChangeBody("DEACTIVATE", null, null, null)));
        status(409, () -> service.changeSubscription(admin, owner, new SubscriptionChangeBody("EXTEND", null, 5, null)));
    }

    /** 3C-1: a row still saying PREMIUM (code deployed before migration 013) must behave exactly like PRO. */
    @Test
    void legacyPremiumRowIsTreatedAsProAndManualExtendKeepsExpiryAndAudit() {
        User u = user(owner);
        Instant expiry = NOW.plus(20, ChronoUnit.DAYS);
        ReflectionTestUtils.setField(u, "subscriptionPlan", "PREMIUM");
        ReflectionTestUtils.setField(u, "subscriptionExpiresAt", expiry);
        lockWorks(owner);
        when(users.findById(owner)).thenReturn(Optional.of(u));
        assertEquals(UserPlan.PRO, u.getEffectivePlan());

        service.changeSubscription(admin, owner, new SubscriptionChangeBody("EXTEND", null, 10, null));

        assertEquals(expiry.plus(10, ChronoUnit.DAYS), u.getSubscriptionExpiresAt());
        assertEquals("PRO", ReflectionTestUtils.getField(u, "subscriptionPlan"));
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits).save(a.capture());
        assertEquals("PRO", a.getValue().getPreviousPlan());
        assertEquals(expiry, a.getValue().getPreviousExpiresAt());
        assertEquals("PRO", a.getValue().getNewPlan());
    }

    @Test
    void unknownUserIs404() {
        when(users.lockById(any())).thenReturn(Optional.empty());
        status(404, () -> service.changeSubscription(admin, UUID.randomUUID(), new SubscriptionChangeBody("ACTIVATE", null, 5, null)));
    }

    @Test
    void stateRuleMatchesEffectivePlan() {
        assertEquals("NONE", SubscriptionService.stateOf(null, null, NOW));
        assertEquals("ACTIVE", SubscriptionService.stateOf("PRO", null, NOW));
        assertEquals("ACTIVE", SubscriptionService.stateOf("premium", NOW.plusSeconds(1), NOW));
        assertEquals("EXPIRED", SubscriptionService.stateOf("PRO", NOW, NOW));
    }
}
