package com.ft.forma.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ft.forma.controller.AuthController;
import com.ft.forma.dto.PasswordResetDtos;
import com.ft.forma.entity.identity.EmailVerification;
import com.ft.forma.entity.identity.PasswordResetChallenge;
import com.ft.forma.entity.identity.RefreshToken;
import com.ft.forma.entity.identity.User;
import com.ft.forma.repository.identity.EmailVerificationRepository;
import com.ft.forma.repository.identity.PasswordResetChallengeRepository;
import com.ft.forma.repository.identity.RefreshTokenRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The password-reset rules, without Spring or a database: repositories are Mockito fakes backed by maps, the clock is
 * controlled by the test and the mail sender is a recorder (no network). The test sees a code only because the fake
 * mailer records it.
 */
class PasswordResetServiceTest {

    private static final String PEPPER = "test-reset-pepper-not-a-real-secret";
    private static final String EMAIL = "sam@example.com";
    private static final String OLD_PASSWORD = "OldPassword123";
    private static final String NEW_PASSWORD = "NewSecurePassword123";
    private static final String CODE_REFUSED = "PASSWORD_RESET_CODE_INVALID";

    static final class MutableClock extends Clock {
        private volatile Instant now;
        MutableClock(Instant start) { this.now = start; }
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    /** Records what would have been mailed; can be told to fail like an unreachable provider. */
    static final class RecordingEmail implements EmailService {
        private static final Pattern CODE = Pattern.compile("\\b([0-9]{6})\\b");
        final List<String> allCodes = new ArrayList<>();
        final List<String> recipients = new ArrayList<>();
        final List<String> bodies = new ArrayList<>();
        volatile boolean failing;
        int delivered;

        @Override
        public synchronized void send(String to, String subject, String textBody) {
            Matcher m = CODE.matcher(textBody);
            assertTrue(m.find(), "the mail must contain a six-digit ASCII code");
            allCodes.add(m.group(1));
            if (failing) throw new EmailDeliveryException("provider down", null);
            delivered++;
            recipients.add(to);
            bodies.add(textBody);
        }

        String lastCode() { return allCodes.get(allCodes.size() - 1); }
    }

