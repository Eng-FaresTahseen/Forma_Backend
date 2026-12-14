package com.ft.forma.ai.quota;

import com.ft.forma.ai.AiCapability;
import com.ft.forma.ai.AiGateway;
import com.ft.forma.ai.AiRequest;
import com.ft.forma.ai.AiResponse;
import com.ft.forma.ai.AiRouter;
import com.ft.forma.ai.ModelSpec;
import com.ft.forma.ai.TokenUsage;
import com.ft.forma.ai.spend.SpendEstimator;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.repository.common.AiUsageEventRepository;
import com.ft.forma.service.AiQuotaException;
import com.ft.forma.service.AiQuotaReservationService;
import com.ft.forma.service.AiQuotaReservationService.SettlementRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * Milestone 3C-2E: the ONE place where the monthly AI entitlement (3C-2A), ledger (3C-2B), reservation (3C-2C) and settlement
 * (3C-2D) meet the AI pipeline. It is the {@code @Primary} {@link AiGateway}, so every feature service (Coach chat,
 * saved conversations incl. structured workout / nutrition plans and repair calls, summaries, food image analysis) passes
 * through it; there is no endpoint that can reach a provider without it.
 *
 * Lifecycle of one logical operation (= one {@code generate} call = one router operation id):
 *  1. estimate a conservative maximum (tokens + provider cost) from the planned model chain;
 *  2. {@link AiQuotaReservationService#reserve} in its own short committed transaction. Feature disabled, tokens or cost
 *     exhausted: an {@link AiQuotaException} is thrown HERE, before the scheduler queue and before any provider call;
 *  3. delegate (scheduler -> router -> providers) with the SAME operation id, NO transaction open;
 *  4. the router has stored every attempt (3B) under that operation id;
 *  5. success: {@code settle}; any failure: {@code settle(failedOperation)} when billable attempts were stored, otherwise
 *     {@code release}. The ledger is derived from the stored events (3C-2B), so retries / fallbacks never double-charge.
 *
 * A failure of the settlement itself never changes the answer and never "fakes" a settlement: the reservation stays RESERVED
 * and the stored usage events stay authoritative; the 3C-2C reaper gives the pending amounts back after the TTL.
 * No Java locks, no state: all correctness is in PostgreSQL (3C-2C / 3C-2D).
 */
public final class QuotaEnforcingAiGateway implements AiGateway {

    private static final Logger log = LoggerFactory.getLogger(QuotaEnforcingAiGateway.class);

    /** A reservation must be positive (3C-2C); a free (zero-priced) model reserves this symbolic amount. */
    static final BigDecimal MIN_COST_USD = new BigDecimal("0.0000000001");

    private final AiGateway delegate;
    private final AiRouter router;
    private final SpendEstimator estimator;
    private final AiQuotaReservationService quota;
    private final AiUsageEventRepository events;
    private final int maxCandidateAttempts;
    private final BigDecimal safetyFactor;
    private final Clock clock;

    public QuotaEnforcingAiGateway(AiGateway delegate, AiRouter router, SpendEstimator estimator,
                                   AiQuotaReservationService quota, AiUsageEventRepository events,
                                   int maxCandidateAttempts, double safetyFactor, Clock clock) {
        this.delegate = delegate;
        this.router = router;
        this.estimator = estimator;
        this.quota = quota;
        this.events = events;
        this.maxCandidateAttempts = Math.max(1, maxCandidateAttempts);
        this.safetyFactor = BigDecimal.valueOf(Math.max(1.0, safetyFactor));
        this.clock = clock;
    }

    @Override
    public boolean hasConfiguredProvider(UserPlan plan, AiCapability capability) {
        return delegate.hasConfiguredProvider(plan, capability);
    }

    /** The reservation size for one operation. {@code costUsd == null}: some candidate has no price (3C-2C fallback policy applies). */
    public record Estimate(long tokens, BigDecimal costUsd) {}

    @Override
    public AiResponse generate(AiRouter.CallContext ctx, AiRequest request) {
        List<ModelSpec> order = router.plannedOrder(ctx.plan(), request.capability());
        if (order.isEmpty()) {
            return delegate.generate(ctx, request); // nothing can be called (NOT_CONFIGURED): nothing to reserve
        }

        UUID operationId = ctx.operationId() != null ? ctx.operationId() : UUID.randomUUID();
        Estimate est = estimate(order, request);

        // Throws AiQuotaException (feature disabled / tokens / cost exhausted ...) BEFORE any provider call. Fail closed.
        AiQuotaReservationService.Reservation reservation = quota.reserve(
                ctx.userId(), ctx.feature(), est.tokens(), est.costUsd(), "op:" + operationId);

        AiResponse response;
        try {
            response = delegate.generate(ctx.withOperationId(operationId), request);
        } catch (Throwable failure) {
            closeAfterFailure(ctx, reservation.id(), operationId);
            throw failure;
        }
        settleSuccess(ctx, reservation.id(), operationId, response);
        return response;
    }

    // ------------------------------------------------------------------ estimation

    /**
     * Conservative maximum for one operation, from the models the router could try (at most maxCandidateAttempts):
     *  - tokens = (estimated input x safety factor) + the request's own maxOutputTokens. The user is charged only the FIRST
     *    successful attempt (3C-2B), and every candidate gets the same prompt, so one attempt's size bounds it;
     *  - cost = SUM of every candidate's worst case (provider cost counts all attempts, fallbacks included), x safety factor;
     *  - any candidate without a price: cost = null, so the 3C-2C unknown-cost policy decides (fallback reserve or reject).
     *    An unknown price is never treated as free; a zero-priced chain reserves a symbolic positive minimum.
     */
    Estimate estimate(List<ModelSpec> order, AiRequest request) {
        BigDecimal cost = BigDecimal.ZERO;
        boolean unknown = false;
        long inputTokens = 1;
        int outputTokens = Math.max(1, request.maxOutputTokens());
        int n = Math.min(order.size(), maxCandidateAttempts);
        for (int i = 0; i < n; i++) {
            ModelSpec spec = order.get(i);
            SpendEstimator.Estimate e = estimator.estimate(spec.provider(), spec.model(), request, clock.instant());
            inputTokens = Math.max(inputTokens, e.inputTokens());
            outputTokens = Math.max(outputTokens, e.outputTokens());
            if (e.kind() == SpendEstimator.Kind.UNKNOWN || e.maxUsd() == null) {
                unknown = true;
            } else {
                cost = cost.add(e.maxUsd());
            }
        }
        long tokens = BigDecimal.valueOf(inputTokens).multiply(safetyFactor).setScale(0, RoundingMode.CEILING).longValueExact()
                + outputTokens;
        if (unknown) return new Estimate(tokens, null);
        cost = cost.multiply(safetyFactor).setScale(COST_SCALE, RoundingMode.UP);
        if (cost.compareTo(MIN_COST_USD) < 0) cost = MIN_COST_USD;
        return new Estimate(tokens, cost);
    }

    private static final int COST_SCALE = 10;

    // ------------------------------------------------------------------ closing the reservation

    private void settleSuccess(AiRouter.CallContext ctx, UUID reservationId, UUID operationId, AiResponse response) {
        try {
            TokenUsage u = response.usage();
            quota.settle(ctx.userId(), reservationId, new SettlementRequest(operationId,
                    asLong(u.inputTokens()), asLong(u.outputTokens()), asLong(u.totalTokens()),
                    operationCostOrNull(ctx.userId(), operationId), u.accuracy(), false));
        } catch (AiQuotaException e) {
            if (e.reason() == AiQuotaException.Reason.USAGE_NOT_RECORDED) {
                // The recorder failed (3B never breaks an answer): nothing to settle against. Give the pending amounts back.
                log.error("AI usage was not recorded for operation {}; releasing reservation {}", operationId, reservationId);
                releaseQuietly(ctx.userId(), reservationId);
            } else {
                preserved(reservationId, operationId, e);
            }
        } catch (RuntimeException e) {
            preserved(reservationId, operationId, e);
        }
    }

    /** Any failure after the reservation: settle as FAILED_BILLABLE when attempts were stored, else release. Never throws. */
    private void closeAfterFailure(AiRouter.CallContext ctx, UUID reservationId, UUID operationId) {
        try {
            quota.settle(ctx.userId(), reservationId, new SettlementRequest(operationId, null, null, null,
                    operationCostOrNull(ctx.userId(), operationId), TokenUsage.Accuracy.UNKNOWN, true));
        } catch (AiQuotaException e) {
            if (e.reason() == AiQuotaException.Reason.USAGE_NOT_RECORDED) {
                releaseQuietly(ctx.userId(), reservationId); // never reached a provider
            } else {
                preserved(reservationId, operationId, e);
            }
        } catch (RuntimeException e) {
            preserved(reservationId, operationId, e);
        }
    }

    private void releaseQuietly(UUID userId, UUID reservationId) {
        try {
            quota.releaseUnused(userId, reservationId);
        } catch (RuntimeException e) {
            // The reaper releases it after the TTL.
            log.error("AI quota release failed for reservation {}: {}", reservationId, e.getClass().getSimpleName());
        }
    }

    private static void preserved(UUID reservationId, UUID operationId, RuntimeException e) {
        // NOT settled and NOT released: the reservation and the stored usage events remain for recovery (reaper / ledger refresh).
        log.error("AI quota settlement failed; reservation {} (operation {}) preserved for recovery: {}",
                reservationId, operationId, e.getClass().getSimpleName());
    }

    /** Provider cost of every stored attempt of the operation; null when any attempt's cost is unknown (never zero-filled). */
    private BigDecimal operationCostOrNull(UUID userId, UUID operationId) {
        try {
            List<Object[]> rows = events.operationCost(userId, operationId);
            if (rows == null || rows.isEmpty()) return null;
            Object[] r = rows.get(0);
            long unknown = r[1] == null ? 0 : ((Number) r[1]).longValue();
            if (unknown > 0) return null;
            return r[0] == null ? BigDecimal.ZERO : (r[0] instanceof BigDecimal b ? b : new BigDecimal(r[0].toString()));
        } catch (RuntimeException e) {
            return null; // metadata only: the ledger is derived from the events themselves
        }
    }

    private static Long asLong(Integer v) {
        return v == null ? null : v.longValue();
    }
}
