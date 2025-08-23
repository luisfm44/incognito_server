package co.com.middleware.cypher.config;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.io.File;

@Component
public class NettyServerConfig {

    private static final int PORT = 5223;

    @PostConstruct
    public void start() throws Exception {
        EventLoopGroup bossGroup = new NioEventLoopGroup(1);
        EventLoopGroup workerGroup = new NioEventLoopGroup();

        try {
            // 👇 Usamos certificado autofirmado para pruebas locales
            File cert = new File("/Users/luisfelipemarincano/Documents/cypher/src/main/resources/ssl/server.crt");
            File key = new File("/Users/luisfelipemarincano/Documents/cypher/src/main/resources/ssl/server_pkcs8.key");
            SslContext sslCtx = SslContextBuilder.forServer(cert, key).build();

            ServerBootstrap b = new ServerBootstrap();
            b.group(bossGroup, workerGroup)
                    .channel(NioServerSocketChannel.class)
                    .childHandler(new WebSocketServerInitializer(sslCtx));

            // Escuchar en todas las interfaces (no solo localhost)
            Channel ch = b.bind("0.0.0.0", PORT).sync().channel();

            System.out.println("🚀 Servidor WebSocket SSL iniciado en wss://0.0.0.0:" + PORT + "/chat");
            ch.closeFuture().sync();
        } finally {
            bossGroup.shutdownGracefully();
            workerGroup.shutdownGracefully();
        }
    }
}