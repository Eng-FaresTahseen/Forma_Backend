package com.ft.forma.controller;

import com.ft.forma.dto.FaqDtos.*;
import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.entity.faq.FaqCategory;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.FaqService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** FAQ management. ADMIN-only through SecurityConfig (/api/admin/**); the service re-checks the DB role. */
@RestController
@RequestMapping("/api/admin/faq")
public class AdminFaqController {

    private final FaqService service;

    public AdminFaqController(FaqService service) {
        this.service = service;
    }

    @GetMapping
    public PageOf<AdminFaqView> list(@RequestParam(required = false) Boolean active,
                                     @RequestParam(required = false) FaqCategory category,
                                     @RequestParam(required = false) Integer page,
                                     @RequestParam(required = false) Integer size) {
        return service.adminList(CurrentUser.id(), active, category, page, size);
    }

    @GetMapping("/{id}")
    public AdminFaqView get(@PathVariable UUID id) {
        return service.adminGet(CurrentUser.id(), id);
    }

    @PostMapping
    public ResponseEntity<AdminFaqView> create(@Valid @RequestBody CreateFaqRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(CurrentUser.id(), body));
    }

    @PutMapping("/{id}")
    public AdminFaqView update(@PathVariable UUID id, @Valid @RequestBody UpdateFaqRequest body) {
        return service.update(CurrentUser.id(), id, body);
    }

    @PatchMapping("/{id}/active")
    public AdminFaqView setActive(@PathVariable UUID id, @Valid @RequestBody SetActiveRequest body) {
        return service.setActive(CurrentUser.id(), id, body);
    }
}
