package com.ft.forma.ai.config;

import com.ft.forma.ai.cost.ModelPrice;
import com.ft.forma.ai.cost.PricingCatalogue;
import com.ft.forma.entity.common.AiModelPrice;
import com.ft.forma.repository.common.AiModelPriceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.Optional;

/** Reads price versions from PostgreSQL. A lookup failure means "unknown", never "free". */
@Component
public class JpaPricingCatalogue implements PricingCatalogue {

    private static final Logger log = LoggerFactory.getLogger(JpaPricingCatalogue.class);
    private final AiModelPriceRepository repository;

    public JpaPricingCatalogue(AiModelPriceRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<ModelPrice> find(String provider, String model, Instant at) {
        try {
            return repository.findByProviderAndModelAndEnabledTrue(provider, model).stream()
                    .map(JpaPricingCatalogue::toPrice)
                    .filter(p -> p.activeAt(at))
                    .max(Comparator.comparing(ModelPrice::effectiveFrom));
        } catch (RuntimeException e) {
            log.warn("Price lookup failed: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static ModelPrice toPrice(AiModelPrice e) {
        return new ModelPrice(e.getProvider(), e.getModel(), e.getVersion(), e.getInputPer1m(),
                e.getCachedInputPer1m(), e.getVisionInputPer1m(), e.getOutputPer1m(), e.getCurrency(),
                e.getEffectiveFrom(), e.getEffectiveTo(), e.getSourceUrl(), e.getVerifiedOn(), e.isEnabled());
    }
}
