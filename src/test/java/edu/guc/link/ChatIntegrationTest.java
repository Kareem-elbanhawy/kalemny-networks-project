package edu.guc.link;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "spring.datasource.url=jdbc:h2:mem:integration;DB_CLOSE_DELAY=-1")
class ChatIntegrationTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.jdbc.core.JdbcTemplate db;
    @Autowired edu.guc.link.service.ChatService chatService;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private class Account {
        long id;
        String cookie;
        String username;
        Account() throws Exception {
            username = "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
            HttpResponse<String> response = request("POST", "/register", Map.of("username", username, "displayName", "Test User", "password", "test-password-123"), null);
            assertEquals(200, response.statusCode(), response.body());
            cookie = response.headers().firstValue("set-cookie").orElseThrow().split(";")[0];
            id = json.readTree(response.body()).path("id").asLong();
        }
        JsonNode call(String method, String path, Object body) throws Exception {
            HttpResponse<String> response = request(method, path, body, cookie);
            assertEquals(200, response.statusCode(), response.body());
            return json.readTree(response.body());
        }
    }

    private HttpResponse<String> request(String method, String path, Object body, String cookie) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api" + path)).timeout(Duration.ofSeconds(25)).header("Content-Type", "application/json");
        if (cookie != null) builder.header("Cookie", cookie);
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private long direct(Account a, Account b) throws Exception {
        return a.call("POST", "/conversations", Map.of("memberIds", List.of(b.id), "group", false)).path("id").asLong();
    }
    private Map<String, Object> message(long chat, String id, String body) {
        return Map.of("conversationId", chat, "clientMessageId", id, "body", body);
    }
    private long cursor(JsonNode response) {
        JsonNode events = response.path("events");
        return events.isEmpty() ? 0 : events.get(events.size() - 1).path("sequence").asLong();
    }

    @Test void registrationLoginAndSessionRevocation() throws Exception {
        Account a = new Account();
        assertEquals(a.id, a.call("GET", "/me", null).path("id").asLong());
        assertFalse(a.call("GET", "/users", null).toString().contains("password"));
        assertEquals(401, request("POST", "/login", Map.of("username", a.username, "password", "wrong-password"), null).statusCode());
        assertEquals(200, request("POST", "/login", Map.of("username", a.username, "password", "test-password-123"), null).statusCode());
        assertEquals(409, request("POST", "/register", Map.of("username", a.username, "displayName", "Again", "password", "test-password-123"), null).statusCode());
        assertEquals(204, request("POST", "/logout", Map.of(), a.cookie).statusCode());
        assertEquals(401, request("GET", "/me", null, a.cookie).statusCode());
    }

    @Test void exactSpecialCharactersSurviveBothProtocolsAndReplay() throws Exception {
        Account a = new Account(), b = new Account(); long chat = direct(a, b);
        String body = "  مرحبا \"quotes\" {braces} | \\ literal \\n \\t\nsecond line\t  ";
        assertEquals(body, a.call("POST", "/messages", message(chat, "exact-http-body", body)).path("body").asText());
        SocketInbox inbox = new SocketInbox();
        WebSocket socket = client.newWebSocketBuilder().header("Cookie", a.cookie)
            .buildAsync(URI.create("ws://localhost:" + port + "/ws/chat"), inbox).join();
        try {
            Map<String, Object> send = new HashMap<>(message(chat, "exact-ws-body", body)); send.put("type", "SEND");
            socket.sendText(json.writeValueAsString(send), true).join();
            assertEquals(body, inbox.next("ACK").path("message").path("body").asText());
            int count = 0;
            for (JsonNode event : b.call("GET", "/events?waitSeconds=0", null).path("events")) {
                if (event.path("data").path("type").asText().equals("MESSAGE")) {
                    assertEquals(body, event.path("data").path("message").path("body").asText()); count++;
                }
            }
            assertEquals(2, count);
        } finally { socket.sendClose(WebSocket.NORMAL_CLOSURE, "done").join(); }
    }

    @Test void offlineGroupReplayHasNoGapsRepeatsOrPrivateChatLeakage() throws Exception {
        Account a = new Account(), b = new Account(), c = new Account();
        long privateChat = direct(a, b);
        long group = a.call("POST", "/conversations", Map.of("group", true, "title", "Rubric group", "memberIds", List.of(b.id, c.id))).path("id").asLong();
        long before = cursor(c.call("GET", "/events?waitSeconds=0", null));
        for (int i = 1; i <= 12; i++) a.call("POST", "/messages", message(group, "group-number-" + i, Integer.toString(i)));
        for (Account member : List.of(a, b, c)) {
            Set<String> numbers = new HashSet<>(); int count = 0;
            for (JsonNode event : member.call("GET", "/events?waitSeconds=0&after=" + before, null).path("events")) {
                JsonNode m = event.path("data").path("message");
                if (!m.isMissingNode()) {
                    assertEquals(group, m.path("conversationId").asLong());
                    assertNotEquals(privateChat, m.path("conversationId").asLong());
                    assertTrue(numbers.add(m.path("body").asText())); count++;
                }
            }
            assertEquals(12, count);
        }
    }

    @Test void retriesAreIdempotentAndCannotChangeContent() throws Exception {
        Account a = new Account(); Account b = new Account(); long chat = direct(a, b);
        assertEquals(chat, direct(b, a));
        Object payload = message(chat, "same-message-id", "Hello مرحبا 👋");
        JsonNode first = a.call("POST", "/messages", payload);
        assertEquals(first.path("id"), a.call("POST", "/messages", payload).path("id"));
        assertEquals(409, request("POST", "/messages", message(chat, "same-message-id", "Different"), a.cookie).statusCode());
        long count = 0;
        for (JsonNode event : b.call("GET", "/events?waitSeconds=0", null).path("events")) {
            if (event.path("data").path("type").asText().equals("MESSAGE")) count++;
        }
        assertEquals(1, count);
    }

    @Test void privateMessagesAndReceiptsRequireMembership() throws Exception {
        Account a = new Account(); Account b = new Account(); Account outsider = new Account(); long chat = direct(a, b);
        long id = a.call("POST", "/messages", message(chat, "private-message", "Private")).path("id").asLong();
        assertEquals(403, request("POST", "/messages", message(chat, "outsider-message", "Intrusion"), outsider.cookie).statusCode());
        assertEquals(403, request("POST", "/receipts", Map.of("messageId", id), outsider.cookie).statusCode());
        assertTrue(outsider.call("GET", "/events?waitSeconds=0", null).path("events").isEmpty());
        b.call("POST", "/receipts", Map.of("messageId", id));
        b.call("POST", "/receipts", Map.of("messageId", id));
        long receipts = 0;
        for (JsonNode event : a.call("GET", "/events?waitSeconds=0", null).path("events")) {
            if (event.path("data").path("type").asText().equals("DELIVERED")) receipts++;
        }
        assertEquals(1, receipts);
    }

    @Test void offlineReplayUsesCursorWithoutRepeatingOldEvents() throws Exception {
        Account a = new Account(); Account b = new Account(); long chat = direct(a, b);
        long before = cursor(b.call("GET", "/events?waitSeconds=0", null));
        for (int i = 0; i < 5; i++) a.call("POST", "/messages", message(chat, "offline-msg-" + i, "Offline " + i));
        JsonNode replay = b.call("GET", "/events?waitSeconds=0&after=" + before, null);
        assertEquals(5, replay.path("events").size());
        assertTrue(b.call("GET", "/events?waitSeconds=0&after=" + cursor(replay), null).path("events").isEmpty());
    }

    @Test void fourClientsReceiveGroupMessages() throws Exception {
        Account a = new Account(); Account b = new Account(); Account c = new Account(); Account d = new Account();
        long chat = a.call("POST", "/conversations", Map.of("group", true, "title", "Study circle", "memberIds", List.of(b.id, c.id, d.id))).path("id").asLong();
        long messageId = c.call("POST", "/messages", message(chat, "group-message-id", "Hello everyone")).path("id").asLong();
        for (Account member : List.of(a, b, c, d)) {
            JsonNode events = member.call("GET", "/events?waitSeconds=0", null).path("events");
            assertEquals(messageId, events.get(events.size() - 1).path("data").path("message").path("id").asLong());
        }
    }

    @Test void simultaneousRetriesCreateOnlyOneMessage() throws Exception {
        Account a = new Account(); Account b = new Account(); long chat = direct(a, b);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Long>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) results.add(pool.submit(() -> a.call("POST", "/messages", message(chat, "concurrent-message", "Only once")).path("id").asLong()));
            Set<Long> ids = new HashSet<>();
            for (Future<Long> result : results) ids.add(result.get(10, TimeUnit.SECONDS));
            assertEquals(1, ids.size());
        } finally { pool.shutdownNow(); }
    }

    @Test void longPollingWakesWhenAMessageArrives() throws Exception {
        Account a = new Account(); Account b = new Account(); long chat = direct(a, b);
        long before = cursor(b.call("GET", "/events?waitSeconds=0", null));
        CompletableFuture<JsonNode> waiting = CompletableFuture.supplyAsync(() -> {
            try { return b.call("GET", "/events?waitSeconds=5&after=" + before, null); }
            catch (Exception e) { throw new CompletionException(e); }
        });
        a.call("POST", "/messages", message(chat, "wake-poll-message", "Wake up"));
        assertEquals(1, waiting.get(3, TimeUnit.SECONDS).path("events").size());
    }

    @Test void replayDrainsMultipleBatchesWithoutSkippingOrRepeating() throws Exception {
        Account a = new Account(); Account b = new Account(); long chat = direct(a, b);
        long after = cursor(b.call("GET", "/events?waitSeconds=0", null));
        for (int i = 0; i < 275; i++) {
            chatService.send(new edu.guc.link.model.User(a.id, a.username, "A"), chat, "batch-message-" + i, "Message " + i);
        }
        JsonNode first = b.call("GET", "/events?waitSeconds=0&after=" + after, null);
        assertEquals(250, first.path("events").size());
        JsonNode second = b.call("GET", "/events?waitSeconds=0&after=" + cursor(first), null);
        assertEquals(25, second.path("events").size());
        Set<Long> ids = new HashSet<>();
        for (JsonNode page : List.of(first, second)) for (JsonNode event : page.path("events")) {
            assertTrue(ids.add(event.path("data").path("message").path("id").asLong()));
        }
        assertTrue(b.call("GET", "/events?waitSeconds=0&after=" + cursor(second), null).path("events").isEmpty());
    }

    @Test void failureWhileSavingRecipientEventsRollsBackTheWholeMessage() throws Exception {
        Account a = new Account(); Account b = new Account(); long chat = direct(a, b);
        long before = cursor(a.call("GET", "/events?waitSeconds=0", null));
        db.execute("ALTER TABLE delivery_event ADD CONSTRAINT rollback_probe CHECK (user_id <> " + b.id + " OR CAST(payload AS VARCHAR) NOT LIKE '%rollback_probe_body%')");
        try {
            assertThrows(org.springframework.dao.DataAccessException.class, () -> chatService.send(
                new edu.guc.link.model.User(a.id, a.username, "A"), chat, "rollback-message", "rollback_probe_body"));
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM chat_message WHERE sender_id=? AND client_message_id=?", Integer.class, a.id, "rollback-message"));
            assertTrue(a.call("GET", "/events?waitSeconds=0&after=" + before, null).path("events").isEmpty());
        } finally { db.execute("ALTER TABLE delivery_event DROP CONSTRAINT rollback_probe"); }
        assertEquals("rollback_probe_body", a.call("POST", "/messages", message(chat, "rollback-message", "rollback_probe_body")).path("body").asText());
    }

    @Test void invalidRequestsAreRejectedAndSenderCannotBeSpoofed() throws Exception {
        Account a = new Account(); Account b = new Account(); long chat = direct(a, b);
        assertEquals(400, request("POST", "/messages", message(chat, "blank-message", "  "), a.cookie).statusCode());
        assertEquals(400, request("POST", "/messages", message(chat, "large-message", "x".repeat(4001)), a.cookie).statusCode());
        assertEquals(400, request("GET", "/events?after=-1&waitSeconds=0", null, a.cookie).statusCode());
        assertEquals(400, request("POST", "/conversations", Map.of("group", true, "title", "", "memberIds", List.of(b.id)), a.cookie).statusCode());
        assertEquals(401, request("GET", "/users", null, null).statusCode());
        Map<String, Object> spoofed = new HashMap<>(message(chat, "spoofed-sender", "Hello"));
        spoofed.put("senderId", b.id);
        assertEquals(a.id, a.call("POST", "/messages", spoofed).path("senderId").asLong());
    }

    @Test void lostAcknowledgmentRetryAcrossProtocolsProducesOneMessage() throws Exception {
        Account a = new Account(); Account b = new Account(); long chat = direct(a, b);
        SocketInbox inbox = new SocketInbox();
        WebSocket socket = client.newWebSocketBuilder().header("Cookie", a.cookie).buildAsync(URI.create("ws://localhost:" + port + "/ws/chat"), inbox).join();
        Map<String, Object> payload = new HashMap<>(message(chat, "ambiguous-send-id", "Keep this once")); payload.put("type", "SEND");
        socket.sendText(json.writeValueAsString(payload), true).join();
        // Do not consume ACK. Wait for the independently observed durable recipient event.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        long storedId = 0;
        while (storedId == 0 && System.nanoTime() < deadline) {
            for (JsonNode event : b.call("GET", "/events?waitSeconds=0", null).path("events")) {
                if (event.path("data").path("type").asText().equals("MESSAGE")) storedId = event.path("data").path("message").path("id").asLong();
            }
        }
        socket.abort(); assertTrue(storedId > 0);
        assertEquals(storedId, a.call("POST", "/messages", payload).path("id").asLong());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM chat_message WHERE sender_id=? AND client_message_id=?", Integer.class, a.id, "ambiguous-send-id"));
    }

    @Test void websocketSyncCompletionFollowsEveryReplayBatch() throws Exception {
        Account a = new Account(); Account b = new Account(); long chat = direct(a, b);
        for (int i = 0; i < 260; i++) chatService.send(new edu.guc.link.model.User(a.id, a.username, "A"), chat, "socket-batch-" + i, "Replay " + i);
        SocketInbox inbox = new SocketInbox();
        WebSocket socket = client.newWebSocketBuilder().header("Cookie", b.cookie).buildAsync(URI.create("ws://localhost:" + port + "/ws/chat"), inbox).join();
        try {
            socket.sendText("{\"type\":\"SYNC\",\"after\":0}", true).join();
            JsonNode first = inbox.next("EVENTS"); JsonNode second = inbox.next("EVENTS");
            assertEquals(250, first.path("events").size()); assertEquals(11, second.path("events").size());
            assertEquals(cursor(second), inbox.next("SYNCED").path("after").asLong());
        } finally { socket.sendClose(WebSocket.NORMAL_CLOSURE, "done").join(); }
    }

    @Test void fourLiveSocketsCanSendConcurrentlyAndEachReceiveAllGroupMessages() throws Exception {
        List<Account> accounts = List.of(new Account(), new Account(), new Account(), new Account());
        long chat = accounts.get(0).call("POST", "/conversations", Map.of("group", true, "title", "Live four",
            "memberIds", accounts.subList(1, 4).stream().map(a -> a.id).toList())).path("id").asLong();
        List<WebSocket> sockets = new ArrayList<>(); List<SocketInbox> inboxes = new ArrayList<>();
        ExecutorService senders = Executors.newFixedThreadPool(4);
        try {
            for (Account account : accounts) {
                SocketInbox inbox = new SocketInbox(); inboxes.add(inbox);
                WebSocket socket = client.newWebSocketBuilder().header("Cookie", account.cookie)
                    .buildAsync(URI.create("ws://localhost:" + port + "/ws/chat"), inbox).join();
                sockets.add(socket); socket.sendText("{\"type\":\"SYNC\",\"after\":0}", true).join();
                inbox.next("SYNCED");
            }
            CountDownLatch start = new CountDownLatch(1); List<Future<?>> sent = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                final int index = i;
                sent.add(senders.submit(() -> {
                    start.await();
                    Map<String, Object> payload = new HashMap<>(message(chat, "live-four-" + index, "From user " + index));
                    payload.put("type", "SEND"); sockets.get(index).sendText(json.writeValueAsString(payload), true).join();
                    return null;
                }));
            }
            start.countDown(); for (Future<?> result : sent) result.get(5, TimeUnit.SECONDS);
            for (SocketInbox inbox : inboxes) {
                Set<Long> received = new HashSet<>();
                while (received.size() < 4) for (JsonNode event : inbox.next("EVENTS").path("events")) {
                    if (event.path("data").path("type").asText().equals("MESSAGE")) {
                        assertTrue(received.add(event.path("data").path("message").path("id").asLong()));
                    }
                }
            }
        } finally {
            for (WebSocket socket : sockets) socket.abort();
            senders.shutdownNow();
        }
    }

    private class SocketInbox implements WebSocket.Listener {
        final BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        final StringBuilder fragments = new StringBuilder();
        @Override public void onOpen(WebSocket socket) { socket.request(1); }
        @Override public CompletionStage<?> onText(WebSocket socket, CharSequence text, boolean last) {
            fragments.append(text);
            if (last) {
                try { frames.add(json.readTree(fragments.toString())); }
                catch (Exception e) { throw new RuntimeException(e); }
                fragments.setLength(0);
            }
            socket.request(1); return null;
        }
        JsonNode next(String type) throws Exception {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
            while (System.nanoTime() < end) {
                JsonNode frame = frames.poll(200, TimeUnit.MILLISECONDS);
                if (frame != null && frame.path("type").asText().equals(type)) return frame;
            }
            fail("No WebSocket frame of type " + type); return null;
        }
    }

    @Test void websocketAndHttpInteroperateAndRecoverAfterDisconnect() throws Exception {
        Account a = new Account(); Account b = new Account(); long chat = direct(a, b);
        long before = cursor(b.call("GET", "/events?waitSeconds=0", null));
        SocketInbox inbox = new SocketInbox();
        WebSocket socket = client.newWebSocketBuilder().header("Cookie", b.cookie).buildAsync(URI.create("ws://localhost:" + port + "/ws/chat"), inbox).join();
        try {
            socket.sendText("{\"type\":\"SYNC\",\"after\":" + before + "}", true).join();
            a.call("POST", "/messages", message(chat, "http-to-ws-message", "From HTTP"));
            JsonNode events = inbox.next("EVENTS").path("events");
            assertEquals("From HTTP", events.get(0).path("data").path("message").path("body").asText());
            Map<String, Object> outgoing = new HashMap<>(message(chat, "ws-to-http-message", "From WebSocket")); outgoing.put("type", "SEND");
            socket.sendText(json.writeValueAsString(outgoing), true).join();
            assertEquals("From WebSocket", inbox.next("ACK").path("message").path("body").asText());
            socket.sendText("not-json", true).join();
            assertEquals(400, inbox.next("ERROR").path("status").asInt());
            socket.sendText("{\"type\":\"PING\"}", true).join(); inbox.next("PONG");
        } finally { socket.sendClose(WebSocket.NORMAL_CLOSURE, "test complete").join(); }
        a.call("POST", "/messages", message(chat, "after-close-message", "Still works"));
        assertEquals(3, b.call("GET", "/events?after=" + before + "&waitSeconds=0", null).path("events").size());
        SocketInbox reconnectInbox = new SocketInbox();
        WebSocket reconnected = client.newWebSocketBuilder().header("Cookie", b.cookie).buildAsync(URI.create("ws://localhost:" + port + "/ws/chat"), reconnectInbox).join();
        try {
            reconnected.sendText("{\"type\":\"SYNC\",\"after\":" + before + "}", true).join();
            assertEquals(3, reconnectInbox.next("EVENTS").path("events").size());
        } finally { reconnected.sendClose(WebSocket.NORMAL_CLOSURE, "done").join(); }
    }
}
