package com.ft.forma.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * signup / login: {user, accessToken, refreshToken}.
 * refresh: {accessToken, refreshToken} (user is null and left out).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuthResponse(
        UserDto user,
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn,
        long refreshExpiresIn
) {}
