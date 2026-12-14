package com.ft.forma.service;

import com.ft.forma.dto.RedemptionCodeDtos.*;
import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.entity.subscription.RedemptionCode;
import com.ft.forma.entity.subscription.RedemptionCodeStatus;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.subscription.RedemptionCodeRepository;
import com.ft.forma.service.SubscriptionService.CodeGrant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;

/**
 * One-time Forma Pro redemption codes (Milestone 2C-4B): ADMIN creation / listing / revoking and user redemption.
 *
 * Redemption is ONE transaction: user-row lock -> code row lock (FOR UPDATE by hash) -> checks -> the grant and audit
 * row through {@link SubscriptionService#grantFromCode} (propagation MANDATORY, so it joins this transaction) ->
 * code marked REDEEMED. Any exception rolls all of it back. Two simultaneous redemptions of one code serialise on the
 * code row; the loser re-reads it as REDEEMED and gets the generic "not valid" answer without any plan change.
 * Lock order is always user -> code (revoke locks only the code), so there is no lock cycle.
 *
 * Every invalid / used / expired / revoked / malformed / unknown code gives the SAME 400 and message, so the API
 * does not reveal which codes exist or what happened to them.
 */
@Service
public class RedemptionCodeService {

    static final String INVALID_MESSAGE = "This code is not valid. Please check it and try again.";
    static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_PAGE_SIZE = 100;
    private static final int CREATE_ATTEMPTS = 5;
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final UserRepository users;
    private final RedemptionCodeRepository codes;
    private final SubscriptionService subscriptions;
    private final Clock clock;
    private final SecureRandom random;

    @Autowired
    public RedemptionCodeService(UserRepository users, RedemptionCodeRepository codes, SubscriptionService subscriptions) {
        this(users, codes, subscriptions, Clock.systemUTC(), new SecureRandom());
    }

    RedemptionCodeService(UserRepository users, RedemptionCodeRepository codes, SubscriptionService subscriptions,
                          Clock clock, SecureRandom random) {
        this.users = users;
        this.codes = codes;
        this.subscriptions = subscriptions;
        this.clock = clock;
        this.random = random;
    }

    // =====================================================================================
    // ADMIN
    // =====================================================================================

    /** Creates a code. The raw code is returned here and NEVER again; only its hash is stored. */
    @Transactional
    public CreatedCodeView create(UUID adminId, CreateCodeRequest body) {
        requireAdmin(adminId);
        Instant now = clock.instant();
        if (body == null || body.durationDays() == null) throw AdminAnalyticsService.bad("durationDays is required.");
        int days = body.durationDays();
        if (days < MIN_DAYS || days > MAX_DAYS) {
            throw AdminAnalyticsService.bad("durationDays must be between " + MIN_DAYS + " and " + MAX_DAYS + ".");
        }
        Instant before = body.redeemBefore();
        if (before != null) {
            if (!before.isAfter(now)) throw AdminAnalyticsService.bad("redeemBefore must be in the future.");
            if (before.isAfter(now.plus(SubscriptionService.MAX_FUTURE_DAYS, ChronoUnit.DAYS))) {
                throw AdminAnalyticsService.bad("redeemBefore may be at most about 5 years from now.");
            }
        }
        String label = optionalLabel(body.label());

        for (int attempt = 0; attempt < CREATE_ATTEMPTS; attempt++) {
            String canonical = RedemptionCodes.generate(random);
            String hash = RedemptionCodes.hash(canonical);
            if (codes.existsByCodeHash(hash)) continue; // 2^-80 event; the unique constraint is the real guard
            try {
                RedemptionCode saved = codes.saveAndFlush(new RedemptionCode(hash, days, before, label, adminId, now));
                return new CreatedCodeView(RedemptionCodes.format(canonical), CodeView.from(saved, now));
            } catch (DataIntegrityViolationException e) {
                break; // unique-hash race across instances: ask the admin to retry (the transaction is rollback-only)
            }
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "We could not create a code right now. Please try again.");
    }

