package com.ft.forma.service;

import com.ft.forma.entity.common.AiQuotaReservation;
import com.ft.forma.ai.TokenUsage;
import com.ft.forma.entity.common.AiUsageLedger;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.repository.common.AiQuotaReservationRepository;
import com.ft.forma.repository.common.AiUsageEventRepository;
import com.ft.forma.repository.common.AiUsageLedgerRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Monthly AI quota reservation (Milestone 3C-2C). INTERNAL: no controller; callers pass the authenticated user's id from
 * the server-side security context. Path: user -> effective plan -> monthly entitlement (3C-2A) -> usage ledger (3C-2B)
 * -> reservation.
 *
 * Concurrency: reserving is ONE short database transaction (insert reservation, recompute used from ai_usage_event, atomic
 * conditional UPDATE of the ledger row). The row lock of that UPDATE serialises one user's concurrent requests; no Java
 * lock is involved and the transaction ends BEFORE any provider call. Lock order everywhere: reservation row, then ledger
 * row (one ledger per user and month, so no cross-user cycles).
 *
 * Settlement (3C-2D): see {@link #settle}. The monthly ledger stays DERIVED from ai_usage_event (3C-2B), so settling never
 * ADDS usage to it (that would double-count on the next refresh): it closes the reservation, re-derives the ledger of the
 * reservation's own month and gives the pending amounts back, all in ONE short transaction.
 */
@Service
public class AiQuotaReservationService {

    private static final Logger log = LoggerFactory.getLogger(AiQuotaReservationService.class);

    public enum ReleaseOutcome { RELEASED, ALREADY_RELEASED, SETTLED, NOT_FOUND }

    public enum SettlementOutcome { SUCCESS, FAILED_BILLABLE }

    /**
     * What the pipeline reports after an AI operation. {@code operationId} = the 3B logical operation id of
     * ai_usage_event (required). Tokens/cost are nullable: null = unknown, NEVER zero. {@code failedOperation} = the final
     * operation failed but provider attempts were recorded (billable). Caller figures are reconciliation metadata; what the
     * ledger charges always comes from the stored usage events.
     */
    public record SettlementRequest(UUID operationId, Long inputTokens, Long outputTokens, Long totalTokens,
                                    BigDecimal actualCostUsd, TokenUsage.Accuracy usageAccuracy, boolean failedOperation) {}

    /** Result of a settlement. {@code chargedTokens}/{@code tokenDelta} null = unknown. {@code replayed} = an earlier settlement was returned. */
    public record Settlement(UUID reservationId, UUID userId, SettlementOutcome outcome, TokenUsage.Accuracy usageAccuracy,
                             boolean costKnown, Long actualTotalTokens, Long chargedTokens, BigDecimal actualCostUsd,
                             Long tokenDelta, BigDecimal costDeltaUsd, Long releasedTokens, BigDecimal releasedCostUsd,
                             long overageTokens, BigDecimal overageCostUsd, Instant settledAt, boolean replayed) {
        static Settlement of(AiQuotaReservation r, boolean replayed) {
            return new Settlement(r.getId(), r.getUserId(), SettlementOutcome.valueOf(r.getOutcome()),
                    TokenUsage.Accuracy.valueOf(r.getUsageAccuracy()), "KNOWN".equals(r.getCostStatus()),
                    r.getActualTotalTokens(),
                    r.getTokenDelta() == null ? null : r.getReservedTokens() + r.getTokenDelta(),
                    r.getActualCostUsd(), r.getTokenDelta(), r.getCostDeltaUsd(), r.getReleasedTokens(),
                    r.getReleasedCostUsd(), r.getOverageTokens(), r.getOverageCostUsd(), r.getClosedAt(), replayed);
        }
    }

    /** Read model returned to trusted callers. {@code replayed} = an earlier identical idempotent request was returned. */
    public record Reservation(UUID id, UUID userId, String feature, long reservedTokens, BigDecimal reservedCostUsd,
                              AiQuotaReservation.Status status, Instant createdAt, Instant expiresAt, Instant closedAt,
                              boolean replayed) {
        static Reservation of(AiQuotaReservation r, boolean replayed) {
            return new Reservation(r.getId(), r.getUserId(), r.getFeature(), r.getReservedTokens(), r.getReservedCostUsd(),
                    r.getStatus(), r.getCreatedAt(), r.getExpiresAt(), r.getClosedAt(), replayed);
        }
    }

    static final int COST_SCALE = 10;
    private static final int MAX_KEY = 128;

    private final UserRepository users;
    private final PlanEntitlementService entitlements;
    private final AiUsageLedgerService ledgers;
    private final AiUsageLedgerRepository ledgerRepo;
    private final AiQuotaReservationRepository repo;
    private final AiUsageEventRepository events;
    private final Duration ttl;
    private final BigDecimal fallbackCostUsd;   // null = no fallback: an unknown cost is rejected
    private final Clock clock;

    @Autowired
    public AiQuotaReservationService(UserRepository users, PlanEntitlementService entitlements, AiUsageLedgerService ledgers,
                                     AiUsageLedgerRepository ledgerRepo, AiQuotaReservationRepository repo,
                                     AiUsageEventRepository events,
                                     @Value("${ai.quota.reservation-ttl-seconds:300}") long ttlSeconds,
                                     @Value("${ai.quota.fallback-reserve-usd:}") String fallbackCostUsd) {
        this(users, entitlements, ledgers, ledgerRepo, repo, events, Duration.ofSeconds(Math.max(30, ttlSeconds)),
                parseFallback(fallbackCostUsd), Clock.systemUTC());
    }

    AiQuotaReservationService(UserRepository users, PlanEntitlementService entitlements, AiUsageLedgerService ledgers,
                              AiUsageLedgerRepository ledgerRepo, AiQuotaReservationRepository repo,
                              AiUsageEventRepository events, Duration ttl,
                              BigDecimal fallbackCostUsd, Clock clock) {
        this.users = users;
        this.entitlements = entitlements;
        this.ledgers = ledgers;
        this.ledgerRepo = ledgerRepo;
        this.repo = repo;
        this.events = events;
        this.ttl = ttl;
        this.fallbackCostUsd = fallbackCostUsd;
        this.clock = clock;
    }

    private static BigDecimal parseFallback(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            BigDecimal v = new BigDecimal(raw.trim());
            return v.signum() > 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ reserve

    /**
     * Reserves {@code maxTokens} and {@code maxCostUsd} for the user's current month, or throws {@link AiQuotaException}
     * (and changes nothing). {@code maxCostUsd == null} means "cost unknown": the configured fallback is used, and with no
     * fallback the request is rejected (COST_UNKNOWN); zero is never reserved. {@code idempotencyKey} (optional, max 128)
     * makes a repeat return the original reservation without a second pending charge.
     */
    @Transactional
    public Reservation reserve(UUID userId, String feature, long maxTokens, BigDecimal maxCostUsd, String idempotencyKey) {
        User user = users.findById(userId)
                .orElseThrow(() -> new AiQuotaException(AiQuotaException.Reason.USER_NOT_FOUND, "Unknown user."));
        // Effective plan comes from the authenticated user record: expired paid plans fall back to FREE; active MAX stays MAX.
        return reserveForPlan(userId, user.getEffectivePlan().name(), feature, maxTokens, maxCostUsd, idempotencyKey);
    }

    Reservation reserveForPlan(UUID userId, String planCode, String feature, long maxTokens, BigDecimal maxCostUsd,
                               String idempotencyKey) {
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim();
        if (key != null && key.length() > MAX_KEY) fail(AiQuotaException.Reason.INVALID_REQUEST, "Idempotency key too long.");
        if (userId == null || feature == null || feature.isBlank() || maxTokens <= 0) {
            fail(AiQuotaException.Reason.INVALID_REQUEST, "A user, a feature and a positive token amount are required.");
        }
        BigDecimal cost = maxCostUsd != null ? maxCostUsd : fallbackCostUsd;
        if (cost == null) fail(AiQuotaException.Reason.COST_UNKNOWN, "No cost estimate and no fallback reserve policy.");
        if (cost.signum() <= 0) fail(AiQuotaException.Reason.INVALID_REQUEST, "The cost reservation must be positive.");
        cost = cost.setScale(COST_SCALE, RoundingMode.UP);   // never round a reservation down

        PlanAiEntitlement ent = entitlements.findEffective(planCode)
                .orElseThrow(() -> new AiQuotaException(AiQuotaException.Reason.PLAN_NOT_ENTITLED,
                        "The plan has no active AI entitlement."));
        FeatureAccess access = ent.accessFor(feature);
        if (access == null) fail(AiQuotaException.Reason.UNKNOWN_FEATURE, "Unknown AI feature.");
        if (!access.isAllowed()) fail(AiQuotaException.Reason.FEATURE_DISABLED, "The feature is not part of the plan.");

        AiUsageLedgerPeriods.Period period = ledgers.currentPeriod();
        AiUsageLedger ledger = ledgers.getOrCreate(userId, period);

        UUID id = UUID.randomUUID();
        Instant expires = clock.instant().plus(ttl);
        // 1. the reservation row (a duplicate idempotency key blocks on the unique index until the first commits, then no-ops)
        if (repo.insertReserved(id, userId, ledger.getId(), feature, maxTokens, cost, key, expires) == 0) {
            AiQuotaReservation prior = repo.findByUserIdAndIdempotencyKey(userId, key)
                    .orElseThrow(() -> new IllegalStateException("idempotent reservation vanished"));
            if (!prior.getFeature().equals(feature) || prior.getReservedTokens() != maxTokens
                    || prior.getReservedCostUsd().compareTo(cost) != 0) {
                fail(AiQuotaException.Reason.IDEMPOTENCY_CONFLICT, "The idempotency key was used for a different request.");
            }
            return Reservation.of(prior, true);   // no second pending charge
        }
        // 2. settled usage = ledger recomputed from ai_usage_event (the ledger is not live)
        ledgers.refresh(userId, period);
        // 3. atomic check-and-reserve on BOTH allowances; 0 rows = refused, and the exception rolls the insert back
        if (ledgerRepo.addPending(ledger.getId(), maxTokens, cost, ent.getMonthlyTotalTokens(),
                ent.getMonthlyCostBudgetUsd()) == 0) {
            AiUsageLedger now = ledgerRepo.findById(ledger.getId()).orElse(ledger);
            boolean tokensOk = now.getTotalTokens() + now.getPendingTokens() + maxTokens <= ent.getMonthlyTotalTokens();
            fail(tokensOk ? AiQuotaException.Reason.COST_EXHAUSTED : AiQuotaException.Reason.TOKENS_EXHAUSTED,
                    "The monthly AI allowance is insufficient for this request.");
        }
        return Reservation.of(repo.findById(id).orElseThrow(() -> new IllegalStateException("reservation missing")), false);
    }

    // ------------------------------------------------------------------ release

    /** Releases the caller's OWN reservation. Idempotent: a repeat never gives pending amounts back twice. */
    @Transactional
    public ReleaseOutcome release(UUID userId, UUID reservationId) {
        if (repo.markReleased(reservationId, userId) == 1) {
            restorePending(reservationId);
            return ReleaseOutcome.RELEASED;
        }
        // Not released by this call: report why. Another user's / unknown id both look like NOT_FOUND (no leak).
        return repo.findByIdAndUserId(reservationId, userId)
                .map(r -> r.getStatus() == AiQuotaReservation.Status.SETTLED ? ReleaseOutcome.SETTLED
                        : ReleaseOutcome.ALREADY_RELEASED)
                .orElse(ReleaseOutcome.NOT_FOUND);
    }

    /** Trusted lookup, scoped to the owner. */
    @Transactional(readOnly = true)
    public Optional<Reservation> find(UUID userId, UUID reservationId) {
        return repo.findByIdAndUserId(reservationId, userId).map(r -> Reservation.of(r, false));
    }

    // ------------------------------------------------------------------ expiry (called by AiQuotaReservationReaper)

    @Transactional(readOnly = true)
    public List<UUID> findExpiredIds(Instant now, int limit) {
        return repo.findExpiredIds(now, Math.max(1, limit));
    }

    /** Releases ONE genuinely expired RESERVED reservation; true only for the call that actually did it. */
    @Transactional
    public boolean releaseExpired(UUID reservationId, Instant now) {
        if (repo.markExpiredReleased(reservationId, now) == 1) {
            restorePending(reservationId);
            return true;
        }
        return false;
    }


    // ------------------------------------------------------------------ settlement (3C-2D)

    /**
     * Settles the caller's OWN reservation once (RESERVED -> SETTLED) after the AI operation, successful or failed-but-billable.
     * ONE short transaction, never open during the provider call:
     *  1. preconditions (owner, operation's usage events are stored; success needs a SUCCESS attempt, a failed operation none);
     *  2. ONE status-gated UPDATE closes the reservation and stores the reconciliation (this takes the reservation row lock,
     *     so concurrent settle/release/expiry wait and then match 0 rows);
     *  3. the ledger of the reservation's OWN month is re-derived from ai_usage_event (SET, idempotent): consumed tokens and
     *     cost now include this operation per the 3C-2B rules (user = first SUCCESS attempt, ACTUAL tokens only; provider
     *     cost = every attempt incl. failed billable ones; UNKNOWN counted, never zero-filled);
     *  4. the FULL reserved pending amounts are subtracted (used part now sits in the settled counters, unused part is free).
     * Any failure rolls all of it back. A repeat for the same operation returns the stored result (no balance change).
     * Lock order: reservation row, then ledger row. Overage (actual > reserved) is recorded, never rejected or truncated.
     */
    @Transactional
    public Settlement settle(UUID userId, UUID reservationId, SettlementRequest q) {
        validate(userId, reservationId, q);
        AiQuotaReservation r = repo.findByIdAndUserId(reservationId, userId)
                .orElseThrow(() -> new AiQuotaException(AiQuotaException.Reason.RESERVATION_NOT_FOUND, "Unknown reservation."));
        if (r.getStatus() != AiQuotaReservation.Status.RESERVED) return closed(r, q);

        long attempts = events.countByUserIdAndOperationId(userId, q.operationId());
        if (attempts == 0) fail(AiQuotaException.Reason.USAGE_NOT_RECORDED,
                "No usage event is stored for this operation; store the provider attempts first (or release the reservation).");
        boolean hasSuccess = events.existsByUserIdAndOperationIdAndAttemptStatus(userId, q.operationId(), "SUCCESS");
        if (!q.failedOperation() && !hasSuccess) fail(AiQuotaException.Reason.INVALID_SETTLEMENT, "A successful settlement needs a successful attempt.");
        if (q.failedOperation() && hasSuccess) fail(AiQuotaException.Reason.INVALID_SETTLEMENT, "The operation has a successful attempt; settle it as successful.");

        TokenUsage.Accuracy acc = q.usageAccuracy() == null ? TokenUsage.Accuracy.UNKNOWN : q.usageAccuracy();
        Long total = q.totalTokens() != null ? q.totalTokens()
                : (q.inputTokens() != null && q.outputTokens() != null ? Long.valueOf(q.inputTokens() + q.outputTokens()) : null);
        // 3C-2B user charge: only a SUCCESS attempt with ACTUAL usage. A failed operation has no user-visible output: 0 by policy.
        // Anything else (estimated / unknown) is NOT zero: it stays unknown (null) and is flagged.
        Long charged = q.failedOperation() ? Long.valueOf(0) : (acc == TokenUsage.Accuracy.ACTUAL && total != null ? total : null);
        long reservedTokens = r.getReservedTokens();
        Long tokenDelta = charged == null ? null : charged - reservedTokens;
        long overTokens = charged != null && charged > reservedTokens ? charged - reservedTokens : 0;
        Long releasedTokens = charged == null ? Long.valueOf(reservedTokens) : Math.max(0, reservedTokens - charged);

        BigDecimal reservedCost = r.getReservedCostUsd();
        BigDecimal cost = q.actualCostUsd() == null ? null : q.actualCostUsd().setScale(COST_SCALE, RoundingMode.HALF_UP);
        BigDecimal costDelta = cost == null ? null : cost.subtract(reservedCost);
        BigDecimal overCost = cost != null && cost.compareTo(reservedCost) > 0 ? cost.subtract(reservedCost) : BigDecimal.ZERO;
        BigDecimal releasedCost = cost == null ? reservedCost : reservedCost.subtract(cost).max(BigDecimal.ZERO);

        int n;
        try {
            n = repo.markSettled(reservationId, userId, q.operationId(),
                    (q.failedOperation() ? SettlementOutcome.FAILED_BILLABLE : SettlementOutcome.SUCCESS).name(), acc.name(),
                    cost == null ? "UNKNOWN" : "KNOWN", q.inputTokens(), q.outputTokens(), total, cost, tokenDelta, costDelta,
                    releasedTokens, releasedCost, overTokens, overCost, (int) Math.min(attempts, Integer.MAX_VALUE));
        } catch (DataIntegrityViolationException e) {   // uk_ai_quota_res_user_operation: operation already settled elsewhere
            throw new AiQuotaException(AiQuotaException.Reason.DUPLICATE_OPERATION, "This operation was already settled by another reservation.");
        }
        if (n == 0) {   // lost a race against a concurrent settle / release / expiry
            return closed(repo.findByIdAndUserId(reservationId, userId)
                    .orElseThrow(() -> new IllegalStateException("reservation vanished")), q);
        }
        AiUsageLedger ledger = ledgerRepo.findById(r.getLedgerId())
                .orElseThrow(() -> new IllegalStateException("ledger row missing for reservation"));
        ledgers.refresh(userId, new AiUsageLedgerPeriods.Period(ledger.getPeriodStart(), ledger.getPeriodEnd()));
        restorePending(r);

        if (overTokens > 0 || overCost.signum() > 0 || charged == null || cost == null) {
            log.warn("AI quota settlement reconciliation: reservation={} feature={} overageTokens={} overageCostUsd={} tokensUnknown={} costUnknown={}",
                    reservationId, r.getFeature(), overTokens, overCost.toPlainString(), charged == null, cost == null);
        }
        return Settlement.of(repo.findById(reservationId).orElseThrow(() -> new IllegalStateException("reservation missing")), false);
    }

    /** Operation B: release without consuming anything (request failed before any billable provider usage). Same as {@link #release}. */
    @Transactional
    public ReleaseOutcome releaseUnused(UUID userId, UUID reservationId) {
        return release(userId, reservationId);
    }

    /** Internal monitoring: settled reservations that used more than they reserved since {@code since}. */
    @Transactional(readOnly = true)
    public List<Settlement> findOverages(Instant since, int limit) {
        return repo.findOverages(since, Math.max(1, Math.min(limit, 500))).stream().map(r -> Settlement.of(r, false)).toList();
    }

    private Settlement closed(AiQuotaReservation r, SettlementRequest q) {
        return switch (r.getStatus()) {
            case SETTLED -> {
                if (q.operationId().equals(r.getOperationId())) yield Settlement.of(r, true);   // idempotent repeat
                throw new AiQuotaException(AiQuotaException.Reason.SETTLEMENT_CONFLICT, "The reservation was settled for a different operation.");
            }
            case RELEASED -> throw new AiQuotaException(AiQuotaException.Reason.RESERVATION_RELEASED, "The reservation was released or expired.");
            case RESERVED -> throw new IllegalStateException("open reservation not settled");
        };
    }

    private static void validate(UUID userId, UUID reservationId, SettlementRequest q) {
        if (userId == null || reservationId == null || q == null || q.operationId() == null) {
            fail(AiQuotaException.Reason.INVALID_SETTLEMENT, "A user, a reservation and a logical operation id are required.");
        }
        for (Long v : new Long[]{q.inputTokens(), q.outputTokens(), q.totalTokens()}) {
            if (v != null && v < 0) fail(AiQuotaException.Reason.INVALID_SETTLEMENT, "Token counts cannot be negative.");
        }
        if (q.actualCostUsd() != null && q.actualCostUsd().signum() < 0) fail(AiQuotaException.Reason.INVALID_SETTLEMENT, "Cost cannot be negative.");
    }

    private void restorePending(UUID reservationId) {
        restorePending(repo.findById(reservationId)
                .orElseThrow(() -> new IllegalStateException("released reservation missing")));
    }

    private void restorePending(AiQuotaReservation r) {
        if (ledgerRepo.subtractPending(r.getLedgerId(), r.getReservedTokens(), r.getReservedCostUsd()) != 1) {
            throw new IllegalStateException("ledger row missing for reservation");
        }
    }

    private static void fail(AiQuotaException.Reason reason, String message) {
        throw new AiQuotaException(reason, message);
    }
}
