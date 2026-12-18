package com.ft.forma.dto;

import com.ft.forma.dto.StructuredDtos.WorkoutActionData;
import com.ft.forma.dto.WorkoutDtos.PlanDto;

/** HTTP contracts for user-approved Shafeq actions. */
public final class CoachActionDtos {

    private CoachActionDtos() {}

    /** Returned after confirmation; workoutPlan is null when the action has expired. */
    public record WorkoutActionExecutionResponse(
            WorkoutActionData action,
            PlanDto workoutPlan
    ) {}
}
