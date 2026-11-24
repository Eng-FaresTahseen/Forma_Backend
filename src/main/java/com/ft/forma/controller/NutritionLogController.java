package com.ft.forma.controller;

import com.ft.forma.dto.AddNutritionRequest;
import com.ft.forma.dto.AddWaterRequest;
import com.ft.forma.dto.NutritionLogResponse;
import com.ft.forma.dto.SetWaterRequest;
import com.ft.forma.service.NutritionLogService;

import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/nutrition/log")
public class NutritionLogController {

    private final NutritionLogService logService;

    public NutritionLogController(NutritionLogService logService) {
        this.logService = logService;
    }

    @GetMapping
    public ResponseEntity<NutritionLogResponse> getLog(
            Authentication authentication,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(logService.getLog(userId, date));
    }

    @PostMapping("/food")
    public ResponseEntity<NutritionLogResponse> addFood(
            Authentication authentication,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody AddNutritionRequest request
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(logService.addFood(userId, date, request));
    }

    @PostMapping("/water")
    public ResponseEntity<NutritionLogResponse> addWater(
            Authentication authentication,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody AddWaterRequest request
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(logService.addWater(userId, date, request));
    }

    @PutMapping("/food")
    public ResponseEntity<NutritionLogResponse> setFood(
            Authentication authentication,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody AddNutritionRequest request
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(logService.setFood(userId, date, request));
    }

    @PutMapping("/water")
    public ResponseEntity<NutritionLogResponse> setWater(
            Authentication authentication,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody SetWaterRequest request
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(logService.setWater(userId, date, request));
    }

    @GetMapping("/history")
    public ResponseEntity<List<NutritionLogResponse>> getHistory(
            Authentication authentication,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(logService.getHistory(userId, from, to));
    }
}