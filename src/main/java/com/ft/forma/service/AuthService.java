package com.ft.forma.service;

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
    private final SecureRandom secureRandom = new SecureRandom();

    public AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    public User register(SignupRequest request) {

        if (userRepository.existsByEmail(request.getEmail())) {
            throw new IllegalArgumentException("Email already registered");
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

        return userRepository.save(user);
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