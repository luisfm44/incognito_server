package co.com.middleware.cypher.handler;

import co.com.middleware.cypher.model.ChatMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.util.concurrent.GlobalEventExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;


public class MessageRelayHandler extends SimpleChannelInboundHandler<TextWebSocketFrame> {
    private static final Logger log = LoggerFactory.getLogger(MessageRelayHandler.class);
    private static final ChannelGroup channels = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);
    private static final Map<String, Channel> usuariosConectados = new ConcurrentHashMap<>();
    private static final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public void handlerAdded(ChannelHandlerContext ctx) {
        channels.add(ctx.channel());
        log.info("🔗 Nuevo canal agregado: {}", ctx.channel().remoteAddress());
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, TextWebSocketFrame msg) throws Exception {
        String json = msg.text();
        log.info("📩 Mensaje recibido: {}", json);

        try {
            log.info("🧪 JSON recibido: {}", json);
            ChatMessage chatMessage = objectMapper.readValue(json, ChatMessage.class);
            String from = chatMessage.getFrom();
            String to = chatMessage.getTo();

            // Registro del usuario
            if ("__register__".equals(chatMessage.getContent())) {
                usuariosConectados.put(from, ctx.channel()); // Actualiza siempre
                log.info("✅ Usuario registrado: {}", from);
                log.info("📌 Total usuarios registrados: {}", Optional.of(usuariosConectados.size()));
                return;
            }

            // Envío de mensajes
            Channel destinatario = usuariosConectados.get(to);

            if (destinatario != null && destinatario.isActive()) {
                log.info("➡️ Reenviando mensaje de {} a {}", from, to);
                destinatario.writeAndFlush(new TextWebSocketFrame(json));
            } else {
                log.warn("❌ Usuario destino no conectado o inactivo: {}", to);

                // Mensaje de error de sistema al emisor
                ChatMessage systemMessage = new ChatMessage("system", from,
                        "Usuario destino no disponible", chatMessage.getTimestamp());
                String errorJson = objectMapper.writeValueAsString(systemMessage);
                ctx.channel().writeAndFlush(new TextWebSocketFrame(errorJson));
            }
        } catch (Exception e) {
            log.error("🔥 Error al procesar el mensaje: {}", json, e);
        }
    }

    @Override
    public void handlerRemoved(ChannelHandlerContext ctx) {
        usuariosConectados.entrySet().removeIf(entry -> entry.getValue().equals(ctx.channel()));
        channels.remove(ctx.channel());
        log.info("❌ Canal eliminado: {}", ctx.channel().remoteAddress());
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.error("🔥 Excepción en canal {}: {}", ctx.channel().remoteAddress(), cause.getMessage(), cause);
        ctx.close();
    }
}