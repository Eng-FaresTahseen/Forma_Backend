package com.ft.forma.controller;

import com.ft.forma.dto.CoachDtos.*;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.CoachService;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/coach")
public class CoachController {

    private final CoachService coachService;

    public CoachController(CoachService coachService) {
        this.coachService = coachService;
    }

    @PostMapping("/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest request) {
        return coachService.chat(CurrentUser.id(), request.message(), request.history());
    }

    @GetMapping("/usage")
    public UsageResponse usage() {
        return coachService.usage(CurrentUser.id());
    }
}
