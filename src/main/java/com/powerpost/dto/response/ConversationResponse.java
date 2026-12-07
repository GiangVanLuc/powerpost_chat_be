package com.powerpost.dto.response;

/** One row of the conversation list: the other person, the latest message and my unread count. */
public record ConversationResponse(PublicUserResponse peer, MessageResponse lastMessage, long unread) {
}
