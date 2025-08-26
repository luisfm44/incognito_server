package co.com.middleware.cypher.ws;

import co.com.middleware.cypher.auth.JwtService;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.*;
import io.netty.util.AttributeKey;
import io.netty.util.CharsetUtil;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static io.netty.handler.codec.http.HttpHeaderNames.*;
import static io.netty.handler.codec.http.HttpHeaderValues.TEXT_PLAIN;
import static io.netty.handler.codec.http.HttpResponseStatus.*;
import static io.netty.handler.codec.http.HttpVersion.HTTP_1_1;

/**
 * Valida el token en el HANDSHAKE (FullHttpRequest) antes del upgrade a WebSocket.
 * - IO (Android/iOS/desktop): Authorization: Bearer <token>
 * - Web: query param ?auth=<token>
 * - Opcional: Sec-WebSocket-Protocol: bearer, <token>
 *
 * Si valida OK -> deja pasar el request (ctx.fireChannelRead) y coloca el userId como atributo del canal.
 * Si falla -> responde 401 y cierra.
 */
public class AuthHttpRequestHandler extends SimpleChannelInboundHandler<FullHttpRequest> {

    private final JwtService jwtService;
    private final String wsPath; // p.ej. "/chat"

    /** Atributo público para que otros handlers (p.ej. MessageRelayHandler) obtengan el userId */
    public static final AttributeKey<String> ATTR_USER_ID = AttributeKey.valueOf("userId");

    public AuthHttpRequestHandler(JwtService jwtService, String wsPath) {
        this.jwtService = jwtService;
        this.wsPath = wsPath;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) {
        // Solo autenticar handshakes hacia /chat (o /chat?...).
        if (!isWebSocketHandshakeToPath(req, wsPath)) {
            ctx.fireChannelRead(req.retain());
            return;
        }

        try {
            String token = bearerFromAuthorizationHeader(req);
            if (token == null) token = bearerFromQueryParam(req, "auth");
            if (token == null) token = bearerFromSubprotocol(req, "bearer");

            if (token == null || token.isEmpty()) {
                write401(ctx, "Falta token auth");
                return;
            }

            // Usa JwtService: valida y devuelve el subject
            final String userId;
            try {
                userId = jwtService.verifyAndGetUser(token);
            } catch (Exception e) {
                write401(ctx, "Token inválido o expirado");
                return;
            }

            if (userId == null || userId.isBlank()) {
                write401(ctx, "Token sin subject/userId");
                return;
            }

            // Guarda el userId en el canal para handlers posteriores (WS frames)
            ctx.channel().attr(ATTR_USER_ID).set(userId);

            // Continúa el pipeline (upgrade a WS)
            ctx.fireChannelRead(req.retain());

        } catch (Exception e) {
            writePlain(ctx, INTERNAL_SERVER_ERROR, "Error autenticando: " + e.getMessage());
        }
    }

    private static boolean isWebSocketHandshakeToPath(FullHttpRequest req, String wsPath) {
        if (req == null || req.method() != HttpMethod.GET) return false;
        String upgrade = req.headers().get(UPGRADE);
        if (upgrade == null || !upgrade.equalsIgnoreCase("websocket")) return false;
        try {
            URI uri = new URI(req.uri());
            String path = uri.getPath();
            return path != null && path.startsWith(wsPath);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String bearerFromAuthorizationHeader(FullHttpRequest req) {
        String auth = req.headers().get(AUTHORIZATION);
        if (auth == null) return null;
        if (!auth.regionMatches(true, 0, "Bearer ", 0, 7)) return null;
        return auth.substring(7).trim();
    }

    private static String bearerFromQueryParam(FullHttpRequest req, String param) {
        try {
            URI uri = new URI(req.uri());
            String query = uri.getRawQuery();
            if (query == null || query.isEmpty()) return null;
            Map<String, List<String>> qp = parseQuery(query);
            List<String> vals = qp.get(param);
            if (vals == null || vals.isEmpty()) return null;
            return vals.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    private static Map<String, List<String>> parseQuery(String query) {
        Map<String, List<String>> params = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            int idx = pair.indexOf('=');
            String key = idx > 0 ? URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8) : pair;
            String val = idx > 0 && pair.length() > idx + 1
                    ? URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8)
                    : "";
            params.computeIfAbsent(key, k -> new ArrayList<>()).add(val);
        }
        return params;
    }

    /** Sec-WebSocket-Protocol: bearer, <token> */
    private static String bearerFromSubprotocol(FullHttpRequest req, String expectedName) {
        String sp = req.headers().get(SEC_WEBSOCKET_PROTOCOL);
        if (sp == null) return null;
        String[] parts = sp.split(",");
        if (parts.length < 2) return null;
        String name = parts[0].trim();
        if (!name.equalsIgnoreCase(expectedName)) return null;
        String token = parts[1].trim();
        return token.isEmpty() ? null : token;
    }

    private static void write401(ChannelHandlerContext ctx, String msg) {
        writePlain(ctx, UNAUTHORIZED, msg);
    }

    private static void writePlain(ChannelHandlerContext ctx, HttpResponseStatus status, String body) {
        var res = new DefaultFullHttpResponse(HTTP_1_1, status);
        var content = res.content();
        content.writeCharSequence(body, CharsetUtil.UTF_8);
        res.headers().set(CONTENT_TYPE, TEXT_PLAIN);
        res.headers().setInt(CONTENT_LENGTH, content.readableBytes());
        ctx.writeAndFlush(res).addListener(ChannelFutureListener.CLOSE);
    }
}