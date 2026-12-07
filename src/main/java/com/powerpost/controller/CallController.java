package com.powerpost.controller;

import com.powerpost.call.CallStore;
import com.powerpost.dto.response.CallHistoryResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Call history. Placing and answering calls goes over the WebSocket (call.* / rtc.*). */
@RestController
@RequestMapping(path = "/api/v1/calls", produces = MediaType.APPLICATION_JSON_VALUE)
public class CallController {

    private final CallStore callStore;

    public CallController(CallStore callStore) {
        this.callStore = callStore;
    }

    @GetMapping
    public List<CallHistoryResponse> history(@AuthenticationPrincipal Jwt jwt) {
        return callStore.history(Long.valueOf(jwt.getSubject()));
    }
}
