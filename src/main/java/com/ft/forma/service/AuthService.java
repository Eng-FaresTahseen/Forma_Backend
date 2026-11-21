package com.ft.forma.service;

import com.ft.forma.dto.AuthResponse;
import com.ft.forma.dto.SignupRequest;
import com.ft.forma.entity.identity.User;
import com.ft.forma.repository.UserRepository;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    private final SecureRandom secureRandom = new SecureRandom();

    public AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    public AuthResponse register(SignupRequest request) {

        if (userRepository.existsByEmail(request.getEmail())) {
            throw new IllegalArgumentException(
                    "Email already registered"
            );
        }

        String passwordHash =
                passwordEncoder.encode(request.getPassword());

        String publicId = generatePublicId();

        User user = new User(
                publicId,
                request.getName(),
                passwordHash,
                request.getEmail()
        );

        User savedUser = userRepository.save(user);

        String token = jwtService.generateToken(
                savedUser.getId().toString()
        );

        return new AuthResponse(
                token,
                "Bearer",
                jwtService.getExpirationSeconds(),
                savedUser.getPublicId()
        );
    }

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