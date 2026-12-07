package com.powerpost.service;

import com.powerpost.dto.response.ConversationResponse;
import com.powerpost.dto.response.MessageResponse;
import com.powerpost.dto.response.PublicUserResponse;
import com.powerpost.entity.Conversation;
import com.powerpost.entity.ConversationMember;
import com.powerpost.entity.Message;
import com.powerpost.entity.MessageReceipt;
import com.powerpost.entity.User;
import com.powerpost.enums.AccountStatus;
import com.powerpost.mapper.UserMapper;
import com.powerpost.realtime.PresenceService;
import com.powerpost.realtime.RealtimeSessionRegistry;
import com.powerpost.repository.ConversationMemberRepository;
import com.powerpost.repository.ConversationRepository;
import com.powerpost.repository.FriendshipRepository;
import com.powerpost.repository.MessageReceiptRepository;
import com.powerpost.repository.MessageRepository;
import com.powerpost.repository.UserRepository;
import com.powerpost.util.TimeUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 1-1 chat (DEV-2): conversations, messages and receipts.
 *
 * <p>Sending is idempotent: (sender_id, client_message_id) is UNIQUE, so a frame resent after a
 * reconnect returns the stored message instead of creating a second one. Realtime frames are only
 * pushed after the transaction that stored the change has committed.
 *
 * <p>Status of a message for its sender: {@code sent} (stored) -> {@code delivered} (pushed to an
 * open tab of the recipient) -> {@code read} (recipient opened the conversation).
 */
@Service
public class ChatService {

    public static final int MAX_LENGTH = 2000;
    public static final int MAX_CLIENT_ID_LENGTH = 64;
    private static final int DEFAULT_PAGE = 50;
    private static final int MAX_PAGE = 100;

    private final UserRepository users;
    private final ConversationRepository conversations;
    private final ConversationMemberRepository members;
    private final MessageRepository messages;
    private final MessageReceiptRepository receipts;
    private final FriendshipRepository friendships;
    private final FriendService friendService;
    private final UserMapper userMapper;
    private final PresenceService presence;
    private final RealtimeSessionRegistry sessions;
    private final TransactionTemplate tx;
    private final TransactionTemplate txNew;

    public ChatService(
            UserRepository users,
            ConversationRepository conversations,
            ConversationMemberRepository members,
            MessageRepository messages,
            MessageReceiptRepository receipts,
            FriendshipRepository friendships,
            FriendService friendService,
            UserMapper userMapper,
            PresenceService presence,
            RealtimeSessionRegistry sessions,
            PlatformTransactionManager transactionManager
    ) {
        this.users = users;
        this.conversations = conversations;
        this.members = members;
        this.messages = messages;
        this.receipts = receipts;
        this.friendships = friendships;
        this.friendService = friendService;
        this.userMapper = userMapper;
        this.presence = presence;
        this.sessions = sessions;
        this.tx = new TransactionTemplate(transactionManager);
        this.txNew = new TransactionTemplate(transactionManager);
        this.txNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ------------------------------------------------------------------ send

    /** What {@link #send} stored, enough to push the realtime frames after commit. */
    record Stored(Long messageId, String clientId, Long recipientId, String recipientUsername,
                  MessageResponse forRecipient, boolean duplicate, String currentStatus) {
    }

    /**
     * Stores a message from {@code senderId} to {@code toUsername}, then pushes
     * {@code message.status} to the sender and {@code message.new} to the recipient.
     */
    public void send(Long senderId, String senderUsername, String toUsername, String text, String clientId) {
        String cleanClientId = clientId == null ? "" : clientId.trim();
        if (cleanClientId.isEmpty() || cleanClientId.length() > MAX_CLIENT_ID_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "clientId is required (max 64 characters).");
        }
        if (text == null || text.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Message cannot be empty.");
        }
        if (text.length() > MAX_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MESSAGE_TOO_LONG", "Message is longer than " + MAX_LENGTH + " characters.");
        }

        Stored stored = tx.execute(status -> findDuplicate(senderId, cleanClientId));
        if (stored == null) {
            User recipient = tx.execute(status -> checkRecipient(senderId, toUsername));
            Conversation conversation = getOrCreateConversation(senderId, recipient.getId());
            try {
                stored = txNew.execute(status -> insert(senderId, recipient, conversation.getId(), cleanClientId, text));
            } catch (DataIntegrityViolationException exception) {
                // The same frame arrived twice at the same moment (e.g. two reconnects); keep the first.
                stored = tx.execute(status -> findDuplicate(senderId, cleanClientId));
                if (stored == null) {
                    throw exception;
                }
            }
        }
        publishSent(senderId, stored);
    }