    /** The real BCrypt encoder (cheap strength) that counts how often a hash was computed. */
    static final class CountingEncoder implements PasswordEncoder {
        private final BCryptPasswordEncoder delegate = new BCryptPasswordEncoder(4);
        final AtomicInteger encodes = new AtomicInteger();
        @Override public String encode(CharSequence raw) { encodes.incrementAndGet(); return delegate.encode(raw); }
        @Override public boolean matches(CharSequence raw, String encoded) { return delegate.matches(raw, encoded); }
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-16T10:00:00Z"));
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordResetChallengeRepository challenges = mock(PasswordResetChallengeRepository.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final Map<UUID, PasswordResetChallenge> store = new ConcurrentHashMap<>();
    private final List<RefreshToken> tokens = new ArrayList<>();
    private final RecordingEmail email = new RecordingEmail();
    private final CountingEncoder encoder = new CountingEncoder();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private volatile CyclicBarrier readBarrier;
    private User user;
    private PasswordResetService service;

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private User newUser(String mail, boolean verified) throws Exception {
        User u = new User("12345678", "Sam", encoder.encode(OLD_PASSWORD), mail);
        setField(u, "id", UUID.randomUUID());
        if (!verified) u.requireEmailVerification();
        return u;
    }

    @BeforeEach
    void setUp() throws Exception {
        user = newUser(EMAIL, true);
        encoder.encodes.set(0);

        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(users.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        when(challenges.findByUserId(any())).thenAnswer(inv -> {
            CyclicBarrier barrier = readBarrier;
            if (barrier != null) barrier.await(10, TimeUnit.SECONDS);
            return Optional.ofNullable(store.get((UUID) inv.getArgument(0)));
        });
        when(challenges.save(any(PasswordResetChallenge.class))).thenAnswer(inv -> {
            PasswordResetChallenge c = inv.getArgument(0);
            if (c.getId() == null) setField(c, "id", UUID.randomUUID());
            store.put(c.getUserId(), c);
            return c;
        });
        // The conditional UPDATE of the real repository, made atomic with a monitor (the database does that in production).
        when(challenges.consumeIfValid(any(), anyString(), any(), anyInt())).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            String hash = inv.getArgument(1);
            Instant now = inv.getArgument(2);
            int max = inv.getArgument(3);
            synchronized (store) {
                for (PasswordResetChallenge c : store.values()) {
                    if (id.equals(c.getId()) && c.getConsumedAt() == null && c.getCodeHash().equals(hash)
                            && now.isBefore(c.getExpiresAt()) && c.getFailedAttempts() < max) {
                        setField(c, "consumedAt", now);
                        return 1;
                    }
                }
                return 0;
            }
        });

        tokens.clear();
        for (int i = 0; i < 3; i++) {
            tokens.add(new RefreshToken(user, "hash-" + i, clock.instant().plus(Duration.ofDays(90))));
        }
        when(refreshTokens.findAllByUser_IdAndRevokedAtIsNull(any()))
                .thenAnswer(inv -> tokens.stream().filter(t -> !t.isRevoked()).toList());

        service = new PasswordResetService(users, challenges, refreshTokens, email, encoder, PEPPER, 15, 5, 60, 5, clock);

        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(PasswordResetService.class);
        logger.setLevel(Level.ALL);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void detachLogger() {
        ((ch.qos.logback.classic.Logger) LoggerFactory.getLogger(PasswordResetService.class)).detachAppender(logs);
    }

    private PasswordResetException refused(Runnable action) {
        return assertThrows(PasswordResetException.class, action::run);
    }

    private static String otherThan(String code) {
        return "000000".equals(code) ? "000001" : "000000";
    }

    private String requestCode() {
        int before = email.allCodes.size();
        service.requestReset(EMAIL);
        assertEquals(before + 1, email.allCodes.size(), "a code should have been mailed");
        return email.lastCode();
    }

    private void assertPasswordUnchanged() {
        assertTrue(encoder.matches(OLD_PASSWORD, user.getPasswordHash()), "the old password must still work");
        assertFalse(encoder.matches(NEW_PASSWORD, user.getPasswordHash()), "the new password must not be set");
    }

    // ------------------------------------------------------------------ success

    @Test
    void successfulReset_changesThePassword_consumesTheCode_andRevokesEverySession() {
        String code = requestCode();
        assertEquals(EMAIL, email.recipients.get(0));
        assertTrue(email.bodies.get(0).contains("15 minutes"));

        service.resetPassword(EMAIL, code, NEW_PASSWORD);

        assertTrue(store.get(user.getId()).isConsumed());
        assertTrue(tokens.stream().allMatch(RefreshToken::isRevoked), "all refresh tokens must be revoked");
        assertTrue(user.isEmailVerified(), "a reset must not change the verification state");
    }

    @Test
    void oldPasswordIsRejectedAndNewPasswordAccepted_afterReset() {
        String code = requestCode();
        assertTrue(encoder.matches(OLD_PASSWORD, user.getPasswordHash()));

        service.resetPassword(EMAIL, code, NEW_PASSWORD);

        assertFalse(encoder.matches(OLD_PASSWORD, user.getPasswordHash()), "the old password must stop working");
        assertTrue(encoder.matches(NEW_PASSWORD, user.getPasswordHash()), "the new password must work");
        assertNotEquals(NEW_PASSWORD, user.getPasswordHash(), "the password is stored hashed");
        assertTrue(user.getPasswordHash().startsWith("$2"), "hashed with the project's PasswordEncoder (BCrypt)");
    }

    @Test
    void emailMatchIgnoresCaseAndSurroundingSpacesInTheCode() throws Exception {
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        String code = requestCode();
        service.resetPassword("  SAM@Example.com ", " " + code + " ", NEW_PASSWORD);
        assertTrue(encoder.matches(NEW_PASSWORD, user.getPasswordHash()));
    }

    // ------------------------------------------------------------------ storage

    @Test
    void onlyAKeyedHashOfTheCodeIsStored_inItsOwnTable() throws Exception {
        String code = requestCode();

        PasswordResetChallenge row = store.get(user.getId());
        assertEquals(64, row.getCodeHash().length());
        assertTrue(row.getCodeHash().matches("[0-9a-f]{64}"));
        assertFalse(row.getCodeHash().contains(code), "the code itself must not be stored");
        String bareSha = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        assertNotEquals(bareSha, row.getCodeHash(), "the stored value must be keyed, not a bare SHA-256");

        // A different pepper produces a different hash, so a leaked table is useless without the pepper.
        PasswordResetService other = new PasswordResetService(users, challenges, refreshTokens, email, encoder,
                "some-other-pepper", 15, 5, 60, 5, clock);
        store.clear();
        email.allCodes.clear();
        other.requestReset(EMAIL);
        String otherHash = store.get(user.getId()).getCodeHash();
        assertNotEquals(row.getCodeHash(), otherHash);

        // Not the email_verification table.
        assertEquals("password_reset_challenge", PasswordResetChallenge.class
                .getAnnotation(jakarta.persistence.Table.class).name());
        assertNotEquals(EmailVerification.class.getAnnotation(jakarta.persistence.Table.class).name(),
                PasswordResetChallenge.class.getAnnotation(jakarta.persistence.Table.class).name());
    }

    @Test
    void missingPepperDisablesOnlyPasswordResetAndDoesNotPreventServiceConstruction() {
        for (String pepper : new String[]{" ", "", null}) {
            PasswordResetService disabled = new PasswordResetService(
                    users, challenges, refreshTokens, email, encoder, pepper, 15, 5, 60, 5, clock);
            assertFalse(disabled.isConfigured());
            disabled.requestReset(EMAIL); // safe no-op; does not query the user table or send mail
            assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> disabled.resetPassword(EMAIL, "123456", NEW_PASSWORD));
        }
    }

