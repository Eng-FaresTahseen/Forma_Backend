package com.ft.forma.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public class NutritionSummaryResponse {

    private final LocalDate date;
    private final NutritionGoalResponse goal;
    private final NutritionLogResponse consumed;
    private final NutritionGoalResponse remaining;
    private final BigDecimal goalCalories;
    private final BigDecimal consumedCalories;
    private final BigDecimal remainingCalories;

    public NutritionSummaryResponse(
            LocalDate date,
            NutritionGoalResponse goal,
            NutritionLogResponse consumed,
            NutritionGoalResponse remaining,
            BigDecimal goalCalories,
            BigDecimal consumedCalories,
            BigDecimal remainingCalories
    ) {
        this.date = date;
        this.goal = goal;
        this.consumed = consumed;
        this.remaining = remaining;
        this.goalCalories = goalCalories;
        this.consumedCalories = consumedCalories;
        this.remainingCalories = remainingCalories;
    }

    public LocalDate getDate() { return date; }
    public NutritionGoalResponse getGoal() { return goal; }
    public NutritionLogResponse getConsumed() { return consumed; }
    public NutritionGoalResponse getRemaining() { return remaining; }
    public BigDecimal getGoalCalories() { return goalCalories; }
    public BigDecimal getConsumedCalories() { return consumedCalories; }
    public BigDecimal getRemainingCalories() { return remainingCalories; }
}