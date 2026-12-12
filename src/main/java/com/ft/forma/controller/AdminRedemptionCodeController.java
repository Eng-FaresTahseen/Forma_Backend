package com.ft.forma.controller;

import com.ft.forma.dto.RedemptionCodeDtos.*;
import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.RedemptionCodeService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Forma Pro redemption-code management. ADMIN-only through SecurityConfig (/api/admin/**); the service re-checks the
 * DB role. The create response carries the raw code (once) and is marked no-store. It is deliberately NOT idempotent
 * through Idempotency-Key: that facility persists the response body, which would store the raw code.
 */
@RestController
@RequestMapping("/api/admin/redemption-codes")
public class AdminRedemptionCodeController {

    private final RedemptionCodeService service;

    public AdminRedemptionCodeController(RedemptionCodeService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<CreatedCodeView> create(@Valid @RequestBody CreateCodeRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(service.create(CurrentUser.id(), body));
    }

    @GetMapping
    public PageOf<CodeView> list(@RequestParam(required = false) String status,
                                 @RequestParam(required = false) Integer page,
                                 @RequestParam(required = false) Integer size) {
        return service.list(CurrentUser.id(), status, page, size);
    }

    @GetMapping("/{id}")
    public CodeView get(@PathVariable UUID id) {
        return service.get(CurrentUser.id(), id);
    }

    @PostMapping("/{id}/revoke")
    public CodeView revoke(@PathVariable UUID id) {
        return service.revoke(CurrentUser.id(), id);
    }
}