    private Stored findDuplicate(Long senderId, String clientId) {
        return messages.findBySenderAndClientId(senderId, clientId).map(message -> {
            Long conversationId = message.getConversation().getId();
            ConversationMember other = members.findPeersOf(senderId).stream()
                    .filter(m -> m.getConversationId().equals(conversationId))
                    .findFirst().orElse(null);
            MessageReceipt receipt = receipts.findByMessageIds(List.of(message.getId())).stream().findFirst().orElse(null);
            String recipientUsername = other == null ? null : other.getUser().getUsername();
            return new Stored(message.getId(), clientId, other == null ? null : other.getUserId(), recipientUsername,
                    null, true, statusOf(receipt));
        }).orElse(null);
    }

    private User checkRecipient(Long senderId, String toUsername) {
        User recipient = findUser(toUsername);
        if (recipient.getId().equals(senderId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_MESSAGE", "You cannot message yourself.");
        }
        if (!friendService.areFriends(senderId, recipient.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NOT_FRIENDS", "You can only message your friends.");
        }
        return recipient;
    }

    private Stored insert(Long senderId, User recipient, Long conversationId, String clientId, String text) {
        User sender = users.getReferenceById(senderId);
        Conversation conversation = conversations.getReferenceById(conversationId);
        Message message = messages.saveAndFlush(new Message(conversation, sender, clientId, text));
        receipts.save(new MessageReceipt(message.getId(), recipient.getId()));
        String senderUsername = users.findById(senderId).map(User::getUsername).orElseThrow();
        MessageResponse forRecipient = new MessageResponse(message.getId(), null, senderUsername, senderUsername,
                message.getContent(), TimeUtils.toInstant(message.getCreatedAt()), null);
        return new Stored(message.getId(), clientId, recipient.getId(), recipient.getUsername(), forRecipient, false, "sent");
    }

    /**
     * One conversation per pair, created on the first message. Runs in its own transaction: if the
     * other person creates it at the same instant, the UNIQUE direct_key rejects our insert and we
     * simply read theirs.
     */
    Conversation getOrCreateConversation(Long userA, Long userB) {
        String key = Conversation.directKey(userA, userB);
        Conversation existing = tx.execute(status -> conversations.findByDirectKey(key).orElse(null));
        if (existing != null) {
            return existing;
        }
        try {
            return txNew.execute(status -> {
                Conversation created = conversations.saveAndFlush(new Conversation(key));
                members.save(new ConversationMember(created.getId(), userA));
                members.save(new ConversationMember(created.getId(), userB));
                return created;
            });
        } catch (DataIntegrityViolationException exception) {
            return tx.execute(status -> conversations.findByDirectKey(key).orElseThrow(() -> exception));
        }
    }

    private void publishSent(Long senderId, Stored stored) {
        Map<String, Object> ack = statusFrame(stored.clientId(), stored.messageId(), stored.recipientUsername(), stored.currentStatus());
        sessions.sendToUser(senderId, "message.status", ack);
        if (stored.duplicate() || stored.recipientId() == null) {
            return;
        }
        sessions.sendToUser(stored.recipientId(), "message.new", stored.forRecipient());
        if (presence.isOnline(stored.recipientId())) {
            Boolean changed = tx.execute(status -> receipts.findById(new MessageReceipt.Key(stored.messageId(), stored.recipientId()))
                    .map(MessageReceipt::markDelivered).orElse(false));
            if (Boolean.TRUE.equals(changed)) {
                sessions.sendToUser(senderId, "message.status",
                        statusFrame(stored.clientId(), stored.messageId(), stored.recipientUsername(), "delivered"));
            }
        }
    }

    // ------------------------------------------------------------------ receipts

    /** I opened the conversation with {@code peerUsername}: mark their messages read and tell them. */
    public void markRead(Long meId, String meUsername, String peerUsername) {
        record ReadMessage(Long senderId, Long id, String clientId) {
        }
        List<ReadMessage> changed = tx.execute(status -> {
            User peer = users.findByUsernameIgnoreCase(normalize(peerUsername)).orElse(null);
            if (peer == null) {
                return List.<ReadMessage>of();
            }
            Conversation conversation = conversations.findByDirectKey(Conversation.directKey(meId, peer.getId())).orElse(null);
            if (conversation == null) {
                return List.<ReadMessage>of();
            }
            List<ReadMessage> result = new ArrayList<>();
            for (MessageReceipt receipt : receipts.findUnread(meId, conversation.getId())) {
                if (receipt.markRead()) {
                    Message m = receipt.getMessage();
                    result.add(new ReadMessage(m.getSender().getId(), m.getId(), m.getClientMessageId()));
                }
            }
            return result;
        });
        for (ReadMessage m : changed) {
            sessions.sendToUser(m.senderId(), "message.status", statusFrame(m.clientId(), m.id(), meUsername, "read"));
        }
    }

    /** First tab of a user connected: everything sent while they were offline is now delivered. */
    public void deliverPending(Long userId) {
        record Delivered(Long senderId, Long id, String clientId) {
        }
        String[] username = new String[1];
        List<Delivered> changed = tx.execute(status -> {
            username[0] = users.findById(userId).map(User::getUsername).orElse(null);
            List<Delivered> result = new ArrayList<>();
            for (MessageReceipt receipt : receipts.findUndelivered(userId)) {
                if (receipt.markDelivered()) {
                    Message m = receipt.getMessage();
                    result.add(new Delivered(m.getSender().getId(), m.getId(), m.getClientMessageId()));
                }
            }
            return result;
        });
        for (Delivered d : changed) {
            sessions.sendToUser(d.senderId(), "message.status", statusFrame(d.clientId(), d.id(), username[0], "delivered"));
        }
    }

    // ------------------------------------------------------------------ REST reads

    public List<ConversationResponse> listConversations(Long meId) {
        return tx.execute(status -> {
            Map<Long, User> peerByConversation = new HashMap<>();
            for (ConversationMember member : members.findPeersOf(meId)) {
                peerByConversation.put(member.getConversationId(), member.getUser());
            }
            if (peerByConversation.isEmpty()) {
                return List.<ConversationResponse>of();
            }
            Map<Long, Message> lastByConversation = messages.findLastMessages(peerByConversation.keySet()).stream()
                    .collect(Collectors.toMap(m -> m.getConversation().getId(), Function.identity()));
            Map<Long, Long> unread = new HashMap<>();
            for (Object[] row : receipts.countUnreadByConversation(meId)) {
                unread.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
            }
            List<Long> mine = lastByConversation.values().stream()
                    .filter(m -> m.getSender().getId().equals(meId)).map(Message::getId).toList();
            Map<Long, MessageReceipt> receiptByMessage = mine.isEmpty() ? Map.of()
                    : receipts.findByMessageIds(mine).stream().collect(Collectors.toMap(MessageReceipt::getMessageId, Function.identity(), (a, b) -> a));
            Set<Long> friendIds = new HashSet<>(friendships.findFriendIds(meId));

            List<ConversationResponse> result = new ArrayList<>();
            lastByConversation.values().stream()
                    .sorted(Comparator.comparing(Message::getId).reversed())
                    .forEach(last -> {
                        Long conversationId = last.getConversation().getId();
                        User peer = peerByConversation.get(conversationId);
                        PublicUserResponse peerView = userMapper.toPublic(peer, friendIds.contains(peer.getId()));
                        result.add(new ConversationResponse(peerView,
                                toView(last, peer.getUsername(), meId, receiptByMessage.get(last.getId())),
                                unread.getOrDefault(conversationId, 0L)));
                    });
            return result;
        });
    }

    /** Newest {@code limit} messages before message id {@code before}, oldest first. */
    public List<MessageResponse> listMessages(Long meId, String peerUsername, Long before, Integer limit) {
        int size = limit == null ? DEFAULT_PAGE : Math.max(1, Math.min(MAX_PAGE, limit));
        return tx.execute(status -> {
            User peer = findUser(peerUsername);
            Conversation conversation = conversations.findByDirectKey(Conversation.directKey(meId, peer.getId())).orElse(null);
            if (conversation == null) {
                return List.<MessageResponse>of();
            }
            List<Message> page = new ArrayList<>(messages.findPage(conversation.getId(), before, PageRequest.of(0, size)));
            Collections.reverse(page);
            List<Long> mine = page.stream().filter(m -> m.getSender().getId().equals(meId)).map(Message::getId).toList();
            Map<Long, MessageReceipt> receiptByMessage = new LinkedHashMap<>();
            if (!mine.isEmpty()) {
                receipts.findByMessageIds(mine).forEach(r -> receiptByMessage.put(r.getMessageId(), r));
            }
            return page.stream().map(m -> toView(m, peer.getUsername(), meId, receiptByMessage.get(m.getId()))).toList();
        });
    }

    // ------------------------------------------------------------------ helpers

    private static MessageResponse toView(Message m, String peerUsername, Long viewerId, MessageReceipt receipt) {
        boolean mine = m.getSender().getId().equals(viewerId);
        return new MessageResponse(
                m.getId(),
                mine ? m.getClientMessageId() : null,
                peerUsername,
                m.getSender().getUsername(),
                m.getContent(),
                TimeUtils.toInstant(m.getCreatedAt()),
                mine ? statusOf(receipt) : null
        );
    }

    private static String statusOf(MessageReceipt receipt) {
        if (receipt == null) {
            return "sent";
        }
        if (receipt.getReadAt() != null) {
            return "read";
        }
        return receipt.getDeliveredAt() != null ? "delivered" : "sent";
    }

    private static Map<String, Object> statusFrame(String clientId, Long id, String peer, String status) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("clientId", clientId);
        data.put("id", id);
        data.put("peer", peer);
        data.put("status", status);
        return data;
    }

    private User findUser(String username) {
        if (username == null || username.isBlank()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User was not found.");
        }
        return users.findByUsernameIgnoreCase(normalize(username))
                .filter(u -> u.getAccountStatus() == AccountStatus.ACTIVE)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User was not found."));
    }

    static String normalize(String username) {
        String value = username == null ? "" : username.trim();
        if (value.startsWith("@")) {
            value = value.substring(1);
        }
        return value.toLowerCase(Locale.ROOT);
    }
}
