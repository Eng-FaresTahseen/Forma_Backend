package com.ft.forma.service;

import com.ft.forma.dto.RedemptionCodeDtos.*;
import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.subscription.RedemptionCode;
import com.ft.forma.entity.subscription.RedemptionCodeStatus;
import com.ft.forma.entity.subscription.SubscriptionAudit;
import com.ft.forma.repository.admin.AdminQueryRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.subscription.RedemptionCodeRepository;
import com.ft.forma.repository.subscription.SubscriptionAuditRepository;
import com.ft.forma.repository.subscription.SubscriptionRequestRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Redemption rules with mocked repositories and the REAL SubscriptionService. The row locks, the transaction
 * rollback and the unique constraint are database behaviour: local checklist items (concurrent redemption).
 */
class RedemptionCodeServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
    private static final String RAW = "FORMA-ABCD-2345-EFGH-6789";

    private final UserRepository users = mock(UserRepository.class);
    private final RedemptionCodeRepository codes = mock(RedemptionCodeRepository.class);
    private final SubscriptionAuditRepository audits = mock(SubscriptionAuditRepository.class);
    private final SubscriptionService subscriptions = new SubscriptionService(users, mock(SubscriptionRequestRepository.class),
            audits, mock(AdminQueryRepository.class), Clock.fixed(NOW, ZoneOffset.UTC));
    private final RedemptionCodeService service = new RedemptionCodeService(users, codes, subscriptions,
            Clock.fixed(NOW, ZoneOffset.UTC), new SecureRandom());

    private final UUID admin = UUID.randomUUID();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    private User user(UUID id) {
        User u = new User("ab12cd34", "Sam", "hash", "sam@example.com");
        ReflectionTestUtils.setField(u, "id", id);
        when(users.lockById(id)).thenReturn(Optional.of(id));
        when(users.findById(id)).thenReturn(Optional.of(u));
        return u;
    }

    private RedemptionCode storedCode(int days, Instant redeemBefore) {
        RedemptionCode c = new RedemptionCode(RedemptionCodes.hash(RedemptionCodes.normalize(RAW)), days, redeemBefore, "promo", admin, NOW.minusSeconds(3600));
        ReflectionTestUtils.setField(c, "id", UUID.randomUUID());
        when(codes.findByCodeHashForUpdate(RedemptionCodes.hash(RedemptionCodes.normalize(RAW)))).thenReturn(Optional.of(c));
        return c;
    }

    private void asAdmin() {
        when(users.findRoleNameById(admin)).thenReturn(Optional.of("ADMIN"));
    }

    private static ResponseStatusException status(int code, Runnable r) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, r::run);
        assertEquals(code, e.getStatusCode().value());
        return e;
    }

    // ------------------------------------ create ------------------------------------

    @Test
    void createIsAdminOnlyAndWritesNothingForAUser() {
        when(users.findRoleNameById(alice)).thenReturn(Optional.of("USER"));
        status(403, () -> service.create(alice, new CreateCodeRequest(30, null, null)));
        verify(codes, never()).saveAndFlush(any());
    }

    @Test
    void createStoresOnlyTheHashAndReturnsTheRawCodeOnce() {
        asAdmin();
        when(codes.existsByCodeHash(any())).thenReturn(false);
        when(codes.saveAndFlush(any())).thenAnswer(inv -> {
            RedemptionCode c = inv.getArgument(0);
            ReflectionTestUtils.setField(c, "id", UUID.randomUUID());
            return c;
        });
        CreatedCodeView v = service.create(admin, new CreateCodeRequest(30, NOW.plus(10, ChronoUnit.DAYS), "  Beta tester  "));
        assertTrue(v.code().matches("FORMA(-[0-9A-HJKMNP-TV-Z]{4}){4}"));
        assertEquals("ACTIVE", v.details().status());
        assertEquals("Beta tester", v.details().label());
        assertEquals(30, v.details().durationDays());
        ArgumentCaptor<RedemptionCode> c = ArgumentCaptor.forClass(RedemptionCode.class);
        verify(codes).saveAndFlush(c.capture());
        // the stored hash is exactly the hash of the code that was handed out (checked through the redeem lookup key)
        String hash = RedemptionCodes.hash(RedemptionCodes.normalize(v.code()));
        when(codes.findByCodeHashForUpdate(hash)).thenReturn(Optional.of(c.getValue()));
        assertTrue(c.getValue().isRedeemableAt(NOW));
        assertEquals(admin, c.getValue().getCreatedBy());
    }

    @Test
    void createValidatesDurationDeadlineAndLabel() {
        asAdmin();
        status(400, () -> service.create(admin, new CreateCodeRequest(0, null, null)));
        status(400, () -> service.create(admin, new CreateCodeRequest(1096, null, null)));
        status(400, () -> service.create(admin, new CreateCodeRequest(null, null, null)));
        status(400, () -> service.create(admin, new CreateCodeRequest(30, NOW, null)));
        status(400, () -> service.create(admin, new CreateCodeRequest(30, NOW.minusSeconds(5), null)));
        status(400, () -> service.create(admin, new CreateCodeRequest(30, NOW.plus(2000, ChronoUnit.DAYS), null)));
        status(400, () -> service.create(admin, new CreateCodeRequest(30, null, "x".repeat(121))));
        status(400, () -> service.create(admin, new CreateCodeRequest(30, null, "bad\u0000label")));
        verify(codes, never()).saveAndFlush(any());
    }

    // ------------------------------------ redeem: success paths ------------------------------------

    @Test
    void redeemGrantsFromNowForAFreeUserAndAuditsIt() {
        User u = user(alice);
        RedemptionCode c = storedCode(30, null);
        RedeemResponse r = service.redeem(alice, RAW);
        Instant expected = NOW.plus(30, ChronoUnit.DAYS);
        assertEquals("PREMIUM", r.plan());
        assertEquals(expected, r.expiresAt());
        assertEquals(30, r.grantedDays());
        assertFalse(r.extended());
        assertTrue(u.hasStoredPremium());
        assertEquals(expected, u.getSubscriptionExpiresAt());
        assertEquals(RedemptionCodeStatus.REDEEMED, c.getStatus());
        assertEquals(alice, c.getRedeemedBy());
        assertEquals(NOW, c.getRedeemedAt());
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits).save(a.capture());
        assertEquals(SubscriptionAudit.Action.CODE_REDEEMED, a.getValue().getAction());
        assertEquals(alice, a.getValue().getUserId());
        assertEquals(alice, a.getValue().getActorId());
        assertEquals("FREE", a.getValue().getPreviousPlan());
        assertEquals("PREMIUM", a.getValue().getNewPlan());
        assertEquals(expected, a.getValue().getNewExpiresAt());
        assertFalse(a.getValue().getNote().contains("ABCD"), "the audit note must not carry the code");
        verify(codes).save(c);
    }

    @Test
    void redeemExtendsFromTheExistingFutureExpiryNeverShortening() {
        User u = user(alice);
        Instant current = NOW.plus(100, ChronoUnit.DAYS);
        u.grantPremium(current);
        storedCode(30, null);
        RedeemResponse r = service.redeem(alice, RAW);
        assertTrue(r.extended());
        assertEquals(current.plus(30, ChronoUnit.DAYS), r.expiresAt());
        assertTrue(u.getSubscriptionExpiresAt().isAfter(current));
        ArgumentCaptor<SubscriptionAudit> a = ArgumentCaptor.forClass(SubscriptionAudit.class);
        verify(audits).save(a.capture());
        assertEquals("PREMIUM", a.getValue().getPreviousPlan());
        assertEquals(current, a.getValue().getPreviousExpiresAt());
    }

    @Test
    void redeemOnAnExpiredProStartsFromNow() {
        User u = user(alice);
        u.grantPremium(NOW.minus(5, ChronoUnit.DAYS));
        storedCode(7, null);
        RedeemResponse r = service.redeem(alice, RAW);
        assertFalse(r.extended());
        assertEquals(NOW.plus(7, ChronoUnit.DAYS), r.expiresAt());
    }

    @Test
    void normalisedInputVariantsRedeemTheSameCode() {
        user(alice);
        storedCode(30, null);
        assertEquals(NOW.plus(30, ChronoUnit.DAYS), service.redeem(alice, "  forma abcd-2345-efgh-6789 ").expiresAt());
    }

    @Test
    void redeemBeforeDeadlineStillInTheFutureWorks() {
        user(alice);
        storedCode(30, NOW.plusSeconds(60));
        assertEquals("PREMIUM", service.redeem(alice, RAW).plan());
    }

    // ------------------------------------ redeem: refusals change nothing ------------------------------------

    @Test
    void unknownMalformedUsedRevokedAndExpiredCodesAllGiveTheSameAnswer() {
        User u = user(alice);
        when(codes.findByCodeHashForUpdate(any())).thenReturn(Optional.empty());

        String unknown = status(400, () -> service.redeem(alice, RAW)).getReason();
        String malformed = status(400, () -> service.redeem(alice, "nonsense")).getReason();
        String blank = status(400, () -> service.redeem(alice, "  ")).getReason();

        RedemptionCode used = storedCode(30, null);
        used.markRedeemed(bob, NOW.minusSeconds(10));
        String redeemed = status(400, () -> service.redeem(alice, RAW)).getReason();

        RedemptionCode revoked = storedCode(30, null);
        revoked.revoke(admin, NOW.minusSeconds(10));
        String revokedMsg = status(400, () -> service.redeem(alice, RAW)).getReason();

        storedCode(30, NOW.minusSeconds(1));
        String expired = status(400, () -> service.redeem(alice, RAW)).getReason();
        storedCode(30, NOW); // deadline == now counts as past
        String atDeadline = status(400, () -> service.redeem(alice, RAW)).getReason();

        for (String m : new String[]{malformed, blank, redeemed, revokedMsg, expired, atDeadline}) assertEquals(unknown, m);
        assertEquals(RedemptionCodeService.INVALID_MESSAGE, unknown);
        assertFalse(u.hasStoredPremium());
        verify(audits, never()).save(any());
        verify(users, never()).save(any());
        assertEquals(bob, used.getRedeemedBy(), "a used code is not re-assigned");
    }

    @Test
    void replayBySecondUserFailsAndLeavesTheirPlanUntouched() {
        User a = user(alice);
        User b = user(bob);
        storedCode(30, null);
        service.redeem(alice, RAW);
        assertTrue(a.hasStoredPremium());
        status(400, () -> service.redeem(bob, RAW));
        assertFalse(b.hasStoredPremium());
        assertNull(b.getSubscriptionExpiresAt());
        verify(audits, times(1)).save(any());
        // the same user replaying is refused as well
        status(400, () -> service.redeem(alice, RAW));
        verify(audits, times(1)).save(any());
    }

    @Test
    void activeProWithoutAnExpiryRefusesWithoutConsumingTheCode() {
        User u = user(alice);
        u.grantPremium(null);
        RedemptionCode c = storedCode(30, null);
        status(409, () -> service.redeem(alice, RAW));
        assertEquals(RedemptionCodeStatus.ACTIVE, c.getStatus(), "the code must stay usable");
        assertNull(u.getSubscriptionExpiresAt());
        verify(audits, never()).save(any());
        verify(codes, never()).save(any());
    }

    @Test
    void resultBeyondTheFiveYearLimitRefusesWithoutConsumingTheCode() {
        User u = user(alice);
        Instant current = NOW.plus(1800, ChronoUnit.DAYS);
        u.grantPremium(current);
        RedemptionCode c = storedCode(1000, null);
        status(409, () -> service.redeem(alice, RAW));
        assertEquals(current, u.getSubscriptionExpiresAt());
        assertEquals(RedemptionCodeStatus.ACTIVE, c.getStatus());
        verify(audits, never()).save(any());
    }

    @Test
    void anAccountThatNoLongerExistsGets401() {
        when(users.lockById(alice)).thenReturn(Optional.empty());
        status(401, () -> service.redeem(alice, RAW));
        verify(codes, never()).findByCodeHashForUpdate(any());
    }

    @Test
    void aFailureAfterTheGrantPropagatesSoTheTransactionRollsBack() {
        user(alice);
        storedCode(30, null);
        when(codes.save(any())).thenThrow(new IllegalStateException("db down"));
        assertThrows(IllegalStateException.class, () -> service.redeem(alice, RAW)); // Spring rolls back audit + plan + code
    }

    // ------------------------------------ revoke / list / get ------------------------------------

    @Test
    void revokeMarksAnActiveCodeAndRefusesRedeemedOrRevoked() {
        asAdmin();
        RedemptionCode c = storedCode(30, null);
        when(codes.findByIdForUpdate(c.getId())).thenReturn(Optional.of(c));
        when(codes.save(c)).thenReturn(c);
        CodeView v = service.revoke(admin, c.getId());
        assertEquals("REVOKED", v.status());
        assertEquals(admin, v.revokedBy());
        status(409, () -> service.revoke(admin, c.getId()));          // already revoked

        RedemptionCode used = storedCode(30, null);
        used.markRedeemed(alice, NOW);
        when(codes.findByIdForUpdate(used.getId())).thenReturn(Optional.of(used));
        status(409, () -> service.revoke(admin, used.getId()));
        assertEquals(RedemptionCodeStatus.REDEEMED, used.getStatus());
    }

    @Test
    void revokeAndListAreAdminOnlyAndUnknownIdIs404() {
        when(users.findRoleNameById(alice)).thenReturn(Optional.of("USER"));
        status(403, () -> service.revoke(alice, UUID.randomUUID()));
        status(403, () -> service.list(alice, null, null, null));
        status(403, () -> service.get(alice, UUID.randomUUID()));
        verify(codes, never()).findByIdForUpdate(any());
        asAdmin();
        when(codes.findByIdForUpdate(any())).thenReturn(Optional.empty());
        status(404, () -> service.revoke(admin, UUID.randomUUID()));
    }

    @Test
    void viewDerivesExpiredAndNeverShowsTheCode() {
        asAdmin();
        RedemptionCode expired = storedCode(30, NOW.minusSeconds(1));
        when(codes.findById(expired.getId())).thenReturn(Optional.of(expired));
        CodeView v = service.get(admin, expired.getId());
        assertEquals("EXPIRED", v.status());
        assertEquals(RedemptionCodeStatus.ACTIVE, expired.getStatus(), "EXPIRED is derived, not stored");
    }

    @Test
    void listRejectsAnUnknownStatusAndABadPageSize() {
        asAdmin();
        status(400, () -> service.list(admin, "PENDING", null, null));
        status(400, () -> service.list(admin, null, 0, 101));
        status(400, () -> service.list(admin, null, -1, 10));
    }

    @Test
    void listPicksTheRightQueryPerStatus() {
        asAdmin();
        when(codes.findUsable(any(), any(), any())).thenReturn(org.springframework.data.domain.Page.empty());
        when(codes.findExpired(any(), any(), any())).thenReturn(org.springframework.data.domain.Page.empty());
        when(codes.findByStatus(any(), any())).thenReturn(org.springframework.data.domain.Page.empty());
        when(codes.findAll(any(org.springframework.data.domain.Pageable.class))).thenReturn(org.springframework.data.domain.Page.empty());
        PageOf<CodeView> p = service.list(admin, "active", null, null);
        assertEquals(0, p.totalItems());
        service.list(admin, "EXPIRED", null, null);
        service.list(admin, "REDEEMED", null, null);
        service.list(admin, "REVOKED", null, null);
        service.list(admin, null, null, null);
        verify(codes).findUsable(any(), any(), any());
        verify(codes).findExpired(any(), any(), any());
        verify(codes, times(2)).findByStatus(any(), any());
        verify(codes).findAll(any(org.springframework.data.domain.Pageable.class));
    }
}
