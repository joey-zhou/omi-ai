package io.github.joeyzhou.omi.adapter.omi;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

/**
 * Registers the upstream-compatible {@code /v4/listen} WebSocket audio streaming endpoint.
 */
@Configuration
@EnableWebSocket
public class OmiWebSocketConfig implements WebSocketConfigurer {

    private final OmiListenWebSocketHandler listenHandler;
    private final OmiHandshakeInterceptor handshakeInterceptor;

    public OmiWebSocketConfig(
            OmiListenWebSocketHandler listenHandler,
            OmiHandshakeInterceptor handshakeInterceptor) {
        this.listenHandler = listenHandler;
        this.handshakeInterceptor = handshakeInterceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(listenHandler, OmiProtocolConstants.WS_LISTEN_PATH, OmiProtocolConstants.WS_CUSTOM_STT_PATH)
                .addInterceptors(handshakeInterceptor)
                .setAllowedOriginPatterns("*");
    }

    @Bean
    public ServletServerContainerFactoryBean webSocketContainerFactory() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxBinaryMessageBufferSize(1024 * 1024);
        container.setMaxTextMessageBufferSize(256 * 1024);
        return container;
    }
}
