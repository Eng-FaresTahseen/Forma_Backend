package com.ft.forma.service;

import com.ft.forma.dto.SubscriptionDtos.SubscriptionChangeBody;
import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.subscription.SubscriptionAudit;
import com.ft.forma.entity.subscription.SubscriptionAudit.Action;
import com.ft.forma.entity.subscription.SubscriptionTerm;
import com.ft.forma.entity.subscription.SubscriptionTerm.Interval;
import com.ft.forma.entity.subscription.SubscriptionTerm.Source;
import com.ft.forma.entity.subscription.SubscriptionTerm.Status;
import com.ft.forma.repository.admin.AdminQueryRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.subscription.SubscriptionAuditRepository;
import com.ft.forma.repository.subscription.SubscriptionRequestRepository;
import com.ft.forma.repository.subscription.SubscriptionTermRepository;
import com.ft.forma.service.SubscriptionLifecycleService.ActivationCommand;
import com.ft.forma.service.SubscriptionLifecycleService.Outcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 3C-3C: expiry sweep, renewal through the existing activation flow, and the duplicate-renewal guard. Mocked repositories with a
 * tiny in-memory "current ACTIVE term", so state really changes between calls. Row locks and the unique index are DB behaviour
 * (see docs/LOCAL_VERIFICATION_CHECKLIST_3C3C.md). Note: {@code User.getEffectivePlan()} reads the real clock, so entitlement
 * assertions are only made for states that are expired whatever today's date is.
 */
class SubscriptionExpirationTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final UUID ADMIN = UUID.randomUUID();

    private final UserRepository users = mock(UserRepository.class);
    private final SubscriptionAuditRepository audits = mock(SubscriptionAuditRepository.class);
    private final SubscriptionTermRepository terms = mock(SubscriptionTermRepository.class);
    private final UUID uid = UUID.randomUUID();
    private final User user = new User("ab12cd34", "Sam", "hash", "sam@example.com");
    private final AtomicReference<SubscriptionTerm> current = new AtomicReference<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void wire() {
        ReflectionTestUtils.setField(user, "id", uid);
        when(users.lockById(uid)).thenReturn(Optional.of(uid));
        when(users.findById(uid)).thenReturn(Optional.of(user));
        when(terms.findFirstByUserIdAndStatus(eq(uid), eq(Status.ACTIVE)))
                .thenAnswer(i -> Optional.ofNullable(current.get()).filter(t -> t.getStatus() == Status.ACTIVE));
        when(terms.save(any(SubscriptionTerm.class))).thenAnswer(i -> {
            SubscriptionTerm t = i.getArgument(0);
            current.set(t);
            return t;
        });
        when(terms.saveAndFlush(any(SubscriptionTerm.class))).thenAnswer(i -> i.getArgument(0));
    }

    private SubscriptionLifecycleService svc(Instant now) {
        return LifecycleTestSupport.lifecycle(users, audits, terms, now);
    }

    /** A user with an ACTIVE custom Pro term ending at {@code end} (user row in step). */
    private SubscriptionTerm givenPro(Instant end) {
        Instant start = end.minus(30, ChronoUnit.DAYS);
        SubscriptionTerm t = new SubscriptionTerm(uid, PlanCodes.PRO, Interval.CUSTOM, Status.ACTIVE, Source.ADMIN, start, start, end, start, null, null, start);
        current.set(t);
        user.grantPro(end);
        return t;
    }

    private static ResponseStatusException status(int code, Runnable r) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, r::run);
        assertEquals(code, e.getStatusCode().value());
        return e;
    }

    private ActivationCommand grant(Source source, Instant end, Action action) {
        return new ActivationCommand(uid, PlanCodes.PRO, Interval.CUSTOM, source, NOW, end, ADMIN, action, null, "renew");
    }

    // ---------------------------------------------- expiration ----------------------------------------------

    @Test
    void subscriptionExpiresNormally() {
        SubscriptionTerm t = givenPro(NOW.minus(1, ChronoUnit.HOURS));

        assertTrue(svc(NOW).expireIfDue(uid));

        assertEquals(Status.EXPIRED, t.getStatus());
        assertEquals(NOW.minus(1, ChronoUnit.HOURS), t.getCurrentPeriodEnd());   // history keeps the recorded end
        assertFalse(user.hasStoredPro());
        assertNull(user.getSubscriptionExpiresAt());
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits, times(1)).save(a.capture());
        assertEquals(Action.EXPIRED, a.getValue().getAction());
        assertEquals(SubscriptionLifecycleService.SYSTEM_ACTOR, a.getValue().getActorId());
        assertEquals(PlanCodes.PRO, a.getValue().getPreviousPlan());
        assertEquals(PlanCodes.FREE, a.getValue().getNewPlan());
        assertEquals(t.getId(), a.getValue().getTermId());
        assertEquals(NOW, a.getValue().getCreatedAt());
    }

    @Test
    void subscriptionNotYetExpiredIsUntouched() {
        Instant end = NOW.plus(1, ChronoUnit.HOURS);
        SubscriptionTerm t = givenPro(end);

        assertFalse(svc(NOW).expireIfDue(uid));

        assertEquals(Status.ACTIVE, t.getStatus());
        assertTrue(user.hasStoredPro());
        assertEquals(end, user.getSubscriptionExpiresAt());
        verify(audits, never()).save(any());
        verify(terms, never()).saveAndFlush(any());
        verify(users, never()).save(any());
    }

    @Test
    void repeatedProcessingHasNoDuplicateEffects() {
        SubscriptionTerm t = givenPro(NOW.minus(1, ChronoUnit.MINUTES));
        SubscriptionLifecycleService s = svc(NOW);

        assertTrue(s.expireIfDue(uid));
        assertFalse(s.expireIfDue(uid));
        assertFalse(s.expireIfDue(uid));

        assertEquals(Status.EXPIRED, t.getStatus());
        verify(audits, times(1)).save(any());                // one audit row only
        verify(terms, times(1)).saveAndFlush(any());
        verify(terms, never()).save(any());                  // no new term (no FREE term, no duplicate record) is ever created
    }

    @Test
    void expiryIsDecidedAtTheExactInstantInUtc() {
        Instant end = Instant.parse("2027-01-01T00:00:00Z");
        SubscriptionTerm t = givenPro(end);

        assertFalse(svc(Instant.parse("2026-12-31T23:59:59.999999999Z")).expireIfDue(uid), "one nanosecond before the end");
        assertEquals(Status.ACTIVE, t.getStatus());
        assertTrue(svc(end).expireIfDue(uid), "exactly at the end the subscription is over");
        assertEquals(Status.EXPIRED, t.getStatus());
    }

    @Test
    void anEndGivenInAnotherOffsetIsTheSameUtcInstant() {
        Instant end = OffsetDateTime.parse("2027-01-01T02:00:00+02:00").toInstant();   // = 2027-01-01T00:00:00Z
        assertEquals(Instant.parse("2027-01-01T00:00:00Z"), end);
        SubscriptionTerm t = givenPro(end);

        assertFalse(svc(OffsetDateTime.parse("2027-01-01T01:59:59+02:00").toInstant()).expireIfDue(uid));
        assertTrue(svc(OffsetDateTime.parse("2027-01-01T02:00:00+02:00").toInstant()).expireIfDue(uid));
        assertEquals(Status.EXPIRED, t.getStatus());
    }

    @Test
    void afterExpiryTheUserHasNoPaidEntitlement() {
        givenPro(NOW.minus(1, ChronoUnit.DAYS));

        svc(NOW).expireIfDue(uid);

        assertEquals(UserPlan.FREE, user.getEffectivePlan());
        assertFalse(user.hasStoredPro());
    }

    @Test
    void anEndedTermClearsAUserRowThatStillSaysPro() {
        // 3C-3E1 (fail closed): the term ended but the user row still has a FUTURE Pro expiry. The ended term is the user's only
        // ACTIVE term (one per user), so nothing else backs that Pro: the row is cleared with it and paid access ends immediately.
        SubscriptionTerm t = givenPro(NOW.minus(1, ChronoUnit.HOURS));
        Instant later = NOW.plus(10, ChronoUnit.DAYS);
        user.grantPro(later);

        assertTrue(svc(NOW).expireIfDue(uid));

        assertEquals(Status.EXPIRED, t.getStatus());
        assertFalse(user.hasStoredPro());
        assertNull(user.getSubscriptionExpiresAt());
        assertEquals(UserPlan.FREE, user.getEffectivePlan());
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits, times(1)).save(a.capture());
        assertEquals(Action.EXPIRED, a.getValue().getAction());
        assertEquals(PlanCodes.PRO, a.getValue().getPreviousPlan());
        assertEquals(NOW.minus(1, ChronoUnit.HOURS), a.getValue().getPreviousExpiresAt());
        assertEquals(PlanCodes.FREE, a.getValue().getNewPlan());
        assertNull(a.getValue().getNewExpiresAt());
        assertEquals(t.getId(), a.getValue().getTermId());
        verify(users, times(1)).save(user);
    }

    @Test
    void anExpiredStoredProWithoutAnyTermIsCleared() {
        user.grantPro(NOW.minus(1, ChronoUnit.HOURS));      // user row only, no term (pre-018 style data)

        assertTrue(svc(NOW).expireIfDue(uid));

        assertFalse(user.hasStoredPro());
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits).save(a.capture());
        assertNull(a.getValue().getTermId());
        verify(terms, never()).saveAndFlush(any());
        verify(terms, never()).save(any());
    }

    @Test
    void aTermWithoutAnEndNeverExpires() {
        SubscriptionTerm t = new SubscriptionTerm(uid, PlanCodes.PRO, Interval.CUSTOM, Status.ACTIVE, Source.LEGACY, NOW, NOW, null, NOW, null, null, NOW);
        current.set(t);
        user.grantPro(null);

        assertFalse(svc(NOW.plus(3650, ChronoUnit.DAYS)).expireIfDue(uid));
        assertEquals(Status.ACTIVE, t.getStatus());
        assertTrue(user.hasStoredPro());
    }

    @Test
    void anEndedUserRowExpiresItsStillActiveTerm() {
        // 3C-3E1: the user row ended but its term still says ACTIVE with a future end. Both go to FREE together, once, with one audit row.
        SubscriptionTerm t = givenPro(NOW.plus(5, ChronoUnit.DAYS));
        user.grantPro(NOW.minus(1, ChronoUnit.HOURS));

        assertTrue(svc(NOW).expireIfDue(uid));

        assertEquals(Status.EXPIRED, t.getStatus());
        assertEquals(NOW.plus(5, ChronoUnit.DAYS), t.getCurrentPeriodEnd());     // history keeps the recorded end
        assertFalse(user.hasStoredPro());
        assertNull(user.getSubscriptionExpiresAt());
        assertEquals(UserPlan.FREE, user.getEffectivePlan());
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits, times(1)).save(a.capture());
        assertEquals(Action.EXPIRED, a.getValue().getAction());
        assertEquals(SubscriptionLifecycleService.SYSTEM_ACTOR, a.getValue().getActorId());
        assertEquals(NOW.minus(1, ChronoUnit.HOURS), a.getValue().getPreviousExpiresAt());
        assertEquals(PlanCodes.FREE, a.getValue().getNewPlan());
        assertEquals(t.getId(), a.getValue().getTermId());
        verify(terms, times(1)).saveAndFlush(t);
        verify(users, times(1)).save(user);
    }

    @Test
    void reconcilingAnEndedUserRowIsIdempotent() {
        SubscriptionTerm t = givenPro(NOW.plus(5, ChronoUnit.DAYS));
        user.grantPro(NOW.minus(1, ChronoUnit.HOURS));
        SubscriptionLifecycleService s = svc(NOW);

        assertTrue(s.expireIfDue(uid));
        assertFalse(s.expireIfDue(uid));
        assertFalse(s.expireIfDue(uid));

        assertEquals(Status.EXPIRED, t.getStatus());
        verify(audits, times(1)).save(any());                // no duplicate expiration audit
        verify(terms, times(1)).saveAndFlush(any());
        verify(users, times(1)).save(any());
        verify(terms, never()).save(any());                  // no FREE term is ever created
    }

    @Test
    void reconcilingAnEndedTermIsIdempotent() {
        SubscriptionTerm t = givenPro(NOW.minus(1, ChronoUnit.HOURS));
        user.grantPro(NOW.plus(10, ChronoUnit.DAYS));
        SubscriptionLifecycleService s = svc(NOW);

        assertTrue(s.expireIfDue(uid));
        assertFalse(s.expireIfDue(uid));
        assertFalse(s.expireIfDue(uid));

        assertEquals(Status.EXPIRED, t.getStatus());
        verify(audits, times(1)).save(any());
        verify(terms, times(1)).saveAndFlush(any());
        verify(users, times(1)).save(any());
        verify(terms, never()).save(any());
    }

    @Test
    void neitherInconsistencyLeavesPaidAccess() {
        givenPro(NOW.plus(5, ChronoUnit.DAYS));               // (a) row ended, term still active
        user.grantPro(NOW.minus(1, ChronoUnit.HOURS));
        svc(NOW).expireIfDue(uid);
        assertEquals(UserPlan.FREE, user.getEffectivePlan());
        assertFalse(user.hasStoredPro());

        givenPro(NOW.minus(1, ChronoUnit.HOURS));             // (b) term ended, row still Pro with a future expiry
        user.grantPro(NOW.plus(10, ChronoUnit.DAYS));
        svc(NOW).expireIfDue(uid);
        assertEquals(UserPlan.FREE, user.getEffectivePlan());
        assertFalse(user.hasStoredPro());
    }

    @Test
    void aValidUserRowWithoutADueTermIsNotDowngraded() {
        user.grantPro(NOW.plus(10, ChronoUnit.DAYS));          // no ACTIVE term at all (pre-018 style data), nothing due

        assertFalse(svc(NOW).expireIfDue(uid));

        assertTrue(user.hasStoredPro());
        assertEquals(NOW.plus(10, ChronoUnit.DAYS), user.getSubscriptionExpiresAt());
        verify(audits, never()).save(any());
        verify(users, never()).save(any());
    }

    @Test
    void candidateQueriesAreOrderedEarliestFirst() throws Exception {
        String u = UserRepository.class.getMethod("findIdsWithExpiredStoredPro", Instant.class, org.springframework.data.domain.Pageable.class)
                .getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
        assertTrue(u.contains("order by u.subscriptionExpiresAt asc"));
        String t = SubscriptionTermRepository.class.getMethod("findUserIdsWithDueTerm", Status.class, Instant.class, org.springframework.data.domain.Pageable.class)
                .getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
        assertTrue(t.contains("order by min(t.currentPeriodEnd) asc"));
    }

    @Test
    void anUnknownUserIsANoOp() {
        UUID ghost = UUID.randomUUID();
        when(users.lockById(ghost)).thenReturn(Optional.empty());
        assertFalse(svc(NOW).expireIfDue(ghost));
        verifyNoInteractions(audits);
    }

    @Test
    void expiryRunsInsideTheCallersTransaction() throws Exception {
        Transactional tx = SubscriptionLifecycleService.class.getMethod("expireIfDue", UUID.class).getAnnotation(Transactional.class);
        assertNotNull(tx);
        assertEquals(Propagation.MANDATORY, tx.propagation());
    }

    // ---------------------------------------------- renewal ----------------------------------------------

    @Test
    void renewalBeforeExpiryExtendsTheSameTermWithoutAGap() {
        Instant end = NOW.plus(2, ChronoUnit.DAYS);
        SubscriptionTerm t = givenPro(end);
        Instant newEnd = NOW.plus(32, ChronoUnit.DAYS);

        Outcome o = svc(NOW).grantOrExtend(grant(Source.REQUEST_APPROVAL, newEnd, Action.REQUEST_APPROVED));

        assertTrue(o.extended());
        assertEquals(t.getId(), o.termId());
        assertEquals(newEnd, t.getCurrentPeriodEnd());
        assertEquals(Status.ACTIVE, t.getStatus());
        assertEquals(newEnd, user.getSubscriptionExpiresAt());
        assertFalse(svc(NOW.plus(3, ChronoUnit.DAYS)).expireIfDue(uid), "the old end no longer expires the renewed subscription");
    }

    @Test
    void renewalAfterExpiryStartsANewTermAndKeepsTheOldOne() {
        SubscriptionTerm old = givenPro(NOW.minus(2, ChronoUnit.DAYS));
        assertTrue(svc(NOW).expireIfDue(uid));
        Instant newEnd = NOW.plus(30, ChronoUnit.DAYS);

        Outcome o = svc(NOW).grantOrExtend(grant(Source.ADMIN, newEnd, Action.ACTIVATE));

        assertFalse(o.extended());
        assertNotEquals(old.getId(), o.termId());
        assertEquals(Status.EXPIRED, old.getStatus());                       // history kept
        assertEquals(NOW.minus(2, ChronoUnit.DAYS), old.getCurrentPeriodEnd());
        SubscriptionTerm renewed = current.get();
        assertEquals(Status.ACTIVE, renewed.getStatus());
        assertEquals(NOW, renewed.getCurrentPeriodStart());                  // starts now: no back-dating, no free gap
        assertEquals(newEnd, renewed.getCurrentPeriodEnd());
        assertTrue(user.hasStoredPro());
        assertEquals(newEnd, user.getSubscriptionExpiresAt());
        assertFalse(svc(NOW).expireIfDue(uid), "the renewed subscription is not expired by the sweep");
    }

    @Test
    void renewalAfterEndButBeforeTheSweepClosesTheStaleTermOnce() {
        SubscriptionTerm old = givenPro(NOW.minus(1, ChronoUnit.HOURS));      // ended, sweep has not run yet

        svc(NOW).grantOrExtend(grant(Source.ADMIN, NOW.plus(30, ChronoUnit.DAYS), Action.ACTIVATE));

        assertEquals(Status.EXPIRED, old.getStatus());
        assertEquals(Status.ACTIVE, current.get().getStatus());
        assertNotSame(old, current.get());
        assertFalse(svc(NOW).expireIfDue(uid));
    }

    @Test
    void theSweepNeverRenewsOrExtendsAnything() {
        SubscriptionTerm t = givenPro(NOW.minus(1, ChronoUnit.HOURS));
        Instant end = t.getCurrentPeriodEnd();

        svc(NOW).expireIfDue(uid);

        assertEquals(end, t.getCurrentPeriodEnd());
        verify(terms, never()).save(any());
        assertFalse(user.hasStoredPro());
    }

    @Test
    void renewalCannotBePresentedAsAPaymentOrBackfill() {
        givenPro(NOW.minus(1, ChronoUnit.HOURS));
        svc(NOW).expireIfDue(uid);
        Instant end = NOW.plus(30, ChronoUnit.DAYS);

        status(400, () -> svc(NOW).grantOrExtend(grant(Source.PURCHASE, end, Action.ACTIVATE)));   // no payment exists
        status(400, () -> svc(NOW).grantOrExtend(grant(Source.LEGACY, end, Action.ACTIVATE)));
        status(400, () -> svc(NOW).grantOrExtend(new ActivationCommand(uid, "MAX", Interval.CUSTOM, Source.ADMIN, NOW, end, ADMIN, Action.ACTIVATE, null, null)));
        assertFalse(user.hasStoredPro());
        assertEquals(UserPlan.FREE, user.getEffectivePlan());
    }

    @Test
    void anExpiredSubscriptionCannotBeExtendedOnlyReactivated() {
        givenPro(NOW.minus(1, ChronoUnit.HOURS));
        svc(NOW).expireIfDue(uid);

        status(409, () -> svc(NOW).extend(new SubscriptionLifecycleService.ExtensionCommand(
                uid, NOW.plus(30, ChronoUnit.DAYS), ADMIN, Action.EXTEND, null, null)));
        assertFalse(user.hasStoredPro());
    }

    // ---------------------------------------------- duplicate renewal guard (admin EXTEND) ----------------------------------------------

    private SubscriptionService adminService() {
        return new SubscriptionService(users, mock(SubscriptionRequestRepository.class), svc(NOW), mock(AdminQueryRepository.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void aRepeatedExtendWithTheSameExpectedExpiryIsRefused() {
        Instant end = NOW.plus(2, ChronoUnit.DAYS);
        givenPro(end);
        SubscriptionService admin = adminService();
        SubscriptionChangeBody body = new SubscriptionChangeBody("EXTEND", null, 30, "renew", end);

        admin.changeSubscription(ADMIN, uid, body);
        Instant afterFirst = user.getSubscriptionExpiresAt();
        assertEquals(end.plus(30, ChronoUnit.DAYS), afterFirst);

        status(409, () -> admin.changeSubscription(ADMIN, uid, body));      // double click / retry / second admin
        assertEquals(afterFirst, user.getSubscriptionExpiresAt());
        verify(audits, times(1)).save(any());
    }

    @Test
    void aStaleExpectedExpiryIsRefusedAndNothingChanges() {
        Instant end = NOW.plus(2, ChronoUnit.DAYS);
        givenPro(end);

        status(409, () -> adminService().changeSubscription(ADMIN, uid,
                new SubscriptionChangeBody("EXTEND", null, 30, null, end.minus(1, ChronoUnit.DAYS))));

        assertEquals(end, user.getSubscriptionExpiresAt());
        verifyNoInteractions(audits);
    }

    @Test
    void expectedExpiryToleratesSubMillisecondDifferences() {
        Instant end = NOW.plus(2, ChronoUnit.DAYS).plusNanos(123_456);       // database / JSON precision differs
        givenPro(end);

        assertDoesNotThrow(() -> adminService().changeSubscription(ADMIN, uid,
                new SubscriptionChangeBody("EXTEND", null, 30, null, end.truncatedTo(ChronoUnit.MILLIS))));
        assertEquals(end.plus(30, ChronoUnit.DAYS), user.getSubscriptionExpiresAt());
    }

    @Test
    void extendWithoutTheGuardKeepsTheOriginalContract() {
        Instant end = NOW.plus(2, ChronoUnit.DAYS);
        givenPro(end);

        adminService().changeSubscription(ADMIN, uid, new SubscriptionChangeBody("EXTEND", null, 10, null));

        assertEquals(end.plus(10, ChronoUnit.DAYS), user.getSubscriptionExpiresAt());
    }

    // ---------------------------------------------- the scheduled job ----------------------------------------------

    private final SubscriptionExpirationService expService = mock(SubscriptionExpirationService.class);

    @Test
    void jobProcessesEveryDueUserAndOnlyThose() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        when(expService.findDueUserIds(any(), anyInt())).thenReturn(Set.of(a, b));
        when(expService.expireUser(a)).thenReturn(true);
        when(expService.expireUser(b)).thenReturn(false);       // already handled by another instance

        int changed = new SubscriptionExpirationJob(expService, true, 100, 10).runOnce(NOW);

        assertEquals(1, changed);
        verify(expService, times(1)).expireUser(a);
        verify(expService, times(1)).expireUser(b);             // each user tried once per run, even if candidates repeat
    }

    @Test
    void oneFailingUserDoesNotStopTheOthers() {
        UUID bad = UUID.randomUUID(), good = UUID.randomUUID();
        when(expService.findDueUserIds(any(), anyInt())).thenReturn(new java.util.LinkedHashSet<>(List.of(bad, good)));
        when(expService.expireUser(bad)).thenThrow(new IllegalStateException("boom"));
        when(expService.expireUser(good)).thenReturn(true);

        assertEquals(1, new SubscriptionExpirationJob(expService, true, 100, 10).runOnce(NOW));
        verify(expService, times(1)).expireUser(bad);
    }

    @Test
    void aSecondRunFindsNothingToDo() {
        UUID a = UUID.randomUUID();
        when(expService.findDueUserIds(any(), anyInt())).thenReturn(Set.of(a)).thenReturn(Set.of());
        when(expService.expireUser(a)).thenReturn(true);
        SubscriptionExpirationJob job = new SubscriptionExpirationJob(expService, true, 100, 10);

        assertEquals(1, job.runOnce(NOW));
        assertEquals(0, job.runOnce(NOW));
    }

    @Test
    void disabledJobDoesNothing() {
        new SubscriptionExpirationJob(expService, false, 100, 10).scheduled();
        verifyNoInteractions(expService);
    }

    @Test
    void jobSurvivesAFailingLookup() {
        when(expService.findDueUserIds(any(), anyInt())).thenThrow(new IllegalStateException("db down"));
        assertDoesNotThrow(() -> new SubscriptionExpirationJob(expService, true, 100, 10).scheduled());
    }
}
