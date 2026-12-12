package com.ft.forma.controller;

import com.ft.forma.dto.SubscriptionDtos.*;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.SubscriptionService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Review of Forma Pro requests. ADMIN-only (/api/admin/**). */
@RestController
@RequestMapping("/api/admin/subscription-requests")
public class AdminSubscriptionRequestController {

    private final SubscriptionService service;

    public AdminSubscriptionRequestController(SubscriptionService service) {
        this.service = service;
    }

    @GetMapping
    public PageOf<AdminRequestView> list(@RequestParam(required = false) String status,
                                         @RequestParam(required = false) UUID userId,
                                         @RequestParam(required = false) Integer page,
                                         @RequestParam(required = false) Integer size) {
        return service.adminList(status, userId, page, size);
    }

    @GetMapping("/{requestId}")
    public AdminRequestView get(@PathVariable UUID requestId) {
        return service.adminGet(requestId);
    }

    @PostMapping("/{requestId}/approve")
    public AdminRequestView approve(@PathVariable UUID requestId, @Valid @RequestBody ApproveBody body) {
        return service.approve(CurrentUser.id(), requestId, body);
    }

    /** The body is optional ({} or empty): a note is optional. */
    @PostMapping("/{requestId}/reject")
    public AdminRequestView reject(@PathVariable UUID requestId, @Valid @RequestBody(required = false) RejectBody body) {
        return service.reject(CurrentUser.id(), requestId, body);
    }
}
