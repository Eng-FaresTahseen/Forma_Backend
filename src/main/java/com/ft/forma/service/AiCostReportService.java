package com.ft.forma.service;

import com.ft.forma.ai.cost.CostBucket;
import com.ft.forma.repository.common.AiUsageEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * Internal / admin-only provider-spend aggregates (3B-2). Deliberately NOT wired to any user
 * endpoint: per-user cost and provider spend are private. Period is [from, to).
 */
@Service
public class AiCostReportService {

    private final AiUsageEventRepository repository;

    public AiCostReportService(AiUsageEventRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true) public List<CostBucket> byProviderModel(Instant from, Instant to) { return map(repository.costByProviderModel(from, to), true); }
    @Transactional(readOnly = true) public List<CostBucket> byFeature(Instant from, Instant to) { return map(repository.costByFeature(from, to), false); }
    @Transactional(readOnly = true) public List<CostBucket> byUser(Instant from, Instant to) { return map(repository.costByUser(from, to), false); }
    @Transactional(readOnly = true) public List<CostBucket> byDay(Instant from, Instant to) { return map(repository.costByDay(from, to), false); }
    @Transactional(readOnly = true) public List<CostBucket> byMonth(Instant from, Instant to) { return map(repository.costByMonth(from, to), false); }

    /** Totals split by status (actual provider-reported / calculated / unknown counts). */
    @Transactional(readOnly = true)
    public CostBucket total(Instant from, Instant to) {
        List<CostBucket> rows = map(repository.costTotal(from, to), false);
        return rows.isEmpty() ? CostBucket.fromRow(new Object[]{"ALL", 0, null, null, 0, 0, 0, 0}) : rows.get(0);
    }

    /** provider+model rows have two key columns: join them as "PROVIDER:model". */
    private static List<CostBucket> map(List<Object[]> rows, boolean twoKeys) {
        return rows.stream().map(r -> {
            if (!twoKeys) return CostBucket.fromRow(r);
            Object[] shifted = new Object[r.length - 1];
            shifted[0] = r[0] + ":" + r[1];
            System.arraycopy(r, 2, shifted, 1, r.length - 2);
            return CostBucket.fromRow(shifted);
        }).toList();
    }
}
