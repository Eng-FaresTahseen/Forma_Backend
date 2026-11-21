package com.ft.forma.dto;

public class AuthResponse {

    private final String accessToken;
    private final String tokenType;
    private final long expiresIn;
    private final String publicId;

    public AuthResponse(
            String accessToken,
            String tokenType,
            long expiresIn,
            String publicId
    ) {
        this.accessToken = accessToken;
        this.tokenType = tokenType;
        this.expiresIn = expiresIn;
        this.publicId = publicId;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public String getTokenType() {
        return tokenType;
    }

    public long getExpiresIn() {
        return expiresIn;
    }

    public String getPublicId() {
        return publicId;
    }
}