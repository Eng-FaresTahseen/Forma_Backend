package com.ft.forma.service;

import com.ft.forma.dto.EmailVerificationDtos;
import com.ft.forma.dto.ErrorResponse;
import com.ft.forma.exception.GlobalExceptionHandler;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** The public contract: request validation, the error body, and the SQL migration. */
class EmailVerificationContractTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private static EmailVerificationDtos.VerifyEmailRequest verifyRequest(String email, String code) {
        var r = new EmailVerificationDtos.VerifyEmailRequest();
        r.setEmail(email);
        r.setCode(code);
        return r;
    }

    @Test
    void codeMustBeExactlySixDigits() {
        assertTrue(validator.validate(verifyRequest("sam@example.com", "042917")).isEmpty());
        for (String bad : new String[]{"12345", "1234567", "abcdef", "12 345", "12345a", "", " ", null}) {
            assertFalse(validator.validate(verifyRequest("sam@example.com", bad)).isEmpty(), "accepted: " + bad);
        }
        assertFalse(validator.validate(verifyRequest("not-an-email", "042917")).isEmpty());
        assertFalse(validator.validate(verifyRequest(null, "042917")).isEmpty());
    }

    @Test
    void resendNeedsAValidEmail() {
        var r = new EmailVerificationDtos.ResendVerificationRequest();
        assertFalse(validator.validate(r).isEmpty());
        r.setEmail("sam@example.com");
        assertTrue(validator.validate(r).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void errorsUseTheUsualBodyWithAStableCodeAndRetryAfter() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler(mock(ObjectProvider.class));

        ResponseEntity<ErrorResponse> cooldown = handler.handleEmailVerification(EmailVerificationException.cooldown(42));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, cooldown.getStatusCode());
        assertEquals("42", cooldown.getHeaders().getFirst("Retry-After"));
        assertEquals("EMAIL_RESEND_COOLDOWN", cooldown.getBody().getCode());
        assertEquals(429, cooldown.getBody().getStatus());
        assertNotNull(cooldown.getBody().getMessage());

        ResponseEntity<ErrorResponse> invalid = handler.handleEmailVerification(EmailVerificationException.invalid());
        assertEquals(HttpStatus.BAD_REQUEST, invalid.getStatusCode());
        assertNull(invalid.getHeaders().getFirst("Retry-After"));
        assertEquals("EMAIL_CODE_INVALID", invalid.getBody().getCode());

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                handler.handleEmailVerification(EmailVerificationException.sendFailed()).getStatusCode());
    }

    @Test
    void migrationKeepsExistingUsersVerified_andNeverTouchesRolesOrPlans() throws IOException {
        Path file = Path.of("db", "migrations", "022_email_verification.sql");
        assertTrue(Files.exists(file), "run the tests from the project root: " + file.toAbsolutePath());
        String statements = Files.readAllLines(file).stream()
                .filter(line -> !line.trim().startsWith("--"))
                .collect(Collectors.joining("\n"))
                .toLowerCase(Locale.ROOT);

        assertTrue(statements.contains("add column if not exists email_verified boolean"));
        // Backfill only the rows that existed before the column (NULL), as verified.
        assertTrue(statements.contains("set email_verified = true"));
        assertTrue(statements.contains("where email_verified is null"));
        // Re-running must never flip an account that registered after the feature.
        assertFalse(statements.contains("email_verified = false"));
        assertTrue(statements.contains("alter column email_verified set not null"));
        assertTrue(statements.contains("create table if not exists email_verification"));
        // Forward-only and unrelated data untouched.
        assertFalse(statements.contains("drop "));
        assertFalse(statements.contains("delete from"));
        assertFalse(statements.contains("truncate"));
        assertFalse(statements.contains("role"));
        assertFalse(statements.contains("subscription"));
    }
}
