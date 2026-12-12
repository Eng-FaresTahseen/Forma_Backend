package com.ft.forma.controller;

import com.ft.forma.dto.AdminAnalyticsDtos.*;
import com.ft.forma.service.AdminAnalyticsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

/** Dashboard and analytics (Milestone 2C-3). ADMIN-only through the /api/admin/** rule in SecurityConfig. */
@RestController
@RequestMapping("/api/admin")
public class AdminDashboardController {

    private final AdminAnalyticsService service;

    public AdminDashboardController(AdminAnalyticsService service) {
        this.service = service;
    }

    @GetMapping("/dashboard/summary")
    public DashboardSummary summary(@RequestParam(required = false) Integer days) {
        return service.dashboard(days);
    }

    @GetMapping("/analytics/ai")
    public AiAnalytics ai(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String provider,
            @RequestParam(required = false) String model,
            @RequestParam(required = false) String plan,
            @RequestParam(required = false) String feature,
            @RequestParam(required = false) String capability,
            @RequestParam(required = false) Boolean success,
            @RequestParam(required = false) String failureKind) {
        return service.ai(from, to, provider, model, plan, feature, capability, success, failureKind);
    }

    @GetMapping("/analytics/registrations")
    public RegistrationAnalytics registrations(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String granularity) {
        return service.registrations(from, to, granularity);
    }
}
