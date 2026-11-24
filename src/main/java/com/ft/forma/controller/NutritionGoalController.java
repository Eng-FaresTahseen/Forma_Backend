package com.ft.forma.controller;

import com.ft.forma.dto.NutritionGoalRequest;
import com.ft.forma.dto.NutritionGoalResponse;
import com.ft.forma.service.NutritionGoalService;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/nutrition/goal")
public class NutritionGoalController {

    private final NutritionGoalService goalService;

    public NutritionGoalController(NutritionGoalService goalService) {
        this.goalService = goalService;
    }

    @GetMapping
    public ResponseEntity<NutritionGoalResponse> getGoal(
            Authentication authentication
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(goalService.getGoal(userId));
    }

    @PutMapping
    public ResponseEntity<NutritionGoalResponse> saveGoal(
            Authentication authentication,
            @Valid @RequestBody NutritionGoalRequest request
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(goalService.saveGoal(userId, request));
    }
}