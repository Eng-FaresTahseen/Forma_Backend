package com.ft.forma.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Forgot / reset password. Request bodies carry only an email, a code and a password: nothing that could grant access. */
public final class PasswordResetDtos {

    private PasswordResetDtos() {}

    /** POST /api/auth/forgot-password. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ForgotPasswordRequest {
        @NotBlank
        @Email
        private String email;

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
    }

    /** POST /api/auth/reset-password. The password rule is the registration rule (SignupRequest): not blank, 8+ characters. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ResetPasswordRequest {
        @NotBlank
        @Email
        private String email;

        @NotBlank
        @Pattern(regexp = "[0-9]{6}", message = "The code must be 6 digits.")
        private String code;

        @NotBlank
        @Size(min = 8)
        private String newPassword;

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
        public String getCode() { return code; }
        public void setCode(String code) { this.code = code; }
        public String getNewPassword() { return newPassword; }
        public void setNewPassword(String newPassword) { this.newPassword = newPassword; }
    }

    /** Same answer whether or not the email belongs to a verified account. */
    public record ForgotPasswordResponse(String message, long resendCooldownSeconds) {}

    public record ResetPasswordResponse(boolean passwordReset, String message) {}
}
