package com.ft.forma.controller;

import com.ft.forma.dto.ProfileDtos.*;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.ProfileService;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/profile")
public class ProfileController {

    private final ProfileService profileService;

    public ProfileController(ProfileService profileService) {
        this.profileService = profileService;
    }

    /** 404 until onboarding is done. */
    @GetMapping("/me")
    public ResponseEntity<ProfileDto> me() {
        return ResponseEntity.ok(profileService.me(CurrentUser.id()));
    }

    @PutMapping("/target-weight")
    public ResponseEntity<ProfileDto> setTargetWeight(
            @Valid @RequestBody TargetWeightRequest request
    ) {
        return ResponseEntity.ok(profileService.setTargetWeight(CurrentUser.id(), request.targetWeightKg()));
    }

    @PostMapping("/onboarding")
    public ResponseEntity<OnboardingResponse> onboarding(
            @Valid @RequestBody OnboardingRequest request
    ) {
        return ResponseEntity.ok(profileService.onboard(CurrentUser.id(), request));
    }
}