    @Test
    void invalidNumericSettingsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PasswordResetService(
                users, challenges, refreshTokens, email, encoder, PEPPER, 0, 5, 60, 5, clock));
        assertThrows(IllegalArgumentException.class, () -> new PasswordResetService(
                users, challenges, refreshTokens, email, encoder, PEPPER, 15, 0, 60, 5, clock));
        assertThrows(IllegalArgumentException.class, () -> new PasswordResetService(
                users, challenges, refreshTokens, email, encoder, PEPPER, 15, 5, -1, 5, clock));
        assertThrows(IllegalArgumentException.class, () -> new PasswordResetService(
                users, challenges, refreshTokens, email, encoder, PEPPER, 15, 5, 60, 0, clock));
    }

    // ------------------------------------------------------------------ same answer for everyone

    @Test
    void unknownUnverifiedAndKnownEmails_getTheIdenticalHttpResponse_andOnlyTheVerifiedOneGetsMail() throws Exception {
        User unverified = newUser("pending@example.com", false);
        when(users.findByEmailIgnoreCase("pending@example.com")).thenReturn(Optional.of(unverified));
        when(users.findByEmailIgnoreCase("nobody@example.com")).thenReturn(Optional.empty());

        AuthController controller = new AuthController(
                mock(AuthService.class), mock(EmailVerificationService.class), service);

        ResponseEntity<PasswordResetDtos.ForgotPasswordResponse> unknown = controller.forgotPassword(forgot("nobody@example.com"));
        ResponseEntity<PasswordResetDtos.ForgotPasswordResponse> pending = controller.forgotPassword(forgot("pending@example.com"));
        assertEquals(0, email.delivered, "nothing is mailed to unknown or unverified accounts");
        assertTrue(store.isEmpty(), "no challenge is created for them");
        ResponseEntity<PasswordResetDtos.ForgotPasswordResponse> known = controller.forgotPassword(forgot(EMAIL));
        assertEquals(1, email.delivered, "the verified account got its code");

        assertEquals(HttpStatus.OK, unknown.getStatusCode());
        assertEquals(unknown.getStatusCode(), pending.getStatusCode());
        assertEquals(unknown.getStatusCode(), known.getStatusCode());
        assertEquals(unknown.getBody(), pending.getBody());
        assertEquals(unknown.getBody(), known.getBody());
        assertEquals(unknown.getHeaders(), known.getHeaders());
    }

