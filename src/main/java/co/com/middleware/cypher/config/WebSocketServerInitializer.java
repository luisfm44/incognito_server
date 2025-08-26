package co.com.middleware.cypher.config;

import co.com.middleware.cypher.auth.JwtService;
import co.com.middleware.cypher.handler.MessageRelayHandler;
import co.com.middleware.cypher.registry.ChatRegistry;
import co.com.middleware.cypher.ws.AuthHttpRequestHandler;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.socket.SocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.logging.LogLevel;
import io.netty.handler.logging.LoggingHandler;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.stream.ChunkedWriteHandler;

public class WebSocketServerInitializer extends ChannelInitializer<SocketChannel> {

    private final SslContext sslContext;
    private final ChatRegistry registry;
    private final JwtService jwtService;

    // Ruta del endpoint de WebSocket. Debe coincidir con el cliente (wss://.../chat).
    private static final String WS_PATH = "/chat";

    public WebSocketServerInitializer(SslContext sslContext,
                                      ChatRegistry registry,
                                      JwtService jwtService) {
        this.sslContext = sslContext;
        this.registry = registry;
        this.jwtService = jwtService;
    }

    @Override
    protected void initChannel(SocketChannel ch) {
        var p = ch.pipeline();

        // 1) TLS
        p.addLast("ssl", sslContext.newHandler(ch.alloc()));

        // 2) HTTP para handshake
        p.addLast("http-codec", new HttpServerCodec());
        p.addLast("aggregator", new HttpObjectAggregator(256 * 1024));
        p.addLast("chunked", new ChunkedWriteHandler());

        // 3) Logging (útil en DEV)
        p.addLast("log", new LoggingHandler(LogLevel.INFO));

        // 4) Autenticación ANTES del upgrade a WebSocket
        p.addLast("auth", new AuthHttpRequestHandler(jwtService, WS_PATH));

        // 5) Handshake y frames WebSocket
        // Firma más común: path, subprotocols, allowExtensions
        // Si necesitas los parámetros extendidos, usa la otra firma de 6 args.
        p.addLast("ws-protocol", new WebSocketServerProtocolHandler(
                WS_PATH,   // path
                null,      // subprotocols (ej. "bearer" si decides usarlo)
                true       // allowExtensions
        ));

        // 6) Handler de negocio (TextWebSocketFrame, Binary, Ping/Pong)
        p.addLast("ws-handler", new MessageRelayHandler(registry));
    }
}