package com.ft.forma.ai.cost;

import java.time.Instant;
import java.util.Optional;

/** Looks up the price version that was in force at a moment. Empty = price unknown (never "free"). */
public interface PricingCatalogue {
    Optional<ModelPrice> find(String provider, String model, Instant at);
}
