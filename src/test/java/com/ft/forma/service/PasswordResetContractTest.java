package com.ft.forma.service;

import com.ft.forma.dto.ErrorResponse;
import com.ft.forma.dto.PasswordResetDtos;
import com.ft.forma.exception.GlobalExceptionHandler;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** The public contract: request validation, the error body, the SQL migration and the route configuration. */
class PasswordResetContractTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private static PasswordResetDtos.ResetPasswordRequest reset(String email, String code, String password) {
        var r = new PasswordResetDtos.ResetPasswordRequest();
        r.setEmail(email);
        r.setCode(code);
        r.setNewPassword(password);
        return r;
    }

    @Test
    void codeMustBeExactlySixAsciiDigits() {
        assertTrue(validator.validate(reset("sam@example.com", "042917", "NewSecurePassword123")).isEmpty());
        for (String bad : new String[]{"12345", "1234567", "abcdef", "12 345", "12345a", "", " ", null,
                "\u0661\u0662\u0663\u0664\u0665\u0666" /* Arabic-Indic digits */}) {
            assertFalse(validator.validate(reset("sam@example.com", bad, "NewSecurePassword123")).isEmpty(), "accepted: " + bad);
        }
    }

    @Test
    void newPasswordFollowsTheRegistrationPolicy() {
        assertTrue(validator.validate(reset("sam@example.com", "042917", "12345678")).isEmpty());
        for (String bad : new String[]{"1234567", "", "        ", null}) {
            assertFalse(validator.validate(reset("sam@example.com", "042917", bad)).isEmpty(), "accepted: " + bad);
        }
    }

    @Test
    void emailIsRequiredAndMustLookLikeAnEmail() {
        assertFalse(validator.validate(reset("not-an-email", "042917", "NewSecurePassword123")).isEmpty());
        assertFalse(validator.validate(reset(null, "042917", "NewSecurePassword123")).isEmpty());
        var f = new PasswordResetDtos.ForgotPasswordRequest();
        assertFalse(validator.validate(f).isEmpty());
        f.setEmail("not-an-email");
        assertFalse(validator.validate(f).isEmpty());
        f.setEmail("sam@example.com");
        assertTrue(validator.validate(f).isEmpty());
    }

    @Test
    void requestBodiesHaveNoPrivilegedProperty() {
        Set<String> forbidden = Set.of("role", "roles", "admin", "isadmin", "authority", "authorities", "plan",
                "subscription", "subscriptionplan", "subscriptionexpiresat", "premium", "ispremium", "userid",
                "emailverified", "verified");
        for (Class<?> type : List.of(PasswordResetDtos.ForgotPasswordRequest.class, PasswordResetDtos.ResetPasswordRequest.class)) {
            for (Field f : type.getDeclaredFields()) {
                assertFalse(forbidden.contains(f.getName().toLowerCase(Locale.ROOT)), type.getSimpleName() + "." + f.getName());
            }
            for (Method m : type.getDeclaredMethods()) {
                if (m.getName().startsWith("set") && m.getName().length() > 3) {
                    assertFalse(forbidden.contains(m.getName().substring(3).toLowerCase(Locale.ROOT)), m.getName());
                }
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void refusalUsesTheUsualBodyWithAStableCode() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler(mock(ObjectProvider.class));

        ResponseEntity<ErrorResponse> response = handler.handlePasswordReset(PasswordResetException.invalidCode());

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("PASSWORD_RESET_CODE_INVALID", response.getBody().getCode());
        assertEquals(400, response.getBody().getStatus());
        assertNotNull(response.getBody().getMessage());
    }

    @Test
    void migrationIsForwardOnlyIdempotentAndOnlyAddsTheChallengeTable() throws IOException {
        String sql = Files.readString(Path.of("db/migrations/023_password_reset_challenge.sql"));
        String code = sql.lines().filter(l -> !l.trim().startsWith("--")).reduce("", (a, b) -> a + "\n" + b)
                .toLowerCase(Locale.ROOT);

        assertTrue(code.contains("create table if not exists password_reset_challenge"));
        assertTrue(code.contains("create index if not exists"));
        assertTrue(code.contains("user_id           uuid        not null unique references users (id) on delete cascade"));
        for (String forbiddenStatement : new String[]{"drop ", "delete from", "truncate", "update ", "alter table", "insert "}) {
            assertFalse(code.contains(forbiddenStatement), "migration must not contain: " + forbiddenStatement);
        }
        assertFalse(code.contains("email_verification"), "must not touch the email verification table");
    }

    @Test
    void bothRoutesArePublicInTheSecurityConfig_andNotBlockedForUnverifiedTokens() throws IOException {
        String security = Files.readString(Path.of("src/main/java/com/ft/forma/config/SecurityConfig.java"));
        String permitAll = security.substring(security.indexOf("HttpMethod.POST"), security.indexOf(".permitAll()"));
        assertTrue(permitAll.contains("\"/api/auth/forgot-password\""));
        assertTrue(permitAll.contains("\"/api/auth/reset-password\""));
        assertFalse(permitAll.contains("authenticated"));
    }
}
