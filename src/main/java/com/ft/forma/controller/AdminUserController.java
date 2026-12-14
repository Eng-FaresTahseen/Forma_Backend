package com.ft.forma.controller;


import com.ft.forma.dto.SubscriptionManagementDtos.PlanTermBody;
import com.ft.forma.dto.SubscriptionManagementDtos.TermChangeView;
import com.ft.forma.dto.AdminAnalyticsDtos.*;
import com.ft.forma.dto.SubscriptionDtos.SubscriptionChangeBody;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.AdminAnalyticsService;
import com.ft.forma.service.SubscriptionService;
import com.ft.forma.service.SubscriptionService.AdminUserSubscriptionView;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.UUID;

/** Paginated user management and manual subscription changes. ADMIN-only (/api/admin/**). */
@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController {

    private final AdminAnalyticsService analytics;
    private final SubscriptionService subscriptions;

    public AdminUserController(AdminAnalyticsService analytics, SubscriptionService subscriptions) {
        this.analytics = analytics;
        this.subscriptions = subscriptions;
    }

    @GetMapping
    public AdminUserPage list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String plan,
            @RequestParam(required = false) String subscription,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate registeredFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate registeredTo,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String dir) {
        return analytics.users(page, size, q, plan, subscription, role, registeredFrom, registeredTo, sort, dir);
    }

    @GetMapping("/{userId}")
    public AdminUserDetail detail(@PathVariable UUID userId) {
        return analytics.userDetail(userId);
    }

    @GetMapping("/{userId}/usage")
    public UserUsage usage(@PathVariable UUID userId, @RequestParam(required = false) Integer days) {
        return analytics.userUsage(userId, days);
    }

    @PutMapping("/{userId}/subscription")
    public AdminUserSubscriptionView changeSubscription(@PathVariable UUID userId,
                                                        @Valid @RequestBody SubscriptionChangeBody body) {
        return subscriptions.changeSubscription(CurrentUser.id(), userId, body);
    }

    /** MONTHLY / ANNUAL Forma Pro with the catalogue price, through the central activation service (replaces an active term). */
    @PostMapping("/{userId}/subscription/activate-term")
    public TermChangeView activateTerm(@PathVariable UUID userId, @Valid @RequestBody PlanTermBody body) {
        return subscriptions.activateTerm(CurrentUser.id(), userId, body);
    }

    /** Switch an active subscription to another plan / interval (no proration; 409 when unchanged). */
    @PostMapping("/{userId}/subscription/change-plan")
    public TermChangeView changePlan(@PathVariable UUID userId, @Valid @RequestBody PlanTermBody body) {
        return subscriptions.changePlan(CurrentUser.id(), userId, body);
    }
}
