package com.ft.forma.controller;

import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.dto.SubscriptionManagementDtos.AdminAuditView;
import com.ft.forma.dto.SubscriptionManagementDtos.AdminSubscriptionDetail;
import com.ft.forma.dto.SubscriptionManagementDtos.AdminSubscriptionView;
import com.ft.forma.service.SubscriptionQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Subscription browsing for administrators. ADMIN-only (/api/admin/**). Read-only: every change goes through
 * {@code /api/admin/users/{userId}/subscription...} and the central lifecycle service.
 */
@RestController
@RequestMapping("/api/admin/subscriptions")
public class AdminSubscriptionController {

    private final SubscriptionQueryService service;

    public AdminSubscriptionController(SubscriptionQueryService service) {
        this.service = service;
    }

    @GetMapping
    public PageOf<AdminSubscriptionView> list(@RequestParam(required = false) String status,
                                              @RequestParam(required = false) String plan,
                                              @RequestParam(required = false) UUID userId,
                                              @RequestParam(required = false) String q,
                                              @RequestParam(required = false) Integer page,
                                              @RequestParam(required = false) Integer size) {
        return service.adminList(status, plan, userId, q, page, size);
    }

    @GetMapping("/{subscriptionId}")
    public AdminSubscriptionDetail detail(@PathVariable UUID subscriptionId) {
        return service.adminDetail(subscriptionId);
    }

    @GetMapping("/users/{userId}/audit")
    public PageOf<AdminAuditView> userAudit(@PathVariable UUID userId,
                                            @RequestParam(required = false) Integer page,
                                            @RequestParam(required = false) Integer size) {
        return service.adminUserAudit(userId, page, size);
    }
}
