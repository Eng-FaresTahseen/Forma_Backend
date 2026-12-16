package com.ft.forma.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ft.forma.entity.identity.EmailVerification;
import com.ft.forma.entity.identity.User;
import com.ft.forma.repository.identity.EmailVerificationRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The verification rules, without Spring or a database: repositories are Mockito fakes backed by a map, the clock is
 * controlled by the test, the mail sender is a recorder. The test sees the code only because the fake mailer records it.
 */
class EmailVerificationServiceTest {

    private static final String PEPPER = "test-pepper-not-a-real-secret";
    private static final String EMAIL = "sam@example.com";

    /** A clock the test moves forward. */
    static final class MutableClock extends Clock {
        private Instant now;
        MutableClock(Instant start) { this.now = start; }
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    /** Records what would have been mailed; can be told to fail like an unreachable provider. */
    static final class RecordingEmail implements EmailService {
        private static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");
        final List<String> allCodes = new ArrayList<>();
        final List<String> recipients = new ArrayList<>();
        boolean failing;
        int delivered;

        @Override
        public void send(String to, String subject, String textBody) {
            Matcher m = CODE.matcher(textBody);
            assertTrue(m.find(), "the mail must contain a six-digit code");
            allCodes.add(m.group(1));
            if (failing) throw new EmailDeliveryException("provider down", null);
            delivered++;
            recipients.add(to);
        }

        String lastCode() { return allCodes.get(allCodes.size() - 1); }
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-16T10:00:00Z"));
    private final UserRepository users = mock(UserRepository.class);
    private final EmailVerificationRepository codes = mock(EmailVerificationRepository.class);
    private final Map<UUID, EmailVerification> store = new HashMap<>();
    private final RecordingEmail email = new RecordingEmail();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private User user;
    private EmailVerificationService service;

    @BeforeEach
    void setUp() throws Exception {
        user = new User("12345678", "Sam", "hash", EMAIL);
        var id = User.class.getDeclaredField("id");
        id.setAccessible(true);
        id.set(user, UUID.randomUUID());
        user.requireEmailVerification();

        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(users.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(codes.findByUserId(any())).thenAnswer(inv -> Optional.ofNullable(store.get((UUID) inv.getArgument(0))));
        when(codes.save(any(EmailVerification.class))).thenAnswer(inv -> {
            EmailVerification v = inv.getArgument(0);
            store.put(v.getUserId(), v);
            return v;
        });

        service = new EmailVerificationService(users, codes, email, PEPPER, 15, 5, 60, 5, clock);

        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(EmailVerificationService.class);
        logger.setLevel(Level.ALL);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void detachLogger() {
        ((ch.qos.logback.classic.Logger) LoggerFactory.getLogger(EmailVerificationService.class)).detachAppender(logs);
    }

    private EmailVerificationException failure(Runnable action) {
        return assertThrows(EmailVerificationException.class, action::run);
    }

    private static String otherThan(String code) {
        return "000000".equals(code) ? "000001" : "000000";
    }

    // ------------------------------------------------------------------ issuing

    @Test
    void newAccountGetsASixDigitCodeByEmail_andOnlyAKeyedHashIsStored() throws Exception {
        assertTrue(service.issueForNewUser(user));

        assertEquals(1, email.delivered);
        assertEquals(EMAIL, email.recipients.get(0));
        String code = email.lastCode();
        assertTrue(code.matches("\\d{6}"));

        EmailVerification row = store.get(user.getId());
        assertEquals(64, row.getCodeHash().length());
        assertFalse(row.getCodeHash().contains(code), "the code itself must not be stored");
        // A bare SHA-256 of a six-digit code could be brute-forced offline: the stored value must be keyed.
        String bareSha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        assertNotEquals(bareSha, row.getCodeHash());
        assertFalse(user.isEmailVerified());
    }

    @Test
    void generatedCodesAreAlwaysSixDigitsAndWellSpread() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 5000; i++) {
            String c = service.generateCode();
            assertTrue(c.matches("\\d{6}"), c);
            seen.add(c);
        }
        assertTrue(seen.size() > 4000, "codes look far too repetitive: " + seen.size());
    }

    @Test
    void codesAndMailAreAsciiDigitsWhateverTheDefaultLocale() {
        java.util.Locale original = java.util.Locale.getDefault();
        try {
            for (java.util.Locale locale : new java.util.Locale[]{
                    java.util.Locale.forLanguageTag("ar-EG"), java.util.Locale.forLanguageTag("fa-IR"),
                    java.util.Locale.forLanguageTag("hi-IN-u-nu-deva"), java.util.Locale.ROOT}) {
                java.util.Locale.setDefault(locale);
                for (int i = 0; i < 300; i++) {
                    String c = service.generateCode();
                    assertEquals(6, c.length(), locale + " " + c);
                    assertTrue(c.chars().allMatch(ch -> ch >= '0' && ch <= '9'), locale + " produced " + c);
                }
                email.allCodes.clear();
                store.clear();
                user.requireEmailVerification();
                service.issueForNewUser(user);
                assertTrue(email.lastCode().chars().allMatch(ch -> ch >= '0' && ch <= '9'), locale.toString());
            }
        } finally {
            java.util.Locale.setDefault(original);
        }
    }

