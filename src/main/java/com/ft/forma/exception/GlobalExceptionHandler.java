package com.ft.forma.exception;

import com.ft.forma.dto.ErrorResponse;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.AiQuotaException;
import com.ft.forma.service.AiQuotaUsageService;
import com.ft.forma.service.EmailVerificationException;
import com.ft.forma.service.GoogleSignInException;
import com.ft.forma.service.PasswordResetException;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;

import org.slf4j.Logger;
import org.springframework.beans.factory.ObjectProvider;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Every non-2xx answer has the shape {"message": "...", "errors": {"field": "..."}}.
 * The app shows "message" as-is, so messages are written for people.
 *
 * Remember how the app treats them: a 4xx (except 401/429) means "never accepted,
 * drop that queued change"; 5xx / 429 / 401 mean "try again later".
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ObjectProvider<AiQuotaUsageService> quotaUsageProvider;

    public GlobalExceptionHandler(ObjectProvider<AiQuotaUsageService> quotaUsageProvider) {
        this.quotaUsageProvider = quotaUsageProvider;
    }

    private static final String CHECK_INFO = "Please check the information and try again.";

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErrorResponse> handleResponseStatusException(
            ResponseStatusException ex
    ) {
        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        String message = ex.getReason() != null ? ex.getReason() : defaultMessage(status);
        return build(status, message, null);
    }

    /**
     * Defence in depth: an AccessDeniedException thrown from inside a controller (for example by a
     * future method-security annotation) must be a 403 in the usual shape, not fall into the generic 500.
     * Route-level checks (/api/admin/**) answer earlier, in SecurityConfig, with the same status.
     */
    /**
     * 3C-2E: a monthly AI entitlement refusal (raised BEFORE any provider call). Same body shape as every other error plus a
     * stable {@code code} the app can switch on: AI_FEATURE_DISABLED (403), AI_QUOTA_EXHAUSTED (429; tokens or the internal
     * budget, never distinguished or priced), AI_UNAVAILABLE (503). Messages never mention providers, prices or money.
     */
    @ExceptionHandler(AiQuotaException.class)
    public ResponseEntity<ErrorResponse> handleAiQuota(AiQuotaException ex) {
        HttpStatus status;
        String code;
        String message;
        switch (ex.reason()) {
            case FEATURE_DISABLED, PLAN_NOT_ENTITLED -> {
                status = HttpStatus.FORBIDDEN;
                code = "AI_FEATURE_DISABLED";
                message = "This feature is not included in your plan.";
            }
            case TOKENS_EXHAUSTED, COST_EXHAUSTED -> {
                status = HttpStatus.TOO_MANY_REQUESTS;
                code = "AI_QUOTA_EXHAUSTED";
                message = "You have used your AI allowance for this month. It resets at the start of next month.";
            }
            case USER_NOT_FOUND -> {
                status = HttpStatus.UNAUTHORIZED;
                code = "AI_UNAUTHORIZED";
                message = "Please log in again.";
            }
            default -> {
                log.error("AI quota error: {}", ex.reason());
                status = HttpStatus.SERVICE_UNAVAILABLE;
                code = "AI_UNAVAILABLE";
                message = "The coach is not available right now.";
            }
        }
        Object usage = null;
        if (status == HttpStatus.TOO_MANY_REQUESTS || status == HttpStatus.FORBIDDEN) {
            try { // safe, best-effort: the caller's own monthly numbers (resolved from the authenticated user)
                usage = quotaUsageProvider == null ? null : quotaUsageProvider.getIfAvailable() == null ? null
                        : quotaUsageProvider.getIfAvailable().currentMonth(CurrentUser.id()).orElse(null);
            } catch (RuntimeException ignored) { }
        }
        return ResponseEntity.status(status)
                .body(new ErrorResponse(status.value(), status.name(), message, null, code, usage));
    }

    /** Email verification refusals: stable {@code code} (EMAIL_CODE_INVALID, EMAIL_CODE_EXPIRED, ...) and Retry-After on 429. */
    @ExceptionHandler(EmailVerificationException.class)
    public ResponseEntity<ErrorResponse> handleEmailVerification(EmailVerificationException ex) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(ex.status());
        if (ex.retryAfterSeconds() != null) {
            builder.header("Retry-After", String.valueOf(ex.retryAfterSeconds()));
        }
        return builder.body(new ErrorResponse(
                ex.status().value(), ex.status().name(), ex.getMessage(), null, ex.code(), null));
    }

    /** Password reset refusals: one stable {@code code} (PASSWORD_RESET_CODE_INVALID) for every bad-code case. */
    @ExceptionHandler(PasswordResetException.class)
    public ResponseEntity<ErrorResponse> handlePasswordReset(PasswordResetException ex) {
        return ResponseEntity.status(ex.status()).body(new ErrorResponse(
                ex.status().value(), ex.status().name(), ex.getMessage(), null, ex.code(), null));
    }

    /** Change-password refusals, each with a stable {@code code}. */
    @ExceptionHandler(com.ft.forma.service.PasswordChangeException.class)
    public ResponseEntity<ErrorResponse> handlePasswordChange(com.ft.forma.service.PasswordChangeException ex) {
        return ResponseEntity.status(ex.status()).body(new ErrorResponse(
                ex.status().value(), ex.status().name(), ex.getMessage(), null, ex.code(), null));
    }

    /** Google Sign-In refusals, each with a stable {@code code}. */
    @ExceptionHandler(GoogleSignInException.class)
    public ResponseEntity<ErrorResponse> handleGoogleSignIn(GoogleSignInException ex) {
        return ResponseEntity.status(ex.status()).body(new ErrorResponse(
                ex.status().value(), ex.status().name(), ex.getMessage(), null, ex.code(), null));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        return build(HttpStatus.FORBIDDEN, defaultMessage(HttpStatus.FORBIDDEN), null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> errors = new LinkedHashMap<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            errors.putIfAbsent(fe.getField(), fe.getDefaultMessage());
        }
        return build(HttpStatus.BAD_REQUEST, CHECK_INFO, errors);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> handleConstraint(ConstraintViolationException ex) {
        Map<String, String> errors = new LinkedHashMap<>();
        for (ConstraintViolation<?> v : ex.getConstraintViolations()) {
            errors.putIfAbsent(v.getPropertyPath().toString(), v.getMessage());
        }
        return build(HttpStatus.BAD_REQUEST, CHECK_INFO, errors);
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ErrorResponse> handleBadRequest(Exception ex) {
        return build(HttpStatus.BAD_REQUEST, CHECK_INFO, null);
    }

    /** An upload over spring.servlet.multipart.max-file-size / max-request-size (the food photo). */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleTooLarge(MaxUploadSizeExceededException ex) {
        return build(HttpStatus.valueOf(413),
                "That photo is too large. Please send a smaller one.", null);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleIntegrity(DataIntegrityViolationException ex) {
        log.warn("Data integrity violation: {}", ex.getMostSpecificCause().getMessage());
        return build(HttpStatus.CONFLICT, "That already exists.", null);
    }

    /**
     * Spring's own web exceptions (405, 415, 404 for unknown paths...) implement
     * org.springframework.web.ErrorResponse and carry their status; anything
     * else is a real server error.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleAny(Exception ex) {
        if (ex instanceof org.springframework.web.ErrorResponse er) {
            HttpStatus status = HttpStatus.valueOf(er.getStatusCode().value());
            return build(status, defaultMessage(status), null);
        }
        log.error("Unhandled error", ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, defaultMessage(HttpStatus.INTERNAL_SERVER_ERROR), null);
    }

    private static ResponseEntity<ErrorResponse> build(
            HttpStatus status, String message, Map<String, String> errors
    ) {
        return ResponseEntity
                .status(status)
                .body(new ErrorResponse(status.value(), status.name(), message, errors));
    }

    private static String defaultMessage(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST, UNPROCESSABLE_ENTITY -> CHECK_INFO;
            case UNAUTHORIZED -> "Please log in again.";
            case FORBIDDEN -> "You are not allowed to do that.";
            case NOT_FOUND -> "We could not find that.";
            case METHOD_NOT_ALLOWED -> "That is not supported.";
            case CONFLICT -> "That already exists.";
            case TOO_MANY_REQUESTS -> "Too many attempts. Please wait a moment.";
            default -> status.is5xxServerError()
                    ? "The server had a problem. Please try again."
                    : "Something went wrong. Please try again.";
        };
    }
}
