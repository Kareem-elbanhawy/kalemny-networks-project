package edu.guc.link.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.guc.link.model.*;
import edu.guc.link.service.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.adapter.standard.StandardWebSocketSession;

@Component
public class ChatSocketHandler extends TextWebSocketHandler {
    private final AuthService auth;
    private final ChatService chat;
    private final MetricsService metrics;
    private final ObjectMapper json;
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();
    // One stalled client must not occupy the shared scheduler or block all peers.
    private final ExecutorService deliveryPool = Executors.newFixedThreadPool(8);

    private static class Connection {
        final WebSocketSession socket;
        final String token;
        long cursor;
        boolean ready;
        boolean syncComplete;
        volatile long lastPong = System.currentTimeMillis();
        long lastPing;
        final AtomicBoolean scheduled = new AtomicBoolean();
        Connection(WebSocketSession socket, String token) { this.socket = socket; this.token = token; }
    }

    public ChatSocketHandler(AuthService auth, ChatService chat, MetricsService metrics, ObjectMapper json) {
        this.auth = auth; this.chat = chat; this.metrics = metrics; this.json = json;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession socket) throws Exception {
        String token = AuthService.tokenFromCookie(socket.getHandshakeHeaders().getFirst("Cookie"));
        try { auth.require(token); }
        catch (ChatException e) { socket.close(CloseStatus.POLICY_VIOLATION); return; }
        socket.setTextMessageSizeLimit(32768);
        // Tomcat's blocking WebSocket sends time out instead of waiting forever.
        if (socket instanceof StandardWebSocketSession standard) {
            standard.getNativeSession().getUserProperties().put("org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT", 5000L);
        }
        connections.put(socket.getId(), new Connection(socket, token));
    }

    @Override
    protected void handleTextMessage(WebSocketSession socket, TextMessage frame) throws Exception {
        Connection connection = connections.get(socket.getId());
        if (connection == null) return;
        synchronized (connection) {
            JsonNode input = null;
            try {
                User user = auth.require(connection.token);
                input = json.readTree(frame.getPayload());
                if (input == null || !input.isObject()) throw new ChatException(400, "Expected a JSON object.");
                switch (input.path("type").asText()) {
                    case "SYNC":
                        long after = input.path("after").asLong(-1);
                        if (after < 0) throw new ChatException(400, "Invalid event cursor.");
                        connection.cursor = after;
                        connection.ready = true;
                        connection.syncComplete = false;
                        flush(connection);
                        break;
                    case "SEND":
                        Message message = chat.send(user, input.path("conversationId").asLong(), input.path("clientMessageId").asText(), input.path("body").asText());
                        send(connection, Map.of("type", "ACK", "message", message));
                        break;
                    case "RECEIVED":
                        chat.acknowledge(user, input.path("messageId").asLong());
                        break;
                    case "PING":
                        send(connection, Map.of("type", "PONG"));
                        break;
                    default: throw new ChatException(400, "Unknown message type.");
                }
            } catch (ChatException error) {
                send(connection, Map.of("type", "ERROR", "status", error.status, "error", error.getMessage(), "clientMessageId", input == null ? "" : input.path("clientMessageId").asText()));
                if (error.status == 401) socket.close(CloseStatus.POLICY_VIOLATION);
            } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
                send(connection, Map.of("type", "ERROR", "status", 400, "error", "Malformed JSON."));
            }
        }
        flushAll();
    }

    /** Also catches messages sent through HTTP. Polling here never loses events. */
    @Scheduled(fixedDelay = 100)
    public void flushAll() {
        for (Connection connection : connections.values()) {
            if (!connection.scheduled.compareAndSet(false, true)) continue;
            deliveryPool.submit(() -> {
                try { flush(connection); }
                catch (Exception error) {
                    connections.remove(connection.socket.getId());
                    try { connection.socket.close(CloseStatus.SERVER_ERROR); } catch (Exception ignored) { }
                } finally { connection.scheduled.set(false); }
            });
        }
    }

    private void flush(Connection connection) throws Exception {
        synchronized (connection) {
            User user = auth.require(connection.token);
            long now = System.currentTimeMillis();
            if (now - connection.lastPong > 8000) {
                connections.remove(connection.socket.getId());
                connection.socket.close(CloseStatus.SESSION_NOT_RELIABLE);
                return;
            }
            if (now - connection.lastPing >= 2000) {
                connection.socket.sendMessage(new PingMessage());
                connection.lastPing = now;
            }
            if (!connection.ready || !connection.socket.isOpen()) return;
            List<ChatEvent> events = chat.events(user, connection.cursor);
            if (!events.isEmpty()) {
                send(connection, Map.of("type", "EVENTS", "events", events));
                connection.cursor = events.get(events.size() - 1).sequence;
            }
            if (!connection.syncComplete && events.size() < 250) {
                send(connection, Map.of("type", "SYNCED", "after", connection.cursor));
                connection.syncComplete = true;
            }
        }
    }

    private void send(Connection connection, Object payload) throws Exception {
        String text = json.writeValueAsString(payload);
        connection.socket.sendMessage(new TextMessage(text));
        metrics.outbound(text.getBytes(StandardCharsets.UTF_8).length);
    }

    public int count() { return connections.size(); }
    @Override protected void handlePongMessage(WebSocketSession socket, PongMessage message) {
        Connection connection = connections.get(socket.getId());
        if (connection != null) connection.lastPong = System.currentTimeMillis();
    }
    @PreDestroy public void shutdown() { deliveryPool.shutdownNow(); }
    @Override public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) { connections.remove(socket.getId()); }
    @Override public void handleTransportError(WebSocketSession socket, Throwable error) throws Exception {
        connections.remove(socket.getId());
        socket.close(CloseStatus.SERVER_ERROR);
    }
}
