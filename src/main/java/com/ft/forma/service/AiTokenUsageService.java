package com.ft.forma.service;

import com.ft.forma.dto.CoachDtos.TokenUsageSummary;
import com.ft.forma.repository.common.AiUsageEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Safe per-user token totals for the usage endpoint (3B-1). Own rows only; no provider internals. */
@Service
public class AiTokenUsageService {

    private final AiUsageEventRepository repository;

    public AiTokenUsageService(AiUsageEventRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public TokenUsageSummary summary(UUID userId, Instant from, Instant to) {
        List<Object[]> rows = repository.actualTokenTotals(userId, from, to);
        Object[] r = rows.isEmpty() ? new Object[]{0L, 0L, 0L, 0L} : rows.get(0);
        return new TokenUsageSummary(
                "TODAY", from, to,
                num(r[0]), num(r[1]), num(r[2]), num(r[3]),
                repository.countNonActual(userId, from, to));
    }

    private static long num(Object o) { return o == null ? 0 : ((Number) o).longValue(); }
}
