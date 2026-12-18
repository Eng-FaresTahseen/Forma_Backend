package com.ft.forma.service;

import com.ft.forma.dto.UserDto;
import com.ft.forma.entity.identity.User;
import com.ft.forma.repository.identity.UserRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
public class UserService {

    private final UserRepository userRepository;

    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /**
     * Finds any user by their public ID (profile-facing, not the internal UUID).
     * requesterId isn't used yet but is kept so we can block self-search or add
     * rate limiting later without changing the controller signature.
     */
    @Transactional(readOnly = true)
    public UserDto searchByPublicId(UUID requesterId, String publicId) {
        User found = userRepository.findByPublicId(publicId.trim())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "No user found with that ID."));
        return UserDto.from(found);
    }
}
