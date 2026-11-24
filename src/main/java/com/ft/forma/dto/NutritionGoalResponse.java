package com.ft.forma.dto;

import java.math.BigDecimal;

public class NutritionGoalResponse {

    private final BigDecimal fatGrams;
    private final BigDecimal carbsGrams;
    private final BigDecimal proteinGrams;
    private final BigDecimal waterMl;

    public NutritionGoalResponse(
            BigDecimal fatGrams,
            BigDecimal carbsGrams,
            BigDecimal proteinGrams,
            BigDecimal waterMl
    ) {
        this.fatGrams = fatGrams;
        this.carbsGrams = carbsGrams;
        this.proteinGrams = proteinGrams;
        this.waterMl = waterMl;
    }

    public BigDecimal getFatGrams() {
        return fatGrams;
    }

    public BigDecimal getCarbsGrams() {
        return carbsGrams;
    }

    public BigDecimal getProteinGrams() {
        return proteinGrams;
    }

    public BigDecimal getWaterMl() {
        return waterMl;
    }
}