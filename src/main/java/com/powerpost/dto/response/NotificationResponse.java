package com.powerpost.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.powerpost.enums.NotificationType;

import java.time.Instant;

/** Shape used by NotificationsPanel: {@code from} is the actor's username, {@code requestId} the friendship id. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record NotificationResponse(
        Long id,
        NotificationType type,
        String from,
        Long requestId,
        String text,
        Instant createdAt,
        boolean read,
        PublicUserResponse user
) {
}
