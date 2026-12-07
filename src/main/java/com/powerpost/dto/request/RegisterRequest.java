package com.powerpost.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Pattern(regexp = "[a-z0-9_]{3,20}") String username,
        @NotBlank @Email @Size(max = 120) String email,
        @NotBlank @Size(min = 8, max = 72) @Pattern(regexp = "^(?=.*\\d).*$") String password,
        @NotBlank @Size(max = 100) String displayName
) {
}
