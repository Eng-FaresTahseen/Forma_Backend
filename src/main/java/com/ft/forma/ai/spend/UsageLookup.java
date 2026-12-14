package com.ft.forma.ai.spend;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/** Reads the cost the 3B-2 recorder stored for an attempt; used to recover abandoned reservations. */
@FunctionalInterface
public interface UsageLookup {

    /** costStatus is a CostResult.Status name, or null when the event was stored without a cost. */
    record RecordedCost(String costStatus, BigDecimal costUsd) {}

    Optional<RecordedCost> find(UUID operationId, int attemptSeq);
}
