package com.powerpost.controller;

import com.powerpost.dto.response.ConversationResponse;
import com.powerpost.dto.response.MessageResponse;
import com.powerpost.service.ChatService;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Chat history over REST; sending and receipts go over the WebSocket (message.send / message.read). */
@RestController
@RequestMapping(path = "/api/v1/conversations", produces = MediaType.APPLICATION_JSON_VALUE)
public class ConversationController {

    private final ChatService chatService;

    public ConversationController(ChatService chatService) {
        this.chatService = chatService;
    }

    @GetMapping
    public List<ConversationResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return chatService.listConversations(Long.valueOf(jwt.getSubject()));
    }

    @GetMapping("/{username}/messages")
    public List<MessageResponse> messages(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("username") String username,
            @RequestParam(name = "before", required = false) Long before,
            @RequestParam(name = "limit", required = false) Integer limit
    ) {
        return chatService.listMessages(Long.valueOf(jwt.getSubject()), username, before, limit);
    }
}
