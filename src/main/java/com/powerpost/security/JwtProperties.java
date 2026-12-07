package com.powerpost.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.Base64;

@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(
        String secretBase64,
        long accessTokenTtlSeconds,
        long refreshTokenTtlDays
) {
    public SecretKey hmacKey() {
        if (secretBase64 == null || secretBase64.isBlank()) {
            throw new IllegalStateException("JWT_SECRET_BASE64 must be set in the local environment.");
        }

        final byte[] secret;
        try {
            secret = Base64.getDecoder().decode(secretBase64);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("JWT_SECRET_BASE64 must be valid Base64.", exception);
        }

        if (secret.length < 32) {
            throw new IllegalStateException("JWT_SECRET_BASE64 must decode to at least 32 bytes.");
        }
        if (accessTokenTtlSeconds <= 0 || refreshTokenTtlDays <= 0) {
            throw new IllegalStateException("JWT token lifetimes must be positive.");
        }

        return new SecretKeySpec(secret, "HmacSHA256");
    }
}
