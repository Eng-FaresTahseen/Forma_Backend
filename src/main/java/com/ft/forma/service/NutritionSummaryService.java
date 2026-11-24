package com.ft.forma.service;

import com.ft.forma.dto.NutritionGoalResponse;
import com.ft.forma.dto.NutritionLogResponse;
import com.ft.forma.dto.NutritionSummaryResponse;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Service
public class NutritionSummaryService {

    private static final BigDecimal KCAL_PER_GRAM_PROTEIN = BigDecimal.valueOf(4);
    private static final BigDecimal KCAL_PER_GRAM_CARBS = BigDecimal.valueOf(4);
    private static final BigDecimal KCAL_PER_GRAM_FAT = BigDecimal.valueOf(9);

    private final NutritionGoalService goalService;
    private final NutritionLogService logService;

    public NutritionSummaryService(
            NutritionGoalService goalService,
            NutritionLogService logService
    ) {
        this.goalService = goalService;
        this.logService = logService;
    }

    @Transactional(readOnly = true)
    public NutritionSummaryResponse getSummary(UUID userId, LocalDate date) {

        NutritionGoalResponse goal = goalService.getGoal(userId);
        NutritionLogResponse consumed = logService.getLog(userId, date);

        NutritionGoalResponse remaining = new NutritionGoalResponse(
                goal.getFatGrams().subtract(consumed.getFatGrams()),
                goal.getCarbsGrams().subtract(consumed.getCarbsGrams()),
                goal.getProteinGrams().subtract(consumed.getProteinGrams()),
                goal.getWaterMl().subtract(consumed.getWaterMl())
        );

        BigDecimal goalCalories = calories(
                goal.getFatGrams(),
                goal.getCarbsGrams(),
                goal.getProteinGrams()
        );

        BigDecimal consumedCalories = calories(
                consumed.getFatGrams(),
                consumed.getCarbsGrams(),
                consumed.getProteinGrams()
        );

        return new NutritionSummaryResponse(
                consumed.getLogDate(),
                goal,
                consumed,
                remaining,
                goalCalories,
                consumedCalories,
                goalCalories.subtract(consumedCalories)
        );
    }

    private BigDecimal calories(
            BigDecimal fat,
            BigDecimal carbs,
            BigDecimal protein
    ) {
        return protein.multiply(KCAL_PER_GRAM_PROTEIN)
                .add(carbs.multiply(KCAL_PER_GRAM_CARBS))
                .add(fat.multiply(KCAL_PER_GRAM_FAT));
    }
}