    @Test
    void unknownUnverifiedAndCodelessAccounts_getTheSameResetRefusal() throws Exception {
        User unverified = newUser("pending@example.com", false);
        when(users.findByEmailIgnoreCase("pending@example.com")).thenReturn(Optional.of(unverified));
        when(users.findByEmailIgnoreCase("nobody@example.com")).thenReturn(Optional.empty());

        PasswordResetException unknown = refused(() -> service.resetPassword("nobody@example.com", "123456", NEW_PASSWORD));
        PasswordResetException pending = refused(() -> service.resetPassword("pending@example.com", "123456", NEW_PASSWORD));
        PasswordResetException noCode = refused(() -> service.resetPassword(EMAIL, "123456", NEW_PASSWORD));

        for (PasswordResetException ex : List.of(unknown, pending, noCode)) {
            assertEquals(CODE_REFUSED, ex.code());
            assertEquals(HttpStatus.BAD_REQUEST, ex.status());
            assertEquals(unknown.getMessage(), ex.getMessage());
        }
        assertPasswordUnchanged();
    }

    private static PasswordResetDtos.ForgotPasswordRequest forgot(String mail) {
        var r = new PasswordResetDtos.ForgotPasswordRequest();
        r.setEmail(mail);
        return r;
    }

    // ------------------------------------------------------------------ invalid / expired / consumed / locked

    @Test
    void wrongCodeIsRefusedCountedAndChangesNothing() {
        String code = requestCode();

        PasswordResetException ex = refused(() -> service.resetPassword(EMAIL, otherThan(code), NEW_PASSWORD));

        assertEquals(CODE_REFUSED, ex.code());
        assertEquals(1, store.get(user.getId()).getFailedAttempts());
        assertFalse(store.get(user.getId()).isConsumed());
        assertTrue(tokens.stream().noneMatch(RefreshToken::isRevoked));
        assertPasswordUnchanged();
        assertEquals(0, encoder.encodes.get(), "no new password hash is computed for a wrong code");
    }

    @Test
    void expiredCodeIsRefusedEvenIfCorrect_andStillValidJustBeforeExpiry() {
        String code = requestCode();
        clock.advance(Duration.ofMinutes(14).plusSeconds(59));
        service.resetPassword(EMAIL, code, NEW_PASSWORD);
        assertTrue(encoder.matches(NEW_PASSWORD, user.getPasswordHash()));
    }

    @Test
    void expiredCodeIsRefusedEvenIfCorrect() {
        String code = requestCode();
        clock.advance(Duration.ofMinutes(15));

        PasswordResetException ex = refused(() -> service.resetPassword(EMAIL, code, NEW_PASSWORD));

        assertEquals(CODE_REFUSED, ex.code());
        assertFalse(store.get(user.getId()).isConsumed());
        assertPasswordUnchanged();
    }

    @Test
    void aConsumedCodeCannotBeUsedAgain() {
        String code = requestCode();
        service.resetPassword(EMAIL, code, NEW_PASSWORD);
        int encodesAfterFirst = encoder.encodes.get();

        PasswordResetException ex = refused(() -> service.resetPassword(EMAIL, code, "AnotherPassword456"));

        assertEquals(CODE_REFUSED, ex.code());
        assertTrue(encoder.matches(NEW_PASSWORD, user.getPasswordHash()), "the second attempt must not change the password");
        assertEquals(encodesAfterFirst, encoder.encodes.get());
    }

    @Test
    void maximumFailedAttemptsLocksTheCode_evenAgainstTheCorrectCode_untilANewCodeIsRequested() {
        String code = requestCode();
        String wrong = otherThan(code);

        for (int i = 1; i <= 5; i++) {
            assertEquals(CODE_REFUSED, refused(() -> service.resetPassword(EMAIL, wrong, NEW_PASSWORD)).code());
        }
        assertEquals(5, store.get(user.getId()).getFailedAttempts());

        // Brute force cannot continue: the right code no longer works either, and the counter stops at the limit.
        assertEquals(CODE_REFUSED, refused(() -> service.resetPassword(EMAIL, code, NEW_PASSWORD)).code());
        assertEquals(5, store.get(user.getId()).getFailedAttempts());
        assertPasswordUnchanged();

        // A fresh code resets the counter.
        clock.advance(Duration.ofSeconds(61));
        String fresh = requestCode();
        assertEquals(0, store.get(user.getId()).getFailedAttempts());
        service.resetPassword(EMAIL, fresh, NEW_PASSWORD);
        assertTrue(encoder.matches(NEW_PASSWORD, user.getPasswordHash()));
    }

