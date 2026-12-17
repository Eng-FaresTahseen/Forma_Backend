package com.ft.forma.service;

import com.ft.forma.dto.*;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.RefreshToken;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.identity.RefreshTokenRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final EmailVerificationService emailVerificationService;

    private final SecureRandom secureRandom = new SecureRandom();

    private static final Duration ACCESS_DURATION =
            Duration.ofHours(1);

    private static final Duration REFRESH_DURATION =
            Duration.ofDays(90);

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            EmailVerificationService emailVerificationService
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.emailVerificationService = emailVerificationService;
    }

    // SIGN UP

    @Transactional
    public AuthResponse register(SignupRequest request) {

        String email = normalizeEmail(request.getEmail());

        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Email already registered"
            );
        }

        String passwordHash =
                passwordEncoder.encode(request.getPassword());

        User user = new User(
                generatePublicId(),
                request.getName().trim(),
                passwordHash,
                email
        );

        // New accounts start unverified, explicitly. Nothing in the request can change this.
        user.requireEmailVerification();

        User savedUser = userRepository.save(user);

        // Mails the first code. A delivery problem does not fail the signup: the user can use "resend".
        emailVerificationService.issueForNewUser(savedUser);

        return issueTokens(savedUser, true);
    }

    // LOGIN

    @Transactional
    public AuthResponse login(LoginRequest request) {

        User user = userRepository
                .findByEmailIgnoreCase(normalizeEmail(request.getEmail()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Invalid credentials"
                ));

        // passwordHash is nullable (accounts without a password cannot log in with one)
        if (user.getPasswordHash() == null ||
                !passwordEncoder.matches(
                        request.getPassword(),
                        user.getPasswordHash()
                )) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid credentials"
            );
        }

        return issueTokens(user, true);
    }

    // GOOGLE SIGN IN

    /**
     * Takes an identity that GoogleTokenVerifier has already verified, never request data. Found by "sub" only; an
     * email match never links accounts. New accounts get the entity defaults: role USER, plan FREE, no password.
     */
    @Transactional
    public AuthResponse signInWithGoogle(GoogleIdentity identity) {

        User user = userRepository.findByGoogleSubject(identity.subject()).orElse(null);

        if (user == null) {
            String email = normalizeEmail(identity.email());

            if (userRepository.existsByEmailIgnoreCase(email)) {
                // Look again: a concurrent first sign-in of this same Google account may have just committed.
                user = userRepository.findByGoogleSubject(identity.subject())
                        .orElseThrow(GoogleSignInException::accountExists);
            } else {
                User created = new User(generatePublicId(), identity.name(), null, email);
                created.linkGoogleSubject(identity.subject());
                created.markEmailVerified(Instant.now());
                // Flush now so a unique-constraint race fails here (GoogleSignInService retries).
                user = userRepository.saveAndFlush(created);
            }
        }

        return issueTokens(user, true);
    }

    // REFRESH

    /**
     * Rotation: the presented token is revoked and a new pair is issued.
     * A token that was already revoked coming back means it was stolen (or
     * replayed), so every refresh token of that user is revoked. The
     * revocation must survive the 401 we throw, hence noRollbackFor.
     */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public AuthResponse refresh(String rawToken) {

        String hash = hashToken(rawToken);

        RefreshToken oldToken =
                refreshTokenRepository.findByTokenHash(hash)
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED,
                                "Invalid refresh token"
                        ));

        if (oldToken.isRevoked()) {
            refreshTokenRepository
                    .findAllByUser_IdAndRevokedAtIsNull(oldToken.getUser().getId())
                    .forEach(RefreshToken::revoke);

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Refresh token expired or revoked"
            );
        }

        if (!oldToken.getExpiresAt().isAfter(Instant.now())) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Refresh token expired or revoked"
            );
        }

        User user = oldToken.getUser();

        oldToken.revoke();

        return issueTokens(user, false);
    }

    // LOGOUT

    @Transactional
    public void logout(String rawToken) {

        String tokenHash = hashToken(rawToken);

        refreshTokenRepository.findByTokenHash(tokenHash)
                .filter(token -> !token.isRevoked())
                .ifPresent(RefreshToken::revoke);
    }

    // CURRENT USER

    @Transactional(readOnly = true)
    public UserDto me(UUID userId) {
        return userRepository.findById(userId)
                .map(UserDto::from)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Please log in again."
                ));
    }

    // CHANGE PASSWORD

    /**
     * Replaces the password, revokes every refresh token of the account and issues one new pair for the calling
     * device. Access tokens are stateless: ones already issued stay valid until they expire.
     */
    @Transactional
    public AuthResponse changePassword(UUID userId, String currentPassword, String newPassword) {

        // Serialise per user, then read what a competing request committed.
        userRepository.lockById(userId);

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Please log in again."
                ));

        if (user.getPasswordHash() == null) {
            throw PasswordChangeException.notSet();
        }
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw PasswordChangeException.incorrect();
        }
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw PasswordChangeException.unchanged();
        }

        user.changePasswordHash(passwordEncoder.encode(newPassword));

        refreshTokenRepository
                .findAllByUser_IdAndRevokedAtIsNull(userId)
                .forEach(RefreshToken::revoke);

        return issueTokens(user, true);
    }

    // ISSUE BOTH TOKENS

    private AuthResponse issueTokens(User user, boolean includeUser) {

        String accessToken =
                jwtService.generateToken(user.getId().toString());

        String refreshToken = generateRefreshToken();

        // Only SHA-256(refreshToken) is stored, never the token itself.
        String refreshHash = hashToken(refreshToken);

        RefreshToken entity = new RefreshToken(
                user,
                refreshHash,
                Instant.now().plus(REFRESH_DURATION)
        );

        refreshTokenRepository.save(entity);

        return new AuthResponse(
                includeUser ? UserDto.from(user) : null,
                accessToken,
                refreshToken,
                "Bearer",
                ACCESS_DURATION.toSeconds(),
                REFRESH_DURATION.toSeconds()
        );
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    // GENERATE REFRESH TOKEN

    private String generateRefreshToken() {

        byte[] randomBytes = new byte[32];

        secureRandom.nextBytes(randomBytes);

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(randomBytes);
    }

    // HASH REFRESH TOKEN

    private String hashToken(String token) {

        try {
            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    token.getBytes(java.nio.charset.StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // GENERATE PUBLIC ID

    private String generatePublicId() {

        String id;

        do {
            // Same format as before (8 digits, leading zeros kept) but locale-independent: String.format("%08d") uses
            // the JVM default Locale and prints Arabic-Indic digits on an ar-EG machine.
            String digits = Integer.toString(secureRandom.nextInt(100_000_000));
            id = "0".repeat(8 - digits.length()) + digits;

        } while (userRepository.existsByPublicId(id));

        return id;
    }
}
