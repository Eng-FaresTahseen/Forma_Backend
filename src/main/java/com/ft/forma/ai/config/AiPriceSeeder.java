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
 * existing row). Prices are versioned snapshots verified against each provider's official pricing
 * page. The Groq GPT-OSS models replace the retired Llama defaults; the old model IDs are not seeded.
 */
@Component
public class AiPriceSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AiPriceSeeder.class);
    // Keep the original Gemini/OpenRouter snapshot dates intact. The new Groq entries have
    // their own version so we do not falsely claim that unrelated provider prices were
    // re-verified when only the Groq model migration was checked.
    static final String VERSION = "2026-12-13";
    private static final LocalDate VERIFIED = LocalDate.of(2026, 12, 13);
    private static final Instant FROM = Instant.parse("2026-12-13T00:00:00Z");
    private static final String GROQ_VERSION = "2026-12-17";
    private static final LocalDate GROQ_VERIFIED = LocalDate.of(2026, 12, 17);
    private static final Instant GROQ_FROM = Instant.parse("2026-12-17T00:00:00Z");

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
                new AiModelPrice("GROQ", "openai/gpt-oss-20b", GROQ_VERSION,
                        new BigDecimal("0.17"), new BigDecimal("0.09"), null, new BigDecimal("0.36"),
                        "USD", GROQ_FROM, null, "https://console.groq.com/docs/model/openai/gpt-oss-20b", GROQ_VERIFIED, true,
                        "Groq developer-tier price per 1M tokens; cached input price included. Verified 2026-12-17."),
                new AiModelPrice("GROQ", "openai/gpt-oss-120b", GROQ_VERSION,
                        new BigDecimal("0.33"), new BigDecimal("0.17"), null, new BigDecimal("0.71"),
                        "USD", GROQ_FROM, null, "https://console.groq.com/docs/model/openai/gpt-oss-120b", GROQ_VERIFIED, true,
                        "Groq developer-tier price per 1M tokens; cached input price included. Verified 2026-12-17."),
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
