package com.ft.forma.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Email verification (Session 1). Request bodies carry only an email and a code: nothing that could grant access. */
public final class EmailVerificationDtos {

    private EmailVerificationDtos() {}

    /** POST /api/auth/verify-email. Unknown fields (for example "emailVerified": true) are ignored. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class VerifyEmailRequest {
        @NotBlank
        @Email
        private String email;

        @NotBlank
        @Pattern(regexp = "\\d{6}", message = "The code must be 6 digits.")
        private String code;

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
        public String getCode() { return code; }
        public void setCode(String code) { this.code = code; }
    }

    /** POST /api/auth/resend-verification. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ResendVerificationRequest {
        @NotBlank
        @Email
        private String email;

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
    }

    public record VerifyEmailResponse(boolean emailVerified, String message) {}

    /** Same answer whether or not the email belongs to an account that needs a code. */
    public record ResendVerificationResponse(String message, long resendCooldownSeconds) {}
}
