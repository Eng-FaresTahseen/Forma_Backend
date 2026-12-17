package com.ft.forma.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * POST /api/auth/change-password. No user id: the account is the authenticated one. Deliberately no toString(), so
 * passwords cannot end up in a log. newPassword follows the registration rule (SignupRequest).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ChangePasswordRequest {

    @NotNull
    private String currentPassword;

    @NotBlank
    @Size(min = 8, message = "Use at least 8 characters.")
    private String newPassword;

    public String getCurrentPassword() { return currentPassword; }
    public void setCurrentPassword(String currentPassword) { this.currentPassword = currentPassword; }
    public String getNewPassword() { return newPassword; }
    public void setNewPassword(String newPassword) { this.newPassword = newPassword; }
}
