package com.ft.forma.controller;

import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.dto.SubscriptionManagementDtos.EntitlementsView;
import com.ft.forma.dto.SubscriptionManagementDtos.MySubscriptionView;
import com.ft.forma.dto.SubscriptionManagementDtos.UserTermView;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.SubscriptionQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A signed-in user's OWN subscription (Milestone 3C-3D). Read-only. There is deliberately no user id, path variable or body on any
 * method: the owner is always {@link CurrentUser#id()} from the access token, so no request can name another user's data.
 */
@RestController
@RequestMapping("/api/subscription")
public class SubscriptionController {

    private final SubscriptionQueryService service;

    public SubscriptionController(SubscriptionQueryService service) {
        this.service = service;
    }

    /** Effective plan, state, expiry date, current term and the plan's entitlements. */
    @GetMapping
    public MySubscriptionView current() {
        return service.mine(CurrentUser.id());
    }

    /** The entitlements and limits of the effective plan. */
    @GetMapping("/entitlements")
    public EntitlementsView entitlements() {
        return service.myEntitlements(CurrentUser.id());
    }

    /** Past and current terms, newest first. */
    @GetMapping("/history")
    public PageOf<UserTermView> history(@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return service.myHistory(CurrentUser.id(), page, size);
    }
}
