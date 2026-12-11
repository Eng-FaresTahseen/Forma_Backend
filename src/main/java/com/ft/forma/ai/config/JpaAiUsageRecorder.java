package com.ft.forma.ai.config;

import com.ft.forma.ai.AiUsageRecorder;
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

    public JpaAiUsageRecorder(AiUsageEventRepository repository) {
        this.repository = repository;
    }

    @Override
    public void record(UsageRecord r) {
        try {
            repository.save(new AiUsageEvent(
                    r.userId(),
                    r.plan() == null ? "FREE" : r.plan().name(),
                    r.feature(),
                    r.provider().name(),
                    r.model(),
                    r.capability().name(),
                    r.success(),
                    r.failure() == null ? null : r.failure().name(),
                    r.inputTokens(),
                    r.outputTokens(),
                    r.latencyMs(),
                    r.at()));
        } catch (RuntimeException e) {
            log.warn("Could not store AI usage event: {}", e.getClass().getSimpleName());
        }
    }
}
