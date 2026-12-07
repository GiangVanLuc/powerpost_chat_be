package com.powerpost.dto.request;

import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @Size(max = 100) String displayName,
        @Size(max = 160) String bio,
        @Size(max = 500) String avatarUrl
) {
}
