package com.ft.forma.dto;

import com.ft.forma.dto.CoachDtos.ResponseType;

/** Response of POST /api/coach/food-analysis (Milestone 2B). */
public final class FoodAnalysisDtos {

    private FoodAnalysisDtos() {}

    /**
     * Same shape idea as ChatResponse: type is always FOOD_ANALYSIS, data the validated estimate,
     * reply a readable plain-text version. remaining / dailyLimit are the IMAGE quota (not the chat
     * quota). Nothing is saved: the app shows the estimate, the user corrects it, and only then
     * saves through the existing nutrition API.
     */
    public record FoodAnalysisResponse(
            String reply,
            String plan,
            int remaining,
            int dailyLimit,
            ResponseType type,
            StructuredDtos.FoodAnalysisData data
    ) {}

    /** GET /api/coach/food-analysis/usage. */
    public record ImageUsageResponse(String plan, int remaining, int dailyLimit) {}
}
