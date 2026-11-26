package com.ft.forma.controller;

import com.ft.forma.dto.ProgressDtos.*;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.ProgressService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/progress")
public class ProgressController {

    private final ProgressService progressService;

    public ProgressController(ProgressService progressService) {
        this.progressService = progressService;
    }

    @GetMapping("/overview")
    public ProgressDto overview(
            @RequestParam(defaultValue = "90") int days,
            @RequestParam(defaultValue = "0") int offsetMinutes
    ) {
        return progressService.overview(CurrentUser.id(), days, offsetMinutes);
    }

    @PostMapping("/weight")
    public ResponseEntity<WeightEntryDto> weight(
            @Valid @RequestBody WeightRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(progressService.logWeight(CurrentUser.id(), request, key));
    }
}