    @Transactional(readOnly = true)
    public PageOf<CodeView> list(UUID adminId, String status, Integer page, Integer size) {
        requireAdmin(adminId);
        PageRequest pr = SupportService.pageable(page, size, DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE, NEWEST_FIRST);
        Instant now = clock.instant();
        Page<RedemptionCode> p;
        String s = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        if (s == null) p = codes.findAll(pr);
        else switch (s) {
            case "ACTIVE" -> p = codes.findUsable(RedemptionCodeStatus.ACTIVE, now, pr);
            case "EXPIRED" -> p = codes.findExpired(RedemptionCodeStatus.ACTIVE, now, pr);
            case "REDEEMED" -> p = codes.findByStatus(RedemptionCodeStatus.REDEEMED, pr);
            case "REVOKED" -> p = codes.findByStatus(RedemptionCodeStatus.REVOKED, pr);
            default -> throw AdminAnalyticsService.bad("status must be ACTIVE, EXPIRED, REDEEMED or REVOKED.");
        }
        return SupportService.toPage(p, c -> CodeView.from(c, now));
    }

    @Transactional(readOnly = true)
    public CodeView get(UUID adminId, UUID id) {
        requireAdmin(adminId);
        return CodeView.from(codes.findById(id).orElseThrow(RedemptionCodeService::notFound), clock.instant());
    }

    /** Revokes an unused code (ACTIVE, expired or not). A redeemed or already revoked code answers 409. */
    @Transactional
    public CodeView revoke(UUID adminId, UUID id) {
        requireAdmin(adminId);
        RedemptionCode c = codes.findByIdForUpdate(id).orElseThrow(RedemptionCodeService::notFound);
        if (c.getStatus() == RedemptionCodeStatus.REDEEMED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This code was already redeemed and cannot be revoked.");
        }
        if (c.getStatus() == RedemptionCodeStatus.REVOKED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This code is already revoked.");
        }
        Instant now = clock.instant();
        c.revoke(adminId, now);
        return CodeView.from(codes.save(c), now);
    }

    // =====================================================================================
    // USER
    // =====================================================================================

    /**
     * Redeems a code for the AUTHENTICATED user (the id comes from CurrentUser in the controller, never from the
     * body). All-or-nothing: code state, plan/expiry and the CODE_REDEEMED audit row commit together or not at all.
     */
    @Transactional
    public RedeemResponse redeem(UUID userId, String rawCode) {
        // Serialises this user's own parallel attempts and fixes the lock order (user, then code).
        users.lockById(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please log in again."));
        String canonical = RedemptionCodes.normalize(rawCode);
        if (canonical == null) throw invalid();
        Instant now = clock.instant();
        RedemptionCode c = codes.findByCodeHashForUpdate(RedemptionCodes.hash(canonical)).orElseThrow(RedemptionCodeService::invalid);
        if (!c.isRedeemableAt(now)) throw invalid(); // REDEEMED, REVOKED or past redeemBefore: same answer as unknown
        CodeGrant grant = subscriptions.grantFromCode(userId, c.getDurationDays(), c.getId(), now);
        c.markRedeemed(userId, now);
        codes.save(c);
        return new RedeemResponse(PlanCodes.PRO, grant.expiresAt(), c.getDurationDays(), grant.extended());
    }

    // ---------------------------------- internals ----------------------------------

    private static final int MIN_DAYS = 1;
    private static final int MAX_DAYS = SubscriptionService.MAX_DURATION_DAYS;

    /** Trims; blank = none; bounded; no control characters (plain text). */
    private static String optionalLabel(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return SupportText.clean(raw, LABEL_MAX, "label");
    }

    private static final int LABEL_MAX = 120;

    void requireAdmin(UUID adminId) {
        if (!"ADMIN".equals(users.findRoleNameById(adminId).orElse(null))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not allowed to do that.");
        }
    }

    static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, INVALID_MESSAGE);
    }

    static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "We could not find that code.");
    }
}
