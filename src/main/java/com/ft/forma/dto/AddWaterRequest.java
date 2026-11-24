package com.ft.forma.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

public class AddWaterRequest {

    @NotNull
    @Positive
    @DecimalMax(NutritionLimits.MAX_WATER_ML)
    @Digits(integer = 8, fraction = 2)
    private BigDecimal waterMl;

    public BigDecimal getWaterMl() { return waterMl; }
    public void setWaterMl(BigDecimal waterMl) { this.waterMl = waterMl; }
}