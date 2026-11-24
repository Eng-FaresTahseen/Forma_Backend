package com.ft.forma.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public class NutritionLogResponse {

    private final LocalDate logDate;
    private final BigDecimal fatGrams;
    private final BigDecimal carbsGrams;
    private final BigDecimal proteinGrams;
    private final BigDecimal waterMl;

    public NutritionLogResponse(
            LocalDate logDate,
            BigDecimal fatGrams,
            BigDecimal carbsGrams,
            BigDecimal proteinGrams,
            BigDecimal waterMl
    ) {
        this.logDate = logDate;
        this.fatGrams = fatGrams;
        this.carbsGrams = carbsGrams;
        this.proteinGrams = proteinGrams;
        this.waterMl = waterMl;
    }

    public LocalDate getLogDate() { return logDate; }
    public BigDecimal getFatGrams() { return fatGrams; }
    public BigDecimal getCarbsGrams() { return carbsGrams; }
    public BigDecimal getProteinGrams() { return proteinGrams; }
    public BigDecimal getWaterMl() { return waterMl; }
}