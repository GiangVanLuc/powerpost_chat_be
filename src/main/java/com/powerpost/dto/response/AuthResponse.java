package com.powerpost.dto.response;

public record AuthResponse(
        String accessToken,
        long expiresIn,
        String refreshToken,
        UserResponse user
) {
}
