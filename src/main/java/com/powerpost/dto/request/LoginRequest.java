package com.powerpost.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank @Size(max = 120) String usernameOrEmail,
        @NotBlank @Size(max = 72) String password
) {
}
