package com.ft.forma.ai.config;

import com.ft.forma.entity.common.AiModelPrice;
import com.ft.forma.repository.common.AiModelPriceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Inserts the verified default price versions that are missing (idempotent, never updates an
 * existing row). Only models whose price was verified on an official page are listed:
 * Groq llama-3.1-8b-instant / llama-3.3-70b-versatile have NO public price on Groq's docs
 * (listed "ContactSales") and gemini-3.5-flash was not verified, so they stay UNKNOWN until a
 * verified price version is inserted. See docs/AI_COST_ACCOUNTING_3B2.md.
 */
@Component
public class AiPriceSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AiPriceSeeder.class);
    static final String VERSION = "2026-12-13";
    private static final LocalDate VERIFIED = LocalDate.of(2026, 12, 13);
    private static final Instant FROM = Instant.parse("2026-12-13T00:00:00Z");

    private final AiModelPriceRepository repository;

    public AiPriceSeeder(AiModelPriceRepository repository) {
        this.repository = repository;
    }

    static List<AiModelPrice> defaults() {
        return List.of(
                new AiModelPrice("GEMINI", "gemini-3.5-flash-lite", VERSION,
                        new BigDecimal("0.30"), new BigDecimal("0.03"), null, new BigDecimal("2.50"),
                        "USD", FROM, null, "https://ai.google.dev/gemini-api/docs/pricing", VERIFIED, true,
                        "Paid standard tier; output includes thinking; cache storage fee not modelled. A free tier exists: if the key is free-tier the real spend is 0, this is the upper bound."),
                new AiModelPrice("OPENROUTER", "meta-llama/llama-3.3-70b-instruct:free", VERSION,
                        BigDecimal.ZERO, null, null, BigDecimal.ZERO,
                        "USD", FROM, null, "https://openrouter.ai/meta-llama/llama-3.3-70b-instruct:free", VERIFIED, true,
                        "Listed Free ($0/$0) by OpenRouter. Explicit zero price; usage.cost still takes precedence when returned."));
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            for (AiModelPrice p : defaults()) {
                if (!repository.existsByProviderAndModelAndVersion(p.getProvider(), p.getModel(), p.getVersion())) {
                    repository.save(p);
                }
            }
        } catch (RuntimeException e) {
            log.warn("Could not seed AI model prices: {}", e.getClass().getSimpleName()); // prices stay UNKNOWN
        }
    }
}
