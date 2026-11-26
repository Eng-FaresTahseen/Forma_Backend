package com.ft.forma.controller;

import com.ft.forma.dto.WorkoutDtos.*;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.WorkoutLogService;
import com.ft.forma.service.WorkoutPlanService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Every POST/PUT/DELETE may carry an Idempotency-Key header: a repeated key
 * returns the original response and changes nothing a second time.
 */
@RestController
@RequestMapping("/api/workout")
public class WorkoutController {

    private static final String KEY = "Idempotency-Key";

    private final WorkoutPlanService planService;
    private final WorkoutLogService logService;

    public WorkoutController(WorkoutPlanService planService, WorkoutLogService logService) {
        this.planService = planService;
        this.logService = logService;
    }

    @GetMapping("/plan")
    public PlanDto plan() {
        return planService.getPlan(CurrentUser.id());
    }

    @PostMapping("/plan/exercises")
    public ResponseEntity<PlanExerciseDto> addExercise(
            @Valid @RequestBody AddExerciseRequest request,
            @RequestHeader(value = KEY, required = false) String key
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(planService.addExercise(CurrentUser.id(), request, key));
    }

    @PutMapping("/plan/exercises/{id}")
    public ResponseEntity<Void> updateExercise(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateExerciseRequest request,
            @RequestHeader(value = KEY, required = false) String key
    ) {
        planService.updateExercise(CurrentUser.id(), id, request, key);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/plan/exercises/{id}")
    public ResponseEntity<Void> deleteExercise(
            @PathVariable UUID id,
            @RequestHeader(value = KEY, required = false) String key
    ) {
        planService.deleteExercise(CurrentUser.id(), id, key);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/plan/days/{dayNumber}/order")
    public ResponseEntity<Void> reorder(
            @PathVariable int dayNumber,
            @Valid @RequestBody ReorderRequest request,
            @RequestHeader(value = KEY, required = false) String key
    ) {
        planService.reorder(CurrentUser.id(), dayNumber, request.entryIds(), key);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/alternatives")
    public List<AlternativeDto> alternatives(
            @RequestParam String exerciseName,
            @RequestParam(required = false) String reason
    ) {
        return planService.alternatives(CurrentUser.id(), exerciseName, reason);
    }

    @PostMapping("/logs")
    public LogResultDto saveLog(
            @Valid @RequestBody SessionLogRequest request,
            @RequestHeader(value = KEY, required = false) String key
    ) {
        return logService.save(CurrentUser.id(), request, key);
    }

    @GetMapping("/stats")
    public StatsDto stats(@RequestParam(defaultValue = "0") int offsetMinutes) {
        return logService.stats(CurrentUser.id(), offsetMinutes);
    }
}
