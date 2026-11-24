package com.ft.forma.controller;

import com.ft.forma.dto.NutritionSummaryResponse;
import com.ft.forma.service.NutritionSummaryService;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/nutrition/summary")
public class NutritionSummaryController {

    private final NutritionSummaryService summaryService;

    public NutritionSummaryController(NutritionSummaryService summaryService) {
        this.summaryService = summaryService;
    }

    @GetMapping
    public ResponseEntity<NutritionSummaryResponse> getSummary(
            Authentication authentication,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(summaryService.getSummary(userId, date));
    }
}