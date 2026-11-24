package com.ft.forma.dto;

import java.math.BigDecimal;

public final class NutritionLimits {

    public static final String MAX_GRAMS = "5000";
    public static final String MAX_WATER_ML = "20000";

    public static final BigDecimal MAX_GRAMS_VALUE = new BigDecimal(MAX_GRAMS);
    public static final BigDecimal MAX_WATER_ML_VALUE = new BigDecimal(MAX_WATER_ML);

    private NutritionLimits() {}
}