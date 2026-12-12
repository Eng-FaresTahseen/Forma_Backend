package com.ft.forma.controller;

import com.ft.forma.dto.SubscriptionDtos.*;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.SubscriptionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * A signed-in user's own Forma Pro requests. The owner is always CurrentUser.id(); no user id, plan or
 * status is ever read from the request.
 */
@RestController
@RequestMapping("/api/subscription-requests")
public class SubscriptionRequestController {

    private final SubscriptionService service;

    public SubscriptionRequestController(SubscriptionService service) {
        this.service = service;
    }

    /** The body is optional ({} or empty). */
    @PostMapping
    public ResponseEntity<MyRequestView> create(@Valid @RequestBody(required = false) CreateRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.submit(CurrentUser.id(), body == null ? null : body.message()));
    }

    @GetMapping
    public PageOf<MyRequestView> mine(@RequestParam(required = false) Integer page,
                                      @RequestParam(required = false) Integer size) {
        return service.listMine(CurrentUser.id(), page, size);
    }

    @GetMapping("/{requestId}")
    public MyRequestView get(@PathVariable UUID requestId) {
        return service.getMine(CurrentUser.id(), requestId);
    }

    @PostMapping("/{requestId}/cancel")
    public MyRequestView cancel(@PathVariable UUID requestId) {
        return service.cancelMine(CurrentUser.id(), requestId);
    }
}
