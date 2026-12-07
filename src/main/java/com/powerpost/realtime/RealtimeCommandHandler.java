package com.powerpost.realtime;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Set;

/**
 * Extension point for client -> server WebSocket frames.
 *
 * <p>The connection, authentication and presence are handled once in {@link RealtimeWebSocketHandler}.
 * A module that needs new commands (chat: {@code message.send}, {@code message.read}; calls:
 * {@code call.invite}, {@code rtc.offer}, ...) only adds a Spring bean implementing this interface;
 * it does not edit the shared handler. Two beans claiming the same type stop the application at startup.
 *
 * <p>To reject a command, throw {@link com.powerpost.service.ApiException}: the sender then receives
 * {@code {"type":"error","data":{"code":...,"message":...,"requestType":...}}}.
 */
public interface RealtimeCommandHandler {

    /** Frame types this handler accepts, e.g. {@code Set.of("message.send", "message.read")}. */
    Set<String> types();

    /** Handles one frame. {@code data} is the frame's "data" object (a JSON null node if missing). */
    void handle(RealtimeContext context, String type, JsonNode data);
}
