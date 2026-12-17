package com.ft.forma.service;

import com.ft.forma.entity.identity.PasswordResetChallenge;
import com.ft.forma.entity.identity.RefreshToken;
import com.ft.forma.entity.identity.User;
import com.ft.forma.repository.identity.PasswordResetChallengeRepository;
import com.ft.forma.repository.identity.RefreshTokenRepository;
import com.ft.forma.repository.identity.UserRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Forgot / reset password by a six-digit emailed code.
 *
 * - Codes come from SecureRandom, are mailed through {@link EmailService} and are never logged or returned.
 * - Only HMAC-SHA256(PASSWORD_RESET_CODE_PEPPER, "password-reset:userId:code") is stored, in its own table
 *   (password_reset_challenge). The pepper is dedicated: it is not the email-verification pepper and not the JWT secret.
 *   If it is not configured, password-reset endpoints are safely disabled while the rest of the application starts normally.
 * - A code is single use, expires (default 15 minutes), locks after a number of wrong guesses (default 5), and a new code
 *   replaces the previous one. Requests are limited by a resend cooldown and an hourly cap.
 * - Anti-enumeration: {@link #requestReset} never throws for business reasons and returns nothing, so the endpoint answers
 *   identically for unknown, unverified, cooling-down and delivery-failure cases. {@link #resetPassword} refuses every bad
 *   code with the same single error.
 * - The code is consumed by one conditional UPDATE in the same transaction as the password change, under a row lock on
 *   the user: two concurrent requests with the same code cannot both succeed.
 * - A successful reset revokes every refresh token of the user (the existing revocation mechanism). Access tokens are
 *   stateless JWTs with a short lifetime; there is no access-token revocation in this project and none is invented here.
 */
@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

    private static final Duration SEND_WINDOW = Duration.ofHours(1);
    private static final String SUBJECT = "Your Forma password reset code";
    /** Domain separation: a hash made for another purpose can never equal a reset hash. */
    private static final String HASH_DOMAIN = "password-reset:";

    private final UserRepository users;
    private final PasswordResetChallengeRepository challenges;
    private final RefreshTokenRepository refreshTokens;
    private final EmailService email;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final byte[] pepper;
    private final boolean configured;
    private final Duration ttl;
    private final int maxAttempts;
    private final Duration cooldown;
    private final int maxRequestsPerHour;

    @Autowired
    public PasswordResetService(
            UserRepository users,
            PasswordResetChallengeRepository challenges,
            RefreshTokenRepository refreshTokens,
            EmailService email,
            PasswordEncoder passwordEncoder,
            @Value("${password.reset.code-pepper:}") String pepper,
            @Value("${password.reset.ttl-minutes:15}") long ttlMinutes,
            @Value("${password.reset.max-attempts:5}") int maxAttempts,
            @Value("${password.reset.resend-cooldown-seconds:60}") long cooldownSeconds,
            @Value("${password.reset.max-requests-per-hour:5}") int maxRequestsPerHour
    ) {
        this(users, challenges, refreshTokens, email, passwordEncoder, pepper, ttlMinutes, maxAttempts,
                cooldownSeconds, maxRequestsPerHour, Clock.systemUTC());
    }

    /** Tests: a controllable clock. */
    PasswordResetService(
            UserRepository users, PasswordResetChallengeRepository challenges, RefreshTokenRepository refreshTokens,
            EmailService email, PasswordEncoder passwordEncoder, String pepper, long ttlMinutes, int maxAttempts,
            long cooldownSeconds, int maxRequestsPerHour, Clock clock
    ) {
        if (ttlMinutes < 1 || maxAttempts < 1 || cooldownSeconds < 0 || maxRequestsPerHour < 1) {
            throw new IllegalArgumentException("Invalid password reset settings.");
        }
        this.users = users;
        this.challenges = challenges;
        this.refreshTokens = refreshTokens;
        this.email = email;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
        this.configured = pepper != null && !pepper.isBlank();
        this.pepper = configured ? pepper.getBytes(StandardCharsets.UTF_8) : new byte[0];
        if (!configured) {
            log.warn("Password reset is disabled: PASSWORD_RESET_CODE_PEPPER is not configured. Other app features remain available.");
        }
        this.ttl = Duration.ofMinutes(ttlMinutes);
        this.maxAttempts = maxAttempts;
        this.cooldown = Duration.ofSeconds(cooldownSeconds);
        this.maxRequestsPerHour = maxRequestsPerHour;
    }

    public boolean isConfigured() {
        return configured;
    }

    public long resendCooldownSeconds() {
        return cooldown.toSeconds();
    }

    /** Lifetime of a newly issued code. Not the resend cooldown, and not the time left on an earlier code. */
    public long codeTtlSeconds() {
        return ttl.toSeconds();
    }

    // ------------------------------------------------------------------ forgot password

    /**
     * Public. Mails a code only to an existing, email-verified account that is not cooling down and is under the hourly
     * cap. In every other case (and when the mail cannot be delivered) it quietly does nothing: the caller sees the same
     * answer either way. The mail is handed over BEFORE the new code is stored, so a delivery failure leaves the previous
     * code, the cooldown and the counters exactly as they were.
     */
    @Transactional
    public void requestReset(String rawEmail) {
        // This is an optional feature-level secret. Missing configuration disables only password
        // reset rather than preventing the entire API from starting. Never fall back to JWT/email keys.
        if (!configured) return;
        Instant now = clock.instant();
        Optional<User> found = users.findByEmailIgnoreCase(normalize(rawEmail));
        if (found.isEmpty() || !found.get().isEmailVerified()) {
            return;
        }
        User user = found.get();
        users.lockById(user.getId());

        PasswordResetChallenge row = challenges.findByUserId(user.getId()).orElse(null);
        if (row != null) {
            if (row.getLastSentAt() != null && now.isBefore(row.getLastSentAt().plus(cooldown))) {
                return;
            }
            if (row.sendsInWindow(now, SEND_WINDOW) >= maxRequestsPerHour) {
                return;
            }
        } else {
            row = new PasswordResetChallenge(user.getId());
        }

        String code = generateCode();
        try {
            email.send(user.getEmail(), SUBJECT, body(code));
        } catch (RuntimeException ex) {
            // Neither the code, the address nor the exception message is logged.
            log.warn("Password reset email could not be sent for user {} ({}).", user.getId(), ex.getClass().getSimpleName());
            return;
        }

        row.issue(hash(user.getId(), code), now, now.plus(ttl), SEND_WINDOW);
        challenges.save(row);
    }

    // ------------------------------------------------------------------ reset password

    /**
     * Public. Wrong codes are counted and the counter must survive the 400 we throw, hence noRollbackFor (only for
     * {@link PasswordResetException}: any other failure rolls back the consume together with the password change).
     * Unknown email, unverified account, no pending code, a consumed, expired or locked code and a wrong code all answer
     * the same PASSWORD_RESET_CODE_INVALID.
     */
    @Transactional(noRollbackFor = PasswordResetException.class)
    public void resetPassword(String rawEmail, String rawCode, String newPassword) {
        if (!configured) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Password reset is temporarily unavailable.");
        }
        Instant now = clock.instant();
        User user = users.findByEmailIgnoreCase(normalize(rawEmail))
                .filter(User::isEmailVerified)
                .orElseThrow(PasswordResetException::invalidCode);

        // Serialise per user, then read the challenge (the read after the lock sees what a competing request committed).
        users.lockById(user.getId());
        PasswordResetChallenge row = challenges.findByUserId(user.getId())
                .orElseThrow(PasswordResetException::invalidCode);

        if (row.isConsumed() || !now.isBefore(row.getExpiresAt()) || row.getFailedAttempts() >= maxAttempts) {
            throw PasswordResetException.invalidCode();
        }

        String candidate = hash(user.getId(), rawCode == null ? "" : rawCode.trim());
        boolean matches = MessageDigest.isEqual(
                candidate.getBytes(StandardCharsets.UTF_8),
                row.getCodeHash().getBytes(StandardCharsets.UTF_8));

        if (!matches) {
            row.recordFailedAttempt();
            challenges.save(row);
            throw PasswordResetException.invalidCode();
        }

        // Atomic single-use consume. 0 rows = another request consumed (or invalidated) the code first.
        if (challenges.consumeIfValid(row.getId(), candidate, now, maxAttempts) != 1) {
            throw PasswordResetException.invalidCode();
        }

        // Only the request that won the consume gets here, so the (slow) password hash is computed once.
        user.changePasswordHash(passwordEncoder.encode(newPassword));
        users.save(user);

        // Existing sessions end: every live refresh token of the account is revoked (same mechanism as refresh-token reuse).
        refreshTokens.findAllByUser_IdAndRevokedAtIsNull(user.getId()).forEach(RefreshToken::revoke);
    }

    // ------------------------------------------------------------------ internals

    /**
     * Uniform six ASCII digits, leading zeros kept ("004217"). Deliberately not String.format("%06d"): that uses the JVM
     * default Locale and prints Arabic-Indic digits on an ar-EG machine. Integer.toString and zero padding are
     * locale-independent.
     */
    String generateCode() {
        String digits = Integer.toString(random.nextInt(1_000_000));
        return "0".repeat(6 - digits.length()) + digits;
    }

    private String body(String code) {
        return "Your Forma password reset code is " + code + ".\n\n"
                + "It expires in " + ttl.toMinutes() + (ttl.toMinutes() == 1 ? " minute" : " minutes")
                + " and can be used once.\n"
                + "If you did not ask to reset your password, you can ignore this email: your password has not changed.\n";
    }

    private String hash(UUID userId, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(pepper, "HmacSHA256"));
            return HexFormat.of().formatHex(
                    mac.doFinal((HASH_DOMAIN + userId + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
