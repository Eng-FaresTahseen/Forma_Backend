package com.ft.forma.service;

import com.ft.forma.dto.AdminDtos.AdminMeResponse;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.repository.identity.UserRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/** Admin identity only. Dashboard, analytics and user management arrive in Milestone 2C-3. */
@Service
public class AdminService {

    private final UserRepository userRepository;

    public AdminService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public AdminMeResponse me(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Please log in again."));
        // The route is already ADMIN-only; checking the stored role again keeps this method safe on its own.
        if (user.getRole() != UserRole.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not allowed to do that.");
        }
        return AdminMeResponse.from(user);
    }
}
