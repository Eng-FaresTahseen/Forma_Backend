package com.ft.forma.dto;

import com.ft.forma.entity.identity.User;

import java.time.Instant;

/** What the app may know about a user. Never the entity, never passwordHash. */
public record UserDto(
        String id,
        String publicId,
        String name,
        String email,
        Instant createdAt,
        boolean emailVerified
) {
    public static UserDto from(User u) {
        return new UserDto(
                u.getId().toString(),
                u.getPublicId(),
                u.getName(),
                u.getEmail(),
                u.getCreatedAt(),
                u.isEmailVerified()
        );
    }
}
