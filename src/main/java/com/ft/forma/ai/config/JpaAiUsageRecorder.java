package com.ft.forma.ai.config;

import com.ft.forma.ai.AiUsageRecorder;
import com.ft.forma.ai.TokenUsage;
import com.ft.forma.ai.cost.AiCostCalculator;
import com.ft.forma.ai.cost.PricingCatalogue;
import com.ft.forma.entity.common.AiUsageEvent;
import com.ft.forma.repository.common.AiUsageEventRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Stores usage records in PostgreSQL. A failure to write is logged and swallowed. */
@Component
public class JpaAiUsageRecorder implements AiUsageRecorder {

    private static final Logger log = LoggerFactory.getLogger(JpaAiUsageRecorder.class);

    private final AiUsageEventRepository repository;
    private final AiCostCalculator calculator;

    public JpaAiUsageRecorder(AiUsageEventRepository repository, PricingCatalogue catalogue) {
        this.repository = repository;
        this.calculator = new AiCostCalculator(catalogue);
    }

    @Override
    public void record(UsageRecord r) {
        try {
            // Idempotency: the same (operation, attempt) is stored once. The DB unique key is the
            // final guard if two writers race.
            if (r.operationId() != null && repository.existsByOperationIdAndAttemptSeq(r.operationId(), r.attemptSeq())) {
                return;
            }
            TokenUsage u = r.usage();
            AiUsageEvent event = new AiUsageEvent(
                    r.userId(),
                    r.plan() == null ? "FREE" : r.plan().name(),
                    r.feature(),
                    r.provider().name(),
                    r.model(),
                    r.capability().name(),
                    r.success(),
                    r.failure() == null ? null : r.failure().name(),
                    u.inputOrZero(),   // legacy NOT NULL columns: 0 unless accuracy says otherwise
                    u.outputOrZero(),
                    r.latencyMs(),
                    r.at(),
                    r.operationId(),
                    r.attemptSeq(),
                    r.attemptStatus().name(),
                    u.accuracy().name(),
                    u.totalTokens(),
                    u.cachedInputTokens(),
                    u.resolvedModel(),
                    u.providerRequestId());
            // 3B-2: cost is frozen on the event now (rates snapshot), so later price edits never change it.
            try {
                event.applyCost(calculator.cost(r.provider(), r.model(), r.capability(), r.success(), u, r.at()));
            } catch (RuntimeException costFailure) {
                log.warn("Could not cost AI usage event: {}", costFailure.getClass().getSimpleName()); // stays NULL = uncosted
            }
            repository.save(event);
        } catch (RuntimeException e) {
            log.warn("Could not store AI usage event: {}", e.getClass().getSimpleName());
        }
    }
}
