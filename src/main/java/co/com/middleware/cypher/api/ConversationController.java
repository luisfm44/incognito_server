package co.com.middleware.cypher.api;

import co.com.middleware.cypher.api.dto.InviteAcceptDto;
import co.com.middleware.cypher.auth.JwtService;
import co.com.middleware.cypher.registry.ChatRegistry;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class ConversationController {
    private final JwtService jwt;
    private final ChatRegistry registry;

    public ConversationController(JwtService jwt, ChatRegistry registry) {
        this.jwt = jwt; this.registry = registry;
    }

    private String userFromAuth(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) throw new RuntimeException("Auth requerida");
        String token = authHeader.substring("Bearer ".length());
        return jwt.verifyAndGetUser(token);
    }

    @PostMapping("/conversations")
    public ResponseEntity<?> createConversation(@RequestHeader("Authorization") String auth) {
        String userId = userFromAuth(auth);
        String cid = registry.createConversation(userId);
        var inv = registry.createInvite(cid, userId);
        return ResponseEntity.ok(Map.of(
                "conversationId", cid,
                "inviteToken", inv.token()
        ));
    }

    @PostMapping("/invitations/accept")
    public ResponseEntity<?> acceptInvite(@RequestHeader("Authorization") String auth,
                                          @RequestBody InviteAcceptDto req) {
        String userId = userFromAuth(auth);
        var used = registry.consumeInvite(req.inviteToken());
        if (used.isEmpty()) return ResponseEntity.badRequest().body(Map.of("error", "Invitación inválida o expirada"));
        String cid = used.get().conversationId();
        registry.addParticipant(cid, userId);
        return ResponseEntity.ok(Map.of("conversationId", cid));
    }
}