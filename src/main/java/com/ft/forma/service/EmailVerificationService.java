package com.ft.forma.service;

import com.ft.forma.entity.identity.EmailVerification;
import com.ft.forma.entity.identity.User;
import com.ft.forma.repository.identity.EmailVerificationRepository;
import com.ft.forma.repository.identity.UserRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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

/**
 * Email verification by a six-digit code.
 *
 * - The code comes from SecureRandom and is mailed through {@link EmailService}. It is never logged, never returned.
 * - Only HMAC-SHA256(pepper, userId:code) is stored. A bare hash of a six-digit code could be brute-forced offline
 *   in milliseconds; the server-side pepper makes a leaked table useless on its own.
 * - Single use (consumed_at), expiry (configurable), failed-attempt limit, resend cooldown and an hourly send cap.
 * - Everything for one user runs under a row lock on that user, so two requests cannot both consume one code.
 */
@Service
public class EmailVerificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);

    private static final Duration SEND_WINDOW = Duration.ofHours(1);
    private static final String SUBJECT = "Your Forma verification code";

    private final UserRepository users;
    private final EmailVerificationRepository codes;
    private final EmailService email;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final byte[] pepper;
    private final Duration ttl;
    private final int maxAttempts;
    private final Duration cooldown;
    private final int maxSendsPerHour;

    @Autowired
    public EmailVerificationService(
            UserRepository users,
            EmailVerificationRepository codes,
            EmailService email,
            @Value("${email.verification.code-pepper}") String pepper,
            @Value("${email.verification.ttl-minutes:15}") long ttlMinutes,
            @Value("${email.verification.max-attempts:5}") int maxAttempts,
            @Value("${email.verification.resend-cooldown-seconds:60}") long cooldownSeconds,
            @Value("${email.verification.max-sends-per-hour:5}") int maxSendsPerHour
    ) {
        this(users, codes, email, pepper, ttlMinutes, maxAttempts, cooldownSeconds, maxSendsPerHour, Clock.systemUTC());
    }

    /** Tests: a controllable clock. */
    EmailVerificationService(
            UserRepository users, EmailVerificationRepository codes, EmailService email,
            String pepper, long ttlMinutes, int maxAttempts, long cooldownSeconds, int maxSendsPerHour, Clock clock
    ) {
        if (pepper == null || pepper.isBlank()) {
            throw new IllegalArgumentException("email.verification.code-pepper must not be blank.");
        }
        if (ttlMinutes < 1 || maxAttempts < 1 || cooldownSeconds < 0 || maxSendsPerHour < 1) {
            throw new IllegalArgumentException("Invalid email verification settings.");
        }
        this.users = users;
        this.codes = codes;
        this.email = email;
        this.clock = clock;
        this.pepper = pepper.getBytes(StandardCharsets.UTF_8);
        this.ttl = Duration.ofMinutes(ttlMinutes);
        this.maxAttempts = maxAttempts;
        this.cooldown = Duration.ofSeconds(cooldownSeconds);
        this.maxSendsPerHour = maxSendsPerHour;
    }

    public long resendCooldownSeconds() {
        return cooldown.toSeconds();
    }

    // ------------------------------------------------------------------ signup

    /**
     * Issues the first code of a brand-new account and mails it. Delivery trouble never fails the signup: the account
     * exists, the app shows the verification screen, and "resend" is available at once (a failed send starts no cooldown).
     * Runs inside the signup transaction. Returns whether the mail was handed to the provider.
     */
    @Transactional
    public boolean issueForNewUser(User user) {
        return issueAndSend(user, new EmailVerification(user.getId()), clock.instant());
    }

    // ------------------------------------------------------------------ resend

    /**
     * Public. Always answers the same way for unknown or already verified emails (nothing is sent), so the answer does
     * not confirm which emails have an unverified account. Throws only for an account that is waiting for a code:
     * cooldown / hourly cap (429) or a delivery failure (503, nothing is stored: the old code stays valid).
     */
    @Transactional
    public void resend(String rawEmail) {
        Instant now = clock.instant();
        Optional<User> found = users.findByEmailIgnoreCase(normalize(rawEmail));
        if (found.isEmpty() || found.get().isEmailVerified()) {
            return;
        }
        User user = found.get();
        users.lockById(user.getId());

        EmailVerification row = codes.findByUserId(user.getId()).orElse(null);
        if (row != null) {
            if (row.getLastSentAt() != null && now.isBefore(row.getLastSentAt().plus(cooldown))) {
                throw EmailVerificationException.cooldown(secondsUntil(now, row.getLastSentAt().plus(cooldown)));
            }
            if (row.sendsInWindow(now, SEND_WINDOW) >= maxSendsPerHour) {
                throw EmailVerificationException.resendLimit(secondsUntil(now, row.windowEnd(SEND_WINDOW)));
            }
        } else {
            row = new EmailVerification(user.getId());
        }

        if (!issueAndSend(user, row, now)) {
            // Throwing rolls the transaction back: the previous code (if any) and cooldown stay as they were.
            throw EmailVerificationException.sendFailed();
        }
    }

    // ------------------------------------------------------------------ verify

    /**
     * Public. Wrong codes are counted and the counter must survive the 400 we throw, hence noRollbackFor.
     * Unknown email, no pending code, an already used code and an already verified account all answer EMAIL_CODE_INVALID.
     */
    @Transactional(noRollbackFor = EmailVerificationException.class)
    public void verify(String rawEmail, String rawCode) {
        Instant now = clock.instant();
        User user = users.findByEmailIgnoreCase(normalize(rawEmail))
                .orElseThrow(EmailVerificationException::invalid);

        // Serialise per user, then read the code row (the row read after the lock sees what a competing request committed).
        users.lockById(user.getId());
        EmailVerification row = codes.findByUserId(user.getId())
                .orElseThrow(EmailVerificationException::invalid);

        if (row.isConsumed() || user.isEmailVerified()) {
            throw EmailVerificationException.invalid();
        }
        if (!now.isBefore(row.getExpiresAt())) {
            throw EmailVerificationException.expired();
        }
        if (row.getFailedAttempts() >= maxAttempts) {
            throw EmailVerificationException.attemptsExceeded();
        }

        String candidate = hash(user.getId(), rawCode == null ? "" : rawCode.trim());
        boolean matches = MessageDigest.isEqual(
                candidate.getBytes(StandardCharsets.UTF_8),
                row.getCodeHash().getBytes(StandardCharsets.UTF_8));

        if (!matches) {
            row.recordFailedAttempt();
            codes.save(row);
            throw row.getFailedAttempts() >= maxAttempts
                    ? EmailVerificationException.attemptsExceeded()
                    : EmailVerificationException.invalid();
        }

        row.consume(now);
        user.markEmailVerified(now);
        codes.save(row);
        users.save(user);
    }

    // ------------------------------------------------------------------ internals

    private boolean issueAndSend(User user, EmailVerification row, Instant now) {
        String code = generateCode();
        row.issue(hash(user.getId(), code), now, now.plus(ttl), SEND_WINDOW);
        codes.save(row);
        try {
            email.send(user.getEmail(), SUBJECT, body(code));
            return true;
        } catch (EmailDeliveryException ex) {
            row.markSendFailed();
            codes.save(row);
            // Neither the code nor the address nor the exception message is logged.
            log.warn("Verification email could not be sent for user {} ({}).", user.getId(), ex.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Uniform six ASCII digits, leading zeros kept ("004217"). Deliberately not String.format("%06d"): that uses the JVM
     * default Locale and prints Arabic-Indic digits on an ar-EG machine, which no client could match against [0-9]{6}.
     * Integer.toString and zero padding are locale-independent.
     */
    String generateCode() {
        String digits = Integer.toString(random.nextInt(1_000_000));
        return "0".repeat(6 - digits.length()) + digits;
    }

    private String body(String code) {
        return "Your Forma verification code is " + code + ".\n\n"
                + "It expires in " + ttl.toMinutes() + " minutes and can be used once.\n"
                + "If you did not create a Forma account, you can ignore this email.\n";
    }

    private String hash(java.util.UUID userId, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(pepper, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((userId + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static long secondsUntil(Instant now, Instant target) {
        long millis = Duration.between(now, target).toMillis();
        return Math.max(1, (millis + 999) / 1000);
    }
}