    @Test
    void settingsAreValidated() {
        assertThrows(IllegalArgumentException.class,
                () -> new EmailVerificationService(users, codes, email, " ", 15, 5, 60, 5, clock));
        assertThrows(IllegalArgumentException.class,
                () -> new EmailVerificationService(users, codes, email, PEPPER, 0, 5, 60, 5, clock));
        assertThrows(IllegalArgumentException.class,
                () -> new EmailVerificationService(users, codes, email, PEPPER, 15, 0, 60, 5, clock));
    }

    // ------------------------------------------------------------------ verifying

    @Test
    void validCodeVerifiesTheAccountAndConsumesTheCode() {
        service.issueForNewUser(user);

        service.verify(EMAIL, email.lastCode());

        assertTrue(user.isEmailVerified());
        assertNotNull(user.getEmailVerifiedAt());
        assertTrue(store.get(user.getId()).isConsumed());
    }

    @Test
    void emailMatchIgnoresCaseAndSurroundingSpacesInTheCode() {
        service.issueForNewUser(user);
        service.verify("  SAM@Example.com ", " " + email.lastCode() + " ");
        assertTrue(user.isEmailVerified());
    }

    @Test
    void codeIsStillValidJustBeforeExpiry() {
        service.issueForNewUser(user);
        clock.advance(Duration.ofMinutes(14).plusSeconds(59));
        service.verify(EMAIL, email.lastCode());
        assertTrue(user.isEmailVerified());
    }

    @Test
    void invalidCodeIsRefusedAndCounted() {
        service.issueForNewUser(user);

        EmailVerificationException ex = failure(() -> service.verify(EMAIL, otherThan(email.lastCode())));

        assertEquals("EMAIL_CODE_INVALID", ex.code());
        assertEquals(HttpStatus.BAD_REQUEST, ex.status());
        assertEquals(1, store.get(user.getId()).getFailedAttempts());
        assertFalse(user.isEmailVerified());
    }

    @Test
    void expiredCodeIsRefusedEvenIfCorrect() {
        service.issueForNewUser(user);
        clock.advance(Duration.ofMinutes(15));

        EmailVerificationException ex = failure(() -> service.verify(EMAIL, email.lastCode()));

        assertEquals("EMAIL_CODE_EXPIRED", ex.code());
        assertEquals(HttpStatus.BAD_REQUEST, ex.status());
        assertFalse(user.isEmailVerified());
        assertFalse(store.get(user.getId()).isConsumed());
    }

    @Test
    void aConsumedCodeCannotBeUsedAgain() {
        service.issueForNewUser(user);
        String code = email.lastCode();
        service.verify(EMAIL, code);

        assertEquals("EMAIL_CODE_INVALID", failure(() -> service.verify(EMAIL, code)).code());

        // Single use is enforced by the code row itself, not only by the account flag.
        user.requireEmailVerification();
        assertEquals("EMAIL_CODE_INVALID", failure(() -> service.verify(EMAIL, code)).code());
        assertFalse(user.isEmailVerified());
    }

    @Test
    void maximumFailedAttemptsLocksTheCode_evenAgainstTheCorrectCode_untilANewCodeIsRequested() {
        service.issueForNewUser(user);
        String code = email.lastCode();
        String wrong = otherThan(code);

        for (int i = 1; i <= 4; i++) {
            assertEquals("EMAIL_CODE_INVALID", failure(() -> service.verify(EMAIL, wrong)).code());
        }
        EmailVerificationException fifth = failure(() -> service.verify(EMAIL, wrong));
        assertEquals("EMAIL_CODE_ATTEMPTS_EXCEEDED", fifth.code());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, fifth.status());

        // Brute force cannot continue: the right code no longer works either.
        assertEquals("EMAIL_CODE_ATTEMPTS_EXCEEDED", failure(() -> service.verify(EMAIL, code)).code());
        assertFalse(user.isEmailVerified());

        // A fresh code resets the counter.
        clock.advance(Duration.ofSeconds(61));
        service.resend(EMAIL);
        assertEquals(0, store.get(user.getId()).getFailedAttempts());
        service.verify(EMAIL, email.lastCode());
        assertTrue(user.isEmailVerified());
    }

