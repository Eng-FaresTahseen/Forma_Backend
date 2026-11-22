package com.ft.forma.service;

import com.ft.forma.dto.*;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.RefreshToken;
import com.ft.forma.repository.UserRepository;
import com.ft.forma.repository.RefreshTokenRepository;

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
import java.util.Optional;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    private final SecureRandom secureRandom = new SecureRandom();

    private static final Duration ACCESS_DURATION =
            Duration.ofHours(1);

    private static final Duration REFRESH_DURATION =
            Duration.ofDays(90);

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    // SIGN UP

    @Transactional
    public AuthResponse register(SignupRequest request) {

        if (userRepository.existsByEmail(request.getEmail())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Email already registered"
            );
        }

        String passwordHash =
                passwordEncoder.encode(request.getPassword());

        User user = new User(
                generatePublicId(),
                request.getName(),
                passwordHash,
                request.getEmail()
        );

        User savedUser = userRepository.save(user);

        return issueTokens(savedUser);
    }

    // LOGIN

    @Transactional
    public AuthResponse login(LoginRequest request) {

        User user = userRepository.findByEmail(request.getEmail())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Invalid credentials"
                ));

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

        return issueTokens(user);
    }

    // REFRESH

    @Transactional
    public AuthResponse refresh(String rawToken) {

        String hash = hashToken(rawToken);

        RefreshToken oldToken =
                refreshTokenRepository.findByTokenHash(hash)
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED,
                                "Invalid refresh token"
                        ));

        if (oldToken.isRevoked() ||
                !oldToken.getExpiresAt().isAfter(Instant.now())) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Refresh token expired or revoked"
            );
        }

        User user = oldToken.getUser();

        oldToken.revoke();

        return issueTokens(user);
    }

    // LOGOUT

    @Transactional
    public void logout(String rawToken) {

        String tokenHash = hashToken(rawToken);

        refreshTokenRepository.findByTokenHash(tokenHash)
                .filter(token -> !token.isRevoked())
                .ifPresent(RefreshToken::revoke);
    }

    // ISSUE BOTH TOKENS

    private AuthResponse issueTokens(User user) {

        String accessToken =
                jwtService.generateToken(user.getId().toString());

        String refreshToken = generateRefreshToken();

        String refreshHash = hashToken(refreshToken);

        RefreshToken entity = new RefreshToken(
                user,
                refreshHash,
                Instant.now().plus(REFRESH_DURATION)
        );

        refreshTokenRepository.save(entity);

        return new AuthResponse(
                accessToken,
                refreshToken,
                "Bearer",
                ACCESS_DURATION.toSeconds(),
                REFRESH_DURATION.toSeconds(),
                user.getPublicId()
        );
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
            id = String.format(
                    "%08d",
                    secureRandom.nextInt(100_000_000)
            );

        } while (userRepository.existsByPublicId(id));

        return id;
    }
}