package com.ft.forma.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

public class NutritionGoalRequest {

    @NotNull
    @Positive
    @DecimalMax(NutritionLimits.MAX_GRAMS)
    @Digits(integer = 6, fraction = 2)
    private BigDecimal fatGrams;

    @NotNull
    @Positive
    @DecimalMax(NutritionLimits.MAX_GRAMS)
    @Digits(integer = 6, fraction = 2)
    private BigDecimal carbsGrams;

    @NotNull
    @Positive
    @DecimalMax(NutritionLimits.MAX_GRAMS)
    @Digits(integer = 6, fraction = 2)
    private BigDecimal proteinGrams;

    @NotNull
    @Positive
    @DecimalMax(NutritionLimits.MAX_WATER_ML)
    @Digits(integer = 8, fraction = 2)
    private BigDecimal waterMl;

    public BigDecimal getFatGrams() {
        return fatGrams;
    }

    public void setFatGrams(BigDecimal fatGrams) {
        this.fatGrams = fatGrams;
    }

    public BigDecimal getCarbsGrams() {
        return carbsGrams;
    }

    public void setCarbsGrams(BigDecimal carbsGrams) {
        this.carbsGrams = carbsGrams;
    }

    public BigDecimal getProteinGrams() {
        return proteinGrams;
    }

    public void setProteinGrams(BigDecimal proteinGrams) {
        this.proteinGrams = proteinGrams;
    }

    public BigDecimal getWaterMl() {
        return waterMl;
    }

    public void setWaterMl(BigDecimal waterMl) {
        this.waterMl = waterMl;
    }
}