    @Test
    void anOlderCodeStopsWorkingOnceANewOneIsIssued() {
        service.issueForNewUser(user);
        String oldCode = email.lastCode();
        clock.advance(Duration.ofSeconds(61));
        service.resend(EMAIL);
        String newCode = email.lastCode();
        assumeDifferent(oldCode, newCode);

        assertEquals("EMAIL_CODE_INVALID", failure(() -> service.verify(EMAIL, oldCode)).code());
        service.verify(EMAIL, newCode);
        assertTrue(user.isEmailVerified());
    }

    private static void assumeDifferent(String a, String b) {
        org.junit.jupiter.api.Assumptions.assumeTrue(!a.equals(b), "the two random codes collided (1 in a million)");
    }

    @Test
    void unknownEmailLooksLikeAnInvalidCode() {
        EmailVerificationException ex = failure(() -> service.verify("nobody@example.com", "123456"));
        assertEquals("EMAIL_CODE_INVALID", ex.code());
    }

    @Test
    void accountWithoutAPendingCodeLooksLikeAnInvalidCode() {
        assertEquals("EMAIL_CODE_INVALID", failure(() -> service.verify(EMAIL, "123456")).code());
    }

    // ------------------------------------------------------------------ resend

    @Test
    void resendIsRefusedDuringTheCooldownAndAllowedAfterIt() {
        service.issueForNewUser(user);
        clock.advance(Duration.ofSeconds(20));

        EmailVerificationException ex = failure(() -> service.resend(EMAIL));

        assertEquals("EMAIL_RESEND_COOLDOWN", ex.code());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.status());
        assertEquals(40L, ex.retryAfterSeconds());
        assertEquals(1, email.delivered, "nothing may be sent during the cooldown");

        clock.advance(Duration.ofSeconds(40));
        service.resend(EMAIL);
        assertEquals(2, email.delivered);
    }

    @Test
    void hourlySendCapStopsResendsAndResetsWhenTheHourHasPassed() {
        service.issueForNewUser(user);                       // send 1
        for (int i = 0; i < 4; i++) {                        // sends 2..5
            clock.advance(Duration.ofSeconds(61));
            service.resend(EMAIL);
        }
        assertEquals(5, email.delivered);

        clock.advance(Duration.ofSeconds(61));
        EmailVerificationException ex = failure(() -> service.resend(EMAIL));
        assertEquals("EMAIL_RESEND_LIMIT", ex.code());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.status());
        assertTrue(ex.retryAfterSeconds() > 0 && ex.retryAfterSeconds() <= 3600);
        assertEquals(5, email.delivered);

        clock.advance(Duration.ofHours(1));
        service.resend(EMAIL);
        assertEquals(6, email.delivered);
    }

    @Test
    void resendForUnknownOrAlreadyVerifiedEmailsSendsNothingAndSaysNothing() {
        service.resend("nobody@example.com");
        assertEquals(0, email.allCodes.size());

        user.markEmailVerified(clock.instant());
        service.resend(EMAIL);
        assertEquals(0, email.allCodes.size());
    }

    // ------------------------------------------------------------------ delivery failure

    @Test
    void deliveryFailureOnResendIs503_andStartsNoCooldown() {
        service.issueForNewUser(user);
        clock.advance(Duration.ofSeconds(61));
        email.failing = true;

        EmailVerificationException ex = failure(() -> service.resend(EMAIL));

        assertEquals("EMAIL_SEND_FAILED", ex.code());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.status());
        assertEquals(1, email.delivered);
        assertNull(store.get(user.getId()).getLastSentAt(), "a failed send must not start a cooldown");
    }

    @Test
    void deliveryFailureAtSignupDoesNotThrow_andTheUserCanResendAtOnce() {
        email.failing = true;

        assertFalse(service.issueForNewUser(user));

        assertNull(store.get(user.getId()).getLastSentAt());
        email.failing = false;
        service.resend(EMAIL);                               // same instant: no cooldown to wait for
        assertEquals(1, email.delivered);
        service.verify(EMAIL, email.lastCode());
        assertTrue(user.isEmailVerified());
    }

    // ------------------------------------------------------------------ nothing secret is logged

    @Test
    void noLogLineEverContainsACode() {
        email.failing = true;
        service.issueForNewUser(user);                       // logs a warning
        email.failing = false;
        service.resend(EMAIL);
        String code = email.lastCode();
        assertThrows(EmailVerificationException.class, () -> service.verify(EMAIL, otherThan(code)));
        service.verify(EMAIL, code);

        assertFalse(logs.list.isEmpty(), "the failed send should have been logged");
        for (ILoggingEvent event : logs.list) {
            for (String sent : email.allCodes) {
                assertFalse(event.getFormattedMessage().contains(sent), event.getFormattedMessage());
            }
            assertFalse(event.getFormattedMessage().contains(EMAIL), "the address must not be logged either");
        }
    }
}
