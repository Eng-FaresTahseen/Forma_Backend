package com.ft.forma.dto;

/**
 * Marker for the structured payload of a coach answer (the "data" field). Which record it is
 * follows the response "type": WORKOUT_PLAN -> WorkoutPlanData, NUTRITION_PLAN -> NutritionPlanData.
 * Milestone 2B adds FOOD_ANALYSIS by adding one more implementation; existing ones never change.
 */
public interface CoachData {
}