    @Test
    void fourWrongGuessesDoNotLockTheCode() {
        String code = requestCode();
        for (int i = 0; i < 4; i++) {
            refused(() -> service.resetPassword(EMAIL, otherThan(code), NEW_PASSWORD));
        }
        service.resetPassword(EMAIL, code, NEW_PASSWORD);
        assertTrue(encoder.matches(NEW_PASSWORD, user.getPasswordHash()));
    }

    // ------------------------------------------------------------------ previous code invalidation

    @Test
    void anOlderCodeStopsWorkingOnceANewOneIsIssued() {
        String oldCode = requestCode();
        clock.advance(Duration.ofSeconds(61));
        String newCode = requestCode();
        Assumptions.assumeTrue(!oldCode.equals(newCode), "the two random codes collided (1 in a million)");

        assertEquals(CODE_REFUSED, refused(() -> service.resetPassword(EMAIL, oldCode, NEW_PASSWORD)).code());
        assertPasswordUnchanged();
        service.resetPassword(EMAIL, newCode, NEW_PASSWORD);
        assertTrue(encoder.matches(NEW_PASSWORD, user.getPasswordHash()));
        assertEquals(1, store.size(), "one challenge row per user: the new code replaced the old one");
    }

    // ------------------------------------------------------------------ cooldown and hourly limit

    @Test
    void requestsDuringTheCooldownSendNothing_andAreAllowedAfterIt() {
        requestCode();
        clock.advance(Duration.ofSeconds(20));

        service.requestReset(EMAIL);                           // silently ignored, no exception
        assertEquals(1, email.delivered, "nothing may be sent during the cooldown");

        clock.advance(Duration.ofSeconds(40));
        service.requestReset(EMAIL);
        assertEquals(2, email.delivered);
    }

    @Test
    void theCodeFromTheFirstMailStillWorksWhenACooldownRequestWasIgnored() {
        String code = requestCode();
        clock.advance(Duration.ofSeconds(10));
        service.requestReset(EMAIL);

        service.resetPassword(EMAIL, code, NEW_PASSWORD);
        assertTrue(encoder.matches(NEW_PASSWORD, user.getPasswordHash()));
    }

    @Test
    void hourlyLimitStopsRequests_andResetsWhenTheHourHasPassed() {
        for (int i = 0; i < 5; i++) {
            clock.advance(Duration.ofSeconds(61));
            service.requestReset(EMAIL);
        }
        assertEquals(5, email.delivered);

        clock.advance(Duration.ofSeconds(61));
        service.requestReset(EMAIL);                           // over the cap: silently ignored
        assertEquals(5, email.delivered);
        assertEquals(5, store.get(user.getId()).getSendCount());

        clock.advance(Duration.ofHours(1));
        service.requestReset(EMAIL);
        assertEquals(6, email.delivered);
        assertEquals(1, store.get(user.getId()).getSendCount(), "a new window starts counting again");
    }

    // ------------------------------------------------------------------ delivery failure

    @Test
    void deliveryFailureIsInvisibleToTheCaller_storesNothing_andStartsNoCooldown() throws Exception {
        AuthController controller = new AuthController(
                mock(AuthService.class), mock(EmailVerificationService.class), service);
        ResponseEntity<PasswordResetDtos.ForgotPasswordResponse> fine = controller.forgotPassword(forgot("nobody@example.com"));

        email.failing = true;
        ResponseEntity<PasswordResetDtos.ForgotPasswordResponse> failed = controller.forgotPassword(forgot(EMAIL));

        assertEquals(fine.getStatusCode(), failed.getStatusCode());
        assertEquals(fine.getBody(), failed.getBody(), "a delivery failure must not reveal that the account exists");
        assertEquals(0, email.delivered);
        assertTrue(store.isEmpty(), "no code is stored when it could not be mailed");

        email.failing = false;
        service.requestReset(EMAIL);                           // same instant: there is no cooldown to wait for
        assertEquals(1, email.delivered);
        service.resetPassword(EMAIL, email.lastCode(), NEW_PASSWORD);
        assertTrue(encoder.matches(NEW_PASSWORD, user.getPasswordHash()));
    }

