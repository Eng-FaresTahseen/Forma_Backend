package com.ft.forma.controller;

import com.ft.forma.dto.AuthResponse;
import com.ft.forma.dto.GoogleSignInRequest;
import com.ft.forma.service.GoogleSignInService;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class GoogleAuthController {

    private final GoogleSignInService googleSignInService;

    public GoogleAuthController(GoogleSignInService googleSignInService) {
        this.googleSignInService = googleSignInService;
    }

    /** Public. Same response body as login. */
    @PostMapping("/google")
    public ResponseEntity<AuthResponse> google(@Valid @RequestBody GoogleSignInRequest request) {
        return ResponseEntity.ok(googleSignInService.signIn(request.getIdToken()));
    }
}
