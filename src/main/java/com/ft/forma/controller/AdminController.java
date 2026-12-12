package com.ft.forma.controller;

import com.ft.forma.dto.AdminDtos.AdminMeResponse;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.AdminService;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Everything under /api/admin/** is ADMIN-only; SecurityConfig enforces it before any method here runs.
 * Later milestones add their admin routes to this prefix and inherit the rule.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminService adminService;

    public AdminController(AdminService adminService) {
        this.adminService = adminService;
    }

    /** The signed-in administrator. A USER gets 403, an anonymous caller 401. */
    @GetMapping("/me")
    public ResponseEntity<AdminMeResponse> me() {
        return ResponseEntity.ok(adminService.me(CurrentUser.id()));
    }
}