    @Test
    void deliveryFailureLeavesThePreviousCodeValid() {
        String firstCode = requestCode();
        clock.advance(Duration.ofSeconds(61));
        email.failing = true;

        service.requestReset(EMAIL);                           // does not throw

        email.failing = false;
        service.resetPassword(EMAIL, firstCode, NEW_PASSWORD);
        assertTrue(encoder.matches(NEW_PASSWORD, user.getPasswordHash()));
    }

    @Test
    void anyMailerRuntimeFailureIsSwallowedToo() {
        EmailService exploding = (to, subject, body) -> { throw new IllegalStateException("boom"); };
        PasswordResetService s = new PasswordResetService(users, challenges, refreshTokens, exploding, encoder, PEPPER,
                15, 5, 60, 5, clock);

        assertDoesNotThrow(() -> s.requestReset(EMAIL));
        assertTrue(store.isEmpty());
    }

    // ------------------------------------------------------------------ ASCII codes whatever the locale

    @Test
    void generatedCodesAreAlwaysSixDigitsAndWellSpread() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 5000; i++) {
            String c = service.generateCode();
            assertTrue(c.matches("[0-9]{6}"), c);
            seen.add(c);
        }
        assertTrue(seen.size() > 4000, "codes look far too repetitive: " + seen.size());
    }

    @Test
    void codesAndMailAreAsciiDigitsWhateverTheDefaultLocale() {
        Locale original = Locale.getDefault();
        try {
            for (Locale locale : new Locale[]{
                    Locale.forLanguageTag("ar-EG"), Locale.forLanguageTag("ar-SA"), Locale.forLanguageTag("fa-IR"),
                    Locale.forLanguageTag("hi-IN-u-nu-deva"), Locale.forLanguageTag("th-TH-u-nu-thai"), Locale.ROOT}) {
                Locale.setDefault(locale);
                for (int i = 0; i < 300; i++) {
                    String c = service.generateCode();
                    assertEquals(6, c.length(), locale + " " + c);
                    assertTrue(c.chars().allMatch(ch -> ch >= '0' && ch <= '9'), locale + " produced " + c);
                }
                email.allCodes.clear();
                email.bodies.clear();
                store.clear();
                clock.advance(Duration.ofHours(2));
                service.requestReset(EMAIL);
                String mailed = email.lastCode();
                assertTrue(mailed.chars().allMatch(ch -> ch >= '0' && ch <= '9'), locale.toString());
                assertTrue(email.bodies.get(email.bodies.size() - 1).contains("15 minutes"), locale.toString());
                // The mailed code must still verify under that locale.
                service.resetPassword(EMAIL, mailed, NEW_PASSWORD + locale.toLanguageTag());
            }
        } finally {
            Locale.setDefault(original);
        }
    }

    // ------------------------------------------------------------------ concurrency

    @Test
    void concurrentResetsWithTheSameCode_succeedExactlyOnce() throws Exception {
        String code = requestCode();
        int threads = 12;
        encoder.encodes.set(0);
        // Every thread reads the still-unconsumed challenge and passes the hash comparison BEFORE any of them consumes:
        // only the atomic conditional UPDATE decides the winner.
        readBarrier = new CyclicBarrier(threads);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String password = "ConcurrentPassword" + i;
                results.add(pool.submit(() -> {
                    try {
                        service.resetPassword(EMAIL, code, password);
                        return "OK:" + password;
                    } catch (PasswordResetException ex) {
                        return ex.code();
                    }
                }));
            }
            List<String> outcomes = new ArrayList<>();
            for (Future<String> f : results) outcomes.add(f.get(20, TimeUnit.SECONDS));

            List<String> winners = outcomes.stream().filter(o -> o.startsWith("OK:")).toList();
            assertEquals(1, winners.size(), "exactly one request may consume the code: " + outcomes);
            assertEquals(threads - 1, outcomes.stream().filter(CODE_REFUSED::equals).count());
            assertEquals(1, encoder.encodes.get(), "the password hash is computed only by the winner");
            assertTrue(encoder.matches(winners.get(0).substring(3), user.getPasswordHash()),
                    "the stored password is the winner's");
            assertTrue(store.get(user.getId()).isConsumed());
        } finally {
            readBarrier = null;
            pool.shutdownNow();
        }
    }

    // ------------------------------------------------------------------ nothing secret is logged

    @Test
    void noLogLineEverContainsACodeAnEmailAddressOrAPassword() {
        email.failing = true;
        service.requestReset(EMAIL);                           // logs a warning
        email.failing = false;
        String code = requestCode();
        clock.advance(Duration.ofSeconds(61));
        email.failing = true;
        service.requestReset(EMAIL);                           // another warning
        email.failing = false;
        refused(() -> service.resetPassword(EMAIL, otherThan(code), NEW_PASSWORD));
        service.resetPassword(EMAIL, code, NEW_PASSWORD);

        assertFalse(logs.list.isEmpty(), "the failed sends should have been logged");
        for (ILoggingEvent event : logs.list) {
            String line = event.getFormattedMessage();
            for (String sent : email.allCodes) assertFalse(line.contains(sent), line);
            assertFalse(line.contains(EMAIL), "the address must not be logged");
            assertFalse(line.contains(NEW_PASSWORD) || line.contains(OLD_PASSWORD), "passwords must not be logged");
            assertNull(event.getThrowableProxy(), "no exception (and so no message) is attached to log lines");
        }
    }

    // ------------------------------------------------------------------ email verification is untouched

    @Test
    void existingEmailVerificationBehaviourIsUnchanged_andTheTwoCodeKindsAreNotInterchangeable() throws Exception {
        // A brand-new, unverified account with the EXISTING verification service (its own fake table).
        User fresh = newUser("fresh@example.com", false);
        when(users.findByEmailIgnoreCase("fresh@example.com")).thenReturn(Optional.of(fresh));
        EmailVerificationRepository verificationCodes = mock(EmailVerificationRepository.class);
        Map<UUID, EmailVerification> verificationStore = new ConcurrentHashMap<>();
        when(verificationCodes.findByUserId(any())).thenAnswer(inv ->
                Optional.ofNullable(verificationStore.get((UUID) inv.getArgument(0))));
        when(verificationCodes.save(any(EmailVerification.class))).thenAnswer(inv -> {
            EmailVerification v = inv.getArgument(0);
            verificationStore.put(v.getUserId(), v);
            return v;
        });
        RecordingEmail verificationMail = new RecordingEmail();
        EmailVerificationService verification = new EmailVerificationService(
                users, verificationCodes, verificationMail, "verification-pepper", 15, 5, 60, 5, clock);
        verification.issueForNewUser(fresh);
        String verificationCode = verificationMail.lastCode();

        // Forgot password does nothing for the unverified account and never touches the verification row.
        service.requestReset("fresh@example.com");
        assertEquals(0, email.delivered);
        assertTrue(store.isEmpty());
        assertEquals(1, verificationStore.size());
        assertFalse(verificationStore.get(fresh.getId()).isConsumed());

        // A verification code is not a reset code.
        assertEquals(CODE_REFUSED, refused(() -> service.resetPassword("fresh@example.com", verificationCode, NEW_PASSWORD)).code());
        assertTrue(encoder.matches(OLD_PASSWORD, fresh.getPasswordHash()));

        // Verification still works exactly as before.
        verification.verify("fresh@example.com", verificationCode);
        assertTrue(fresh.isEmailVerified());
        assertTrue(verificationStore.get(fresh.getId()).isConsumed());

        // Now verified: forgot password works, and its code is not a verification code (and vice versa).
        service.requestReset("fresh@example.com");
        assertEquals(1, email.delivered);
        String resetCode = email.lastCode();
        assertEquals(1, verificationStore.size(), "the reset code is not stored in the verification table");
        assertEquals("EMAIL_CODE_INVALID",
                assertThrows(EmailVerificationException.class, () -> verification.verify("fresh@example.com", resetCode)).code());
        service.resetPassword("fresh@example.com", resetCode, NEW_PASSWORD);
        assertTrue(encoder.matches(NEW_PASSWORD, fresh.getPasswordHash()));
    }
}
