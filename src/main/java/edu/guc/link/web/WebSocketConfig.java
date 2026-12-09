package edu.guc.link.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.*;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private final ChatSocketHandler handler;
    public WebSocketConfig(ChatSocketHandler handler) { this.handler = handler; }
    @Override public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Spring's default origin policy is same-origin. No wildcard origins.
        registry.addHandler(handler, "/ws/chat");
    }
}
