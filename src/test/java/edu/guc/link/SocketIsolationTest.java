package edu.guc.link;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.guc.link.model.User;
import edu.guc.link.service.*;
import edu.guc.link.web.ChatSocketHandler;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SocketIsolationTest {
    @Test void silentDisconnectedClientsExpireWhileLiveClientsRemain() throws Exception {
        AuthService auth = mock(AuthService.class);
        when(auth.require("test-token")).thenReturn(new User(1, "test", "Test"));
        MetricsService metrics = new MetricsService();
        ChatSocketHandler handler = new ChatSocketHandler(auth, mock(ChatService.class), metrics, new ObjectMapper());
        WebSocketSession silent = session("silent"), live = session("live");
        handler.afterConnectionEstablished(silent); handler.afterConnectionEstablished(live);
        metrics.touchHttp("session", "silent-tab");
        try {
            long started = System.nanoTime();
            while (TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 8500) {
                handler.handleMessage(live, new PongMessage());
                metrics.touchHttp("session", "live-tab");
                handler.flushAll();
                Thread.sleep(100);
            }
            assertEquals(1, handler.count(), "Disconnected socket expires before 10 seconds");
            assertEquals(1, metrics.snapshot(handler.count(), 0).get("httpActiveConnections"));
            assertEquals(2, metrics.snapshot(handler.count(), 0).get("activeConnections"));
            verify(silent).close(CloseStatus.SESSION_NOT_RELIABLE);
            verify(live, never()).close(any());
            metrics.forget("session");
            assertEquals(0, metrics.snapshot(1, 0).get("httpActiveConnections"));
        } finally { handler.shutdown(); }
    }
    @Test void blockedClientDoesNotBlockAnotherClientsCommands() throws Exception {
        AuthService auth = mock(AuthService.class);
        ChatService chat = mock(ChatService.class);
        when(auth.require("test-token")).thenReturn(new User(1, "test", "Test"));
        when(chat.events(any(), anyLong())).thenReturn(List.of());
        ChatSocketHandler handler = new ChatSocketHandler(auth, chat, new MetricsService(), new ObjectMapper());
        WebSocketSession slow = session("slow"); WebSocketSession healthy = session("healthy");
        CountDownLatch blocked = new CountDownLatch(1); CountDownLatch release = new CountDownLatch(1);
        doAnswer(call -> { blocked.countDown(); release.await(5, TimeUnit.SECONDS); return null; }).when(slow).sendMessage(any());
        handler.afterConnectionEstablished(slow); handler.afterConnectionEstablished(healthy);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> slowTask = pool.submit(() -> {
                try { handler.handleMessage(slow, new TextMessage("{\"type\":\"SYNC\",\"after\":0}")); }
                catch (Exception e) { throw new RuntimeException(e); }
            });
            assertTrue(blocked.await(2, TimeUnit.SECONDS));
            Future<?> healthyTask = pool.submit(() -> {
                try { handler.handleMessage(healthy, new TextMessage("{\"type\":\"PING\"}")); }
                catch (Exception e) { throw new RuntimeException(e); }
            });
            healthyTask.get(2, TimeUnit.SECONDS);
            verify(healthy).sendMessage(argThat(frame -> frame.getPayload().toString().contains("PONG")));
            release.countDown(); slowTask.get(2, TimeUnit.SECONDS);
        } finally { release.countDown(); pool.shutdownNow(); handler.shutdown(); }
    }

    private WebSocketSession session(String id) {
        WebSocketSession socket = mock(WebSocketSession.class);
        HttpHeaders headers = new HttpHeaders(); headers.add("Cookie", "LINK_SESSION=test-token");
        when(socket.getHandshakeHeaders()).thenReturn(headers);
        when(socket.getId()).thenReturn(id); when(socket.isOpen()).thenReturn(true);
        return socket;
    }
}
