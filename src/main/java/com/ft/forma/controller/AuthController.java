package com.ft.forma.controller;

import com.ft.forma.dto.*;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.AuthService;
import com.ft.forma.service.EmailVerificationService;
import com.ft.forma.service.PasswordResetService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final EmailVerificationService emailVerificationService;
    private final PasswordResetService passwordResetService;

    public AuthController(AuthService authService, EmailVerificationService emailVerificationService,
                          PasswordResetService passwordResetService) {
        this.authService = authService;
        this.emailVerificationService = emailVerificationService;
        this.passwordResetService = passwordResetService;
    }

    @PostMapping("/signup")
    public ResponseEntity<AuthResponse> signup(
            @Valid @RequestBody SignupRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(authService.register(request));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(
            @Valid @RequestBody LoginRequest request
    ) {
        return ResponseEntity.ok(authService.login(request));
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(
            @Valid @RequestBody RefreshTokenRequest request
    ) {
        return ResponseEntity.ok(
                authService.refresh(request.getRefreshToken())
        );
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @Valid @RequestBody LogoutRequest request
    ) {
        authService.logout(request.getRefreshToken());
        return ResponseEntity.noContent().build();
    }

    /** Public. Consumes the six-digit code mailed at signup / resend. */
    @PostMapping("/verify-email")
    public ResponseEntity<EmailVerificationDtos.VerifyEmailResponse> verifyEmail(
            @Valid @RequestBody EmailVerificationDtos.VerifyEmailRequest request
    ) {
        emailVerificationService.verify(request.getEmail(), request.getCode());
        return ResponseEntity.ok(new EmailVerificationDtos.VerifyEmailResponse(
                true, "Your email has been verified."));
    }

    /** Public. Same answer for any email; a code is only sent to an existing, unverified account. */
    @PostMapping("/resend-verification")
    public ResponseEntity<EmailVerificationDtos.ResendVerificationResponse> resendVerification(
            @Valid @RequestBody EmailVerificationDtos.ResendVerificationRequest request
    ) {
        emailVerificationService.resend(request.getEmail());
        return ResponseEntity.ok(new EmailVerificationDtos.ResendVerificationResponse(
                "If this account is waiting for verification, a new code has been sent.",
                emailVerificationService.resendCooldownSeconds()));
    }

    /** Public. Same answer for any email; a code is only sent to an existing, email-verified account. */
    @PostMapping("/forgot-password")
    public ResponseEntity<PasswordResetDtos.ForgotPasswordResponse> forgotPassword(
            @Valid @RequestBody PasswordResetDtos.ForgotPasswordRequest request
    ) {
        passwordResetService.requestReset(request.getEmail());
        return ResponseEntity.ok(new PasswordResetDtos.ForgotPasswordResponse(
                "If an account exists for this email, a password reset code has been sent.",
                passwordResetService.resendCooldownSeconds(),
                passwordResetService.codeTtlSeconds(),
                passwordResetService.resendCooldownSeconds()));
    }

    /** Public. Consumes the six-digit reset code and sets the new password; the account's sessions are signed out. */
    @PostMapping("/reset-password")
    public ResponseEntity<PasswordResetDtos.ResetPasswordResponse> resetPassword(
            @Valid @RequestBody PasswordResetDtos.ResetPasswordRequest request
    ) {
        passwordResetService.resetPassword(request.getEmail(), request.getCode(), request.getNewPassword());
        return ResponseEntity.ok(new PasswordResetDtos.ResetPasswordResponse(
                true, "Your password has been reset. Please log in with your new password."));
    }

    /** Signed in only. Returns a new token pair; every earlier refresh token is revoked. */
    @PostMapping("/change-password")
    public ResponseEntity<AuthResponse> changePassword(
            @Valid @RequestBody ChangePasswordRequest request
    ) {
        return ResponseEntity.ok(authService.changePassword(
                CurrentUser.id(), request.getCurrentPassword(), request.getNewPassword()));
    }

    @GetMapping("/me")
    public ResponseEntity<UserDto> me() {
        return ResponseEntity.ok(authService.me(CurrentUser.id()));
    }
}
