package com.powerpost.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.powerpost.enums.CallMedia;

import java.time.Instant;

/**
 * One row of the call history as the viewer sees it.
 * {@code status}: completed | missed | rejected | failed | cancelled (CallHistoryItem prop).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CallHistoryResponse(
        String id,
        String peer,
        String direction,
        CallMedia media,
        String status,
        Instant startedAt,
        Integer duration,
        PublicUserResponse user
) {
}
