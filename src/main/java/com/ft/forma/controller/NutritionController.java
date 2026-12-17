package com.ft.forma.controller;

import com.ft.forma.dto.NutritionDtos.*;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.NutritionService;

import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/nutrition")
public class NutritionController {

    private static final String KEY = "Idempotency-Key";

    private final NutritionService nutritionService;
    private final com.ft.forma.service.MealEstimateService mealEstimates;

    public NutritionController(NutritionService nutritionService,
                               com.ft.forma.service.MealEstimateService mealEstimates) {
        this.nutritionService = nutritionService;
        this.mealEstimates = mealEstimates;
    }

    /** AI estimate of one meal described in words. Saves nothing. */
    @PostMapping("/estimate")
    public MealEstimateResponse estimate(@Valid @RequestBody MealEstimateRequest request) {
        return mealEstimates.estimate(CurrentUser.id(), request.description());
    }

    @GetMapping("/summary")
    public SummaryDto summary(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date
    ) {
        return nutritionService.summary(CurrentUser.id(), date);
    }

    /** ADDS the macros to the day. */
    @PostMapping("/logs")
    public DayTotalsDto addFood(
            @Valid @RequestBody FoodLogRequest request,
            @RequestHeader(value = KEY, required = false) String key
    ) {
        return nutritionService.addFood(CurrentUser.id(), request, key);
    }

    /** Resets the day's macros to 0 (water is kept). */
    @DeleteMapping("/logs")
    public DayTotalsDto resetFood(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestHeader(value = KEY, required = false) String key
    ) {
        return nutritionService.resetFood(CurrentUser.id(), date, key);
    }

    /** ADDS water to the day. */
    @PostMapping("/water")
    public DayTotalsDto addWater(
            @Valid @RequestBody WaterRequest request,
            @RequestHeader(value = KEY, required = false) String key
    ) {
        return nutritionService.addWater(CurrentUser.id(), request, key);
    }
}
