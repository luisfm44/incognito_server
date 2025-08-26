package co.com.middleware.cypher.registry;

import io.netty.channel.Channel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class ChatRegistry {
    public static record Invite(String token, String conversationId, String inviterId, Instant expiresAt, boolean consumed) {}

    private final Map<String, Channel> onlineUsers = new ConcurrentHashMap<>(); // userId -> channel
    private final Map<String, Set<String>> conversationMembers = new ConcurrentHashMap<>(); // conversationId -> userIds
    private final Map<String, Invite> invites = new ConcurrentHashMap<>(); // token -> Invite

    private final long inviteTtlSeconds;

    public ChatRegistry(@Value("${app.invite.ttl-seconds:600}") long inviteTtlSeconds) {
        this.inviteTtlSeconds = inviteTtlSeconds;
    }

    // ===== Online users =====
    public void setOnline(String userId, Channel ch) { onlineUsers.put(userId, ch); }
    public void removeByChannel(Channel ch) { onlineUsers.entrySet().removeIf(e -> e.getValue().equals(ch)); }
    public Optional<Channel> channelOf(String userId) { return Optional.ofNullable(onlineUsers.get(userId)); }

    // ===== Conversations =====
    public String createConversation(String creatorUserId) {
        String cid = UUID.randomUUID().toString();
        conversationMembers.computeIfAbsent(cid, k -> ConcurrentHashMap.newKeySet()).add(creatorUserId);
        return cid;
    }

    public void addParticipant(String conversationId, String userId) {
        conversationMembers.computeIfAbsent(conversationId, k -> ConcurrentHashMap.newKeySet()).add(userId);
    }

    public boolean isMember(String conversationId, String userId) {
        return conversationMembers.getOrDefault(conversationId, Collections.emptySet()).contains(userId);
    }

    public Set<String> members(String conversationId) {
        return Collections.unmodifiableSet(conversationMembers.getOrDefault(conversationId, Collections.emptySet()));
    }

    // ===== Invites =====
    public Invite createInvite(String conversationId, String inviterId) {
        String token = UUID.randomUUID().toString();
        Invite invite = new Invite(token, conversationId, inviterId, Instant.now().plusSeconds(inviteTtlSeconds), false);
        invites.put(token, invite);
        return invite;
    }

    public Optional<Invite> consumeInvite(String token) {
        Invite inv = invites.get(token);
        if (inv == null) return Optional.empty();
        if (inv.consumed()) return Optional.empty();
        if (Instant.now().isAfter(inv.expiresAt())) return Optional.empty();
        Invite used = new Invite(inv.token(), inv.conversationId(), inv.inviterId(), inv.expiresAt(), true);
        invites.put(token, used);
        return Optional.of(used);
    }
}