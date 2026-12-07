package com.powerpost.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * One chat message as the viewer sees it (shape of frontend/src/mocks/data.js).
 * {@code peer} is the other person of the conversation; {@code clientId} and {@code status}
 * (sent | delivered | read) are only filled in for messages the viewer sent.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MessageResponse(
        Long id,
        String clientId,
        String peer,
        String from,
        String text,
        Instant createdAt,
        String status
) {
}
