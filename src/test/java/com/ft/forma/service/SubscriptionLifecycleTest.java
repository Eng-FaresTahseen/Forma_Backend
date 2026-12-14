package com.ft.forma.service;

import com.ft.forma.dto.SubscriptionDtos.ApproveBody;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.entity.subscription.SubscriptionAudit;
import com.ft.forma.entity.subscription.SubscriptionAudit.Action;
import com.ft.forma.entity.subscription.SubscriptionRequest;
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
import com.ft.forma.service.SubscriptionLifecycleService.ChangeCommand;
import com.ft.forma.service.SubscriptionLifecycleService.ExtensionCommand;
import com.ft.forma.service.SubscriptionLifecycleService.Outcome;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 3C-3B: central lifecycle service with mocked repositories. Row locks, rollback and the unique index are DB behaviour (local checklist). */
class SubscriptionLifecycleTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final UUID ADMIN = UUID.randomUUID();

    private final UserRepository users = mock(UserRepository.class);
    private final SubscriptionAuditRepository audits = mock(SubscriptionAuditRepository.class);
    private final SubscriptionTermRepository terms = mock(SubscriptionTermRepository.class);
    private final UUID uid = UUID.randomUUID();
    private final User user = new User("ab12cd34", "Sam", "hash", "sam@example.com");

    { ReflectionTestUtils.setField(user, "id", uid); }

    private SubscriptionLifecycleService svc(Instant now) {
        when(users.lockById(uid)).thenReturn(Optional.of(uid));
        when(users.findById(uid)).thenReturn(Optional.of(user));
        return LifecycleTestSupport.lifecycle(users, audits, terms, now);
    }

    private ActivationCommand cmd(String plan, Interval i, Source s, Instant start, Instant end, Action a) {
        return new ActivationCommand(uid, plan, i, s, start, end, ADMIN, a, null, "note");
    }

    private static ResponseStatusException status(int code, Runnable r) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, r::run);
        assertEquals(code, e.getStatusCode().value());
        return e;
    }

    private SubscriptionAudit savedAudit() {
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits).save(a.capture());
        return a.getValue();
    }

    /** An already active term (as the lifecycle would have written it) mirrored on the user row. */
    private SubscriptionTerm activeTerm(Interval i, Instant start, Instant now) {
        SubscriptionTermService ts = new SubscriptionTermService(LifecycleTestSupport.catalogue(), ZoneOffset.UTC, Clock.fixed(now, ZoneOffset.UTC));
        SubscriptionTerm t = ts.newTerm(uid, "PRO", i, Source.ADMIN, start);
        when(terms.findFirstByUserIdAndStatus(uid, Status.ACTIVE)).thenReturn(Optional.of(t));
        user.grantPro(t.getCurrentPeriodEnd());
        return t;
    }

    // 1, 2, 13
    @Test
    void monthlyAndAnnualActivationSnapshotPriceAndWriteTermUserAndAuditTogether() {
        Outcome m = svc(NOW).activate(cmd("PRO", Interval.MONTHLY, Source.ADMIN, null, null, Action.ACTIVATE));
        assertEquals(Instant.parse("2027-01-14T10:00:00Z"), m.periodEnd());
        assertEquals(new BigDecimal("149.00"), m.priceAmount());
        assertEquals("EGP", m.priceCurrency());
        assertEquals(m.periodEnd(), user.getSubscriptionExpiresAt());
        assertTrue(user.hasStoredPro());
        SubscriptionAudit a = savedAudit();
        assertEquals(m.termId(), a.getTermId());
        assertEquals("MONTHLY", a.getBillingInterval());
        assertEquals(new BigDecimal("149.00"), a.getPriceAmount());
        assertEquals(ADMIN, a.getActorId());
        assertEquals("FREE", a.getPreviousPlan());
        verify(terms).save(any(SubscriptionTerm.class));

        User u2 = new User("cd34ef56", "Lee", "hash", "lee@example.com");
        UUID id2 = UUID.randomUUID();
        ReflectionTestUtils.setField(u2, "id", id2);
        when(users.lockById(id2)).thenReturn(Optional.of(id2));
        when(users.findById(id2)).thenReturn(Optional.of(u2));
        Outcome y = svc(NOW).activate(new ActivationCommand(id2, "PRO", Interval.ANNUAL, Source.ADMIN, null, null, ADMIN, Action.ACTIVATE, null, null));
        assertEquals(Instant.parse("2027-12-14T10:00:00Z"), y.periodEnd());
        assertEquals(new BigDecimal("1490.00"), y.priceAmount());
    }

    // 3, 4
    @Test
    void calendarArithmeticHandlesMonthEndLeapYearAndAnchorDrift() {
        Instant now = Instant.parse("2026-02-10T00:00:00Z");
        Outcome m = svc(now).activate(cmd("PRO", Interval.MONTHLY, Source.ADMIN, Instant.parse("2026-01-31T10:00:00Z"), null, Action.ACTIVATE));
        assertEquals(Instant.parse("2026-02-28T10:00:00Z"), m.periodEnd());

        Instant leapNow = Instant.parse("2024-06-01T00:00:00Z");
        Outcome y = svc(leapNow).activate(cmd("PRO", Interval.ANNUAL, Source.ADMIN, Instant.parse("2024-02-29T10:00:00Z"), null, Action.ACTIVATE));
        assertEquals(Instant.parse("2025-02-28T10:00:00Z"), y.periodEnd());

        // extension by one period stays anchored to 31 Jan: 28 Feb -> 31 Mar (not 28 Mar)
        SubscriptionTerm t = new SubscriptionTermService(LifecycleTestSupport.catalogue(), ZoneOffset.UTC,
                Clock.fixed(now, ZoneOffset.UTC)).newTerm(uid, "PRO", Interval.MONTHLY, Source.ADMIN, Instant.parse("2026-01-31T10:00:00Z"));
        assertEquals(Instant.parse("2026-03-31T10:00:00Z"),
                new SubscriptionTermService(LifecycleTestSupport.catalogue(), ZoneOffset.UTC, Clock.fixed(now, ZoneOffset.UTC)).nextPeriodEnd(t));
    }

    // 5, 6
    @Test
    void unknownInactiveMaxAndFreePlansAndBadSourcesAreRefusedWithoutAnyWrite() {
        SubscriptionLifecycleService s = svc(NOW);
        status(400, () -> s.activate(cmd("NOPE", Interval.MONTHLY, Source.ADMIN, null, null, Action.ACTIVATE)));
        status(400, () -> s.activate(cmd("MAX", Interval.MONTHLY, Source.ADMIN, null, null, Action.ACTIVATE)));
        status(400, () -> s.activate(cmd("FREE", Interval.MONTHLY, Source.ADMIN, null, null, Action.ACTIVATE)));
        status(400, () -> s.activate(cmd("PRO", Interval.MONTHLY, Source.PURCHASE, null, null, Action.ACTIVATE)));   // no payments yet
        status(400, () -> s.activate(cmd("PRO", Interval.MONTHLY, Source.ADMIN, NOW.plusSeconds(60), null, Action.ACTIVATE)));
        status(400, () -> s.activate(cmd("PRO", Interval.CUSTOM, Source.ADMIN, null, null, Action.ACTIVATE)));
        status(400, () -> s.changePlan(new ChangeCommand(uid, "MAX", Interval.MONTHLY, ADMIN, null)));
        verify(users, never()).save(any());
        verify(audits, never()).save(any());
        verify(terms, never()).save(any());
        assertFalse(user.hasStoredPro());
    }

    // 7
    @Test
    void adminApprovalGoesThroughTheCentralService() {
        SubscriptionLifecycleService central = mock(SubscriptionLifecycleService.class);
        SubscriptionRequestRepository requests = mock(SubscriptionRequestRepository.class);
        SubscriptionService service = new SubscriptionService(users, requests, central, mock(AdminQueryRepository.class), Clock.fixed(NOW, ZoneOffset.UTC));
        UUID owner = uid;
        SubscriptionRequest r = new SubscriptionRequest(owner, "please", NOW.minusSeconds(60));
        ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
        when(requests.findByIdForUpdate(r.getId())).thenReturn(Optional.of(r));
        when(users.lockById(owner)).thenReturn(Optional.of(owner));
        when(users.findById(owner)).thenReturn(Optional.of(user));

        service.approve(ADMIN, r.getId(), new ApproveBody(null, 30, "ok"));

        ArgumentCaptor<ActivationCommand> c = ArgumentCaptor.forClass(ActivationCommand.class);
        verify(central).grantOrExtend(c.capture());
        assertEquals("PRO", c.getValue().planCode());
        assertEquals(Source.REQUEST_APPROVAL, c.getValue().source());
        assertEquals(Action.REQUEST_APPROVED, c.getValue().auditAction());
        assertEquals(NOW.plus(30, java.time.temporal.ChronoUnit.DAYS), c.getValue().customEnd());
        assertEquals(ADMIN, c.getValue().actorId());
    }

    // 8 (9 = RedemptionCodeServiceTest.replayBySecondUserFailsAndLeavesTheirPlanUntouched, unchanged)
    @Test
    void redemptionGrantGoesThroughTheCentralServiceWithoutTheCodeInAnyField() {
        SubscriptionLifecycleService central = mock(SubscriptionLifecycleService.class);
        SubscriptionService service = new SubscriptionService(users, mock(SubscriptionRequestRepository.class), central,
                mock(AdminQueryRepository.class), Clock.fixed(NOW, ZoneOffset.UTC));
        when(users.lockById(uid)).thenReturn(Optional.of(uid));
        when(users.findById(uid)).thenReturn(Optional.of(user));
        UUID codeId = UUID.randomUUID();

        SubscriptionService.CodeGrant g = service.grantFromCode(uid, 30, codeId, NOW);

        ArgumentCaptor<ActivationCommand> c = ArgumentCaptor.forClass(ActivationCommand.class);
        verify(central).grantOrExtend(c.capture());
        assertEquals(Source.REDEMPTION, c.getValue().source());
        assertEquals(Action.CODE_REDEEMED, c.getValue().auditAction());
        assertEquals(uid, c.getValue().actorId());
        assertEquals("Redemption code " + codeId, c.getValue().note());     // the id only, never the code
        assertEquals(NOW.plus(30, java.time.temporal.ChronoUnit.DAYS), g.expiresAt());
    }

    // 10
    @Test
    void extensionMovesOnlyTheEndKeepsSnapshotAndHistoryAndAudits() {
        SubscriptionLifecycleService s = svc(NOW);
        SubscriptionTerm t = activeTerm(Interval.MONTHLY, NOW, NOW);
        Instant oldEnd = t.getCurrentPeriodEnd();
        Outcome o = s.extend(new ExtensionCommand(uid, null, ADMIN, Action.EXTEND, null, "more"));
        assertTrue(o.extended());
        assertEquals(Instant.parse("2027-02-14T10:00:00Z"), o.periodEnd());
        assertEquals(t.getId(), o.termId());
        assertEquals(new BigDecimal("149.00"), t.getPriceAmount());
        assertEquals(NOW, t.getCurrentPeriodStart());
        assertEquals(o.periodEnd(), user.getSubscriptionExpiresAt());
        SubscriptionAudit a = savedAudit();
        assertEquals(Action.EXTEND, a.getAction());
        assertEquals(oldEnd, a.getPreviousExpiresAt());
        assertEquals(o.periodEnd(), a.getNewExpiresAt());
        status(409, () -> s.extend(new ExtensionCommand(uid, oldEnd, ADMIN, Action.EXTEND, null, null)));   // never shortens
    }

    // 11, 12
    @Test
    void planChangeKeepsTheOldTermInHistoryAndEndsItBeforeInsertingTheNewOne() {
        SubscriptionLifecycleService s = svc(NOW);
        SubscriptionTerm old = activeTerm(Interval.MONTHLY, NOW.minusSeconds(86400), NOW);
        Instant oldEnd = old.getCurrentPeriodEnd();

        status(409, () -> s.changePlan(new ChangeCommand(uid, "PRO", Interval.MONTHLY, ADMIN, null)));
        Outcome o = s.changePlan(new ChangeCommand(uid, "PRO", Interval.ANNUAL, ADMIN, "upgrade"));

        assertEquals(Status.CANCELED, old.getStatus());
        assertNotNull(old.getCanceledAt());
        assertEquals(oldEnd, old.getCurrentPeriodEnd());                       // not rewritten
        assertTrue(o.replacedPrevious());
        assertEquals(Interval.ANNUAL, o.interval());
        assertEquals(new BigDecimal("1490.00"), o.priceAmount());
        assertEquals(Action.PLAN_CHANGED, savedAudit().getAction());
        InOrder in = inOrder(users, terms);
        in.verify(users).lockById(uid);                                        // lock first
        in.verify(terms).saveAndFlush(old);                                    // old term closed and flushed
        in.verify(terms).save(any(SubscriptionTerm.class));                    // then the new ACTIVE row
        status(400, () -> s.changePlan(new ChangeCommand(uid, "FREE", Interval.MONTHLY, ADMIN, null)));
    }

    // 14
    @Test
    void aFailingAuditWriteStopsTheOperationBeforeAnyTermOrUserWrite() {
        SubscriptionLifecycleService s = svc(NOW);
        when(audits.save(any())).thenThrow(new IllegalStateException("db down"));
        assertThrows(IllegalStateException.class, () -> s.activate(cmd("PRO", Interval.MONTHLY, Source.ADMIN, null, null, Action.ACTIVATE)));
        verify(terms, never()).save(any());
        verify(users, never()).save(any());
        assertFalse(user.hasStoredPro());
        // the real rollback needs the caller's transaction: every public write method is MANDATORY
        Arrays.stream(SubscriptionLifecycleService.class.getDeclaredMethods())
                .filter(m -> java.lang.reflect.Modifier.isPublic(m.getModifiers()))
                .forEach(m -> {
                    Transactional t = m.getAnnotation(Transactional.class);
                    assertNotNull(t, m.getName());
                    assertEquals(Propagation.MANDATORY, t.propagation(), m.getName());
                });
    }

    @Test
    void deactivateEndsTheTermAndReturnsToFree() {
        SubscriptionLifecycleService s = svc(NOW);
        SubscriptionTerm t = activeTerm(Interval.ANNUAL, NOW, NOW);
        s.deactivate(uid, ADMIN, null);
        assertEquals(Status.CANCELED, t.getStatus());
        assertFalse(user.hasStoredPro());
        assertEquals(Action.DEACTIVATE, savedAudit().getAction());
    }

    // 15
    @Test
    void adminRoleIsIndependentOfThePlan() {
        ReflectionTestUtils.setField(user, "role", UserRole.ADMIN);
        SubscriptionLifecycleService s = svc(NOW);
        assertFalse(user.hasStoredPro());                                      // ADMIN grants nothing
        s.activate(cmd("PRO", Interval.MONTHLY, Source.ADMIN, null, null, Action.ACTIVATE));
        assertEquals(UserRole.ADMIN, user.getRole());                          // a plan never changes the role
        assertTrue(user.hasStoredPro());
        s.deactivate(uid, ADMIN, null);
        assertEquals(UserRole.ADMIN, user.getRole());
        assertFalse(user.hasStoredPro());
        assertFalse(Arrays.stream(SubscriptionLifecycleService.class.getDeclaredMethods()).anyMatch(m -> m.toString().contains("UserRole")));
    }
}
