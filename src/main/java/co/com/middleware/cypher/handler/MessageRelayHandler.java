package co.com.middleware.cypher.handler;

import co.com.middleware.cypher.ws.AuthHttpRequestHandler;
import co.com.middleware.cypher.registry.ChatRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.util.AttributeKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handler de frames WebSocket (texto).
 * Espera envelopes JSON con forma:
 *   { "type": "register"|"message"|"ping", "payload": { ... } }
 *
 * - "register": opcional, el cliente puede enviarlo apenas abre; aquí ya tenemos userId del JWT.
 * - "message": reenvía a la conversación indicada y hace ACK al emisor.
 * - "ping": responde "pong" (aplicativo; independiente del ping/pong de WebSocket que Netty ya maneja).
 */
public class MessageRelayHandler extends SimpleChannelInboundHandler<TextWebSocketFrame> {

    private static final Logger log = LoggerFactory.getLogger(MessageRelayHandler.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ChatRegistry registry;

    // Si prefieres no depender directamente del Auth handler:
    private static final AttributeKey<String> ATTR_USER_ID = AuthHttpRequestHandler.ATTR_USER_ID;

    public MessageRelayHandler(ChatRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) {
        // Nada especial aquí; el userId se setea en el AuthHttpRequestHandler durante el handshake.
        final String userId = ctx.channel().attr(ATTR_USER_ID).get();
        if (userId == null) {
            // Esto no debería pasar: sin userId no debió completar el upgrade
            log.warn("Conexión activa sin userId; cerrando");
            ctx.close();
            return;
        }
        // Registra el canal en el registry
        try {
            registry.setOnline(userId, ctx.channel()); // <-- ajusta si tu ChatRegistry usa otros nombres
        } catch (Exception e) {
            log.error("Error registrando canal para userId={}: {}", userId, e.getMessage(), e);
            ctx.close();
        }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        // Desregistrar
        try {
            registry.removeByChannel(ctx.channel()); // <-- ajusta si tu ChatRegistry usa otros nombres
        } catch (Exception e) {
            log.warn("Error desregistrando canal: {}", e.getMessage());
        }
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, TextWebSocketFrame frame) throws Exception {
        final Channel ch = ctx.channel();
        final String userId = ch.attr(ATTR_USER_ID).get();
        if (userId == null) {
            log.warn("Frame recibido sin userId asociado; cerrando");
            ch.close();
            return;
        }

        final String text = frame.text();
        JsonNode root;
        try {
            root = MAPPER.readTree(text);
        } catch (Exception parseEx) {
            log.debug("JSON inválido: {}", parseEx.getMessage());
            sendError(ch, "invalid_json");
            return;
        }

        final JsonNode typeNode = root.get("type");
        final JsonNode payload = root.get("payload");
        if (typeNode == null || !typeNode.isTextual()) {
            sendError(ch, "missing_type");
            return;
        }
        final String type = typeNode.asText();

        switch (type) {
            case "register" -> handleRegister(ch, userId, payload);
            case "ping" -> handlePing(ch, payload);
            case "message" -> handleMessage(ch, userId, payload);
            default -> {
                log.debug("Tipo no reconocido: {}", type);
                sendError(ch, "unknown_type");
            }
        }
    }

    private void handleRegister(Channel ch, String userId, JsonNode payload) {
        // Opcional: podrías enlazar conversación, deviceId, etc.
        // Aquí solo confirmamos el registro aplicativo, ya que el JWT ya autenticó al usuario.
        sendOk(ch, "registered", (payload instanceof ObjectNode) ? (ObjectNode) payload : null);
        log.debug("Usuario {} envió register()", userId);
    }

    private void handlePing(Channel ch, JsonNode payload) {
        // Heartbeat aplicativo (aparte del ping/pong de WebSocket)
        ObjectNode pong = MAPPER.createObjectNode();
        pong.put("type", "pong");
        ObjectNode pl = (payload instanceof ObjectNode) ? (ObjectNode) payload : MAPPER.createObjectNode();
        pong.set("payload", pl);
        ch.writeAndFlush(new TextWebSocketFrame(pong.toString()));
    }

    private void handleMessage(Channel ch, String fromUserId, JsonNode payload) {
        if (payload == null || !payload.isObject()) {
            sendError(ch, "invalid_payload");
            return;
        }
        final String messageId = asText(payload.get("messageId"));
        final String conversationId = asText(payload.get("conversationId"));
        if (conversationId == null || conversationId.isBlank()) {
            sendError(ch, "missing_conversation");
            return;
        }

        // 1) ACK al emisor (si hay messageId)
        if (messageId != null && !messageId.isBlank()) {
            ObjectNode ack = MAPPER.createObjectNode();
            ack.put("type", "ack");
            ObjectNode ackPl = MAPPER.createObjectNode();
            ackPl.put("messageId", messageId);
            ack.set("payload", ackPl);
            ch.writeAndFlush(new TextWebSocketFrame(ack.toString()));
        }

        // 2) Relay al resto de la conversación
        try {
            // Reenvía el envelope completo o solo el payload + metadatos, según tu diseño.
            // Aquí reenviamos un envelope de tipo "message" con el payload original.
            ObjectNode out = MAPPER.createObjectNode();
            out.put("type", "message");
            out.set("payload", payload.deepCopy());

            // ChatRegistry decide a quién entregar (todos los miembros de la conversación excepto el emisor)
            for (String memberId : registry.members(conversationId)) {
                if (memberId.equals(fromUserId)) continue; // no reenviar al emisor
                registry.channelOf(memberId).ifPresent(chDest -> {
                    chDest.writeAndFlush(new TextWebSocketFrame(out.toString()));
                });
            }
        } catch (Exception e) {
            log.error("Error reenviando mensaje: {}", e.getMessage(), e);
            sendError(ch, "relay_failed");
        }
    }

    private static String asText(JsonNode n) {
        return (n != null && !n.isNull()) ? n.asText() : null;
    }

    private static void sendOk(Channel ch, String code, ObjectNode payload) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("type", "ok");
        ObjectNode pl = (payload != null) ? payload : MAPPER.createObjectNode();
        pl.put("code", code);
        root.set("payload", pl);
        ch.writeAndFlush(new TextWebSocketFrame(root.toString()));
    }

    private static void sendError(Channel ch, String code) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("type", "error");
        ObjectNode pl = MAPPER.createObjectNode();
        pl.put("code", code);
        root.set("payload", pl);
        ch.writeAndFlush(new TextWebSocketFrame(root.toString()));
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.warn("Excepción en ws-handler: {}", cause.getMessage());
        ctx.close();
    }
}