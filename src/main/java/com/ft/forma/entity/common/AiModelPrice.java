package com.ft.forma.entity.common;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Versioned USD price of a provider model (per 1,000,000 tokens). Append-only by convention:
 * to change a price, set effective_to on the old row and insert a new version. Seeded
 * idempotently at startup (see AiPriceSeeder) and by db/migrations/011.
 */
@Entity
@Table(name = "ai_model_price",
        uniqueConstraints = @UniqueConstraint(name = "uk_ai_model_price_version", columnNames = {"provider", "model", "version"}))
public class AiModelPrice {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "provider", length = 16, nullable = false) private String provider;
    @Column(name = "model", length = 120, nullable = false) private String model;
    @Column(name = "version", length = 40, nullable = false) private String version;
    @Column(name = "input_per_1m", precision = 20, scale = 8, nullable = false) private BigDecimal inputPer1m;
    @Column(name = "cached_input_per_1m", precision = 20, scale = 8) private BigDecimal cachedInputPer1m;
    @Column(name = "vision_input_per_1m", precision = 20, scale = 8) private BigDecimal visionInputPer1m;
    @Column(name = "output_per_1m", precision = 20, scale = 8, nullable = false) private BigDecimal outputPer1m;
    @Column(name = "currency", length = 3, nullable = false) private String currency;
    @Column(name = "effective_from", nullable = false) private Instant effectiveFrom;
    @Column(name = "effective_to") private Instant effectiveTo;
    @Column(name = "source_url", length = 300) private String sourceUrl;
    @Column(name = "verified_on") private LocalDate verifiedOn;
    @Column(name = "enabled", nullable = false) private boolean enabled;
    @Column(name = "notes", length = 300) private String notes;

    protected AiModelPrice() {}

    public AiModelPrice(String provider, String model, String version, BigDecimal inputPer1m,
                        BigDecimal cachedInputPer1m, BigDecimal visionInputPer1m, BigDecimal outputPer1m,
                        String currency, Instant effectiveFrom, Instant effectiveTo, String sourceUrl,
                        LocalDate verifiedOn, boolean enabled, String notes) {
        this.provider = provider; this.model = model; this.version = version;
        this.inputPer1m = inputPer1m; this.cachedInputPer1m = cachedInputPer1m;
        this.visionInputPer1m = visionInputPer1m; this.outputPer1m = outputPer1m;
        this.currency = currency; this.effectiveFrom = effectiveFrom; this.effectiveTo = effectiveTo;
        this.sourceUrl = sourceUrl; this.verifiedOn = verifiedOn; this.enabled = enabled; this.notes = notes;
    }

    public UUID getId() { return id; }
    public String getProvider() { return provider; }
    public String getModel() { return model; }
    public String getVersion() { return version; }
    public BigDecimal getInputPer1m() { return inputPer1m; }
    public BigDecimal getCachedInputPer1m() { return cachedInputPer1m; }
    public BigDecimal getVisionInputPer1m() { return visionInputPer1m; }
    public BigDecimal getOutputPer1m() { return outputPer1m; }
    public String getCurrency() { return currency; }
    public Instant getEffectiveFrom() { return effectiveFrom; }
    public Instant getEffectiveTo() { return effectiveTo; }
    public String getSourceUrl() { return sourceUrl; }
    public LocalDate getVerifiedOn() { return verifiedOn; }
    public boolean isEnabled() { return enabled; }
    public String getNotes() { return notes; }
}
