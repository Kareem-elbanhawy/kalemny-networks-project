package edu.guc.link.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.guc.link.model.*;
import edu.guc.link.service.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ApiController {
    private final AuthService auth;
    private final ChatService chat;
    private final MetricsService metrics;
    private final ChatSocketHandler sockets;
    private final ObjectMapper json;

    public static class Credentials { public String username; public String displayName; public String password; }
    public static class NewConversation { public List<Long> memberIds; public String title; public boolean group; }
    public static class NewMessage { public long conversationId; public String clientMessageId; public String body; }
    public static class Receipt { public long messageId; }
    public static class Presence { public String clientId; }

    public ApiController(AuthService auth, ChatService chat, MetricsService metrics, ChatSocketHandler sockets, ObjectMapper json) {
        this.auth = auth; this.chat = chat; this.metrics = metrics; this.sockets = sockets; this.json = json;
    }

    @PostMapping("/register")
    public ResponseEntity<User> register(@RequestBody Credentials input) {
        return signedIn(auth.register(input.username, input.displayName, input.password));
    }

    @PostMapping("/login")
    public ResponseEntity<User> login(@RequestBody Credentials input) {
        return signedIn(auth.login(input.username, input.password));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        String token = token(request);
        metrics.forget(token);
        auth.logout(token);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", 0)).build();
    }

    @GetMapping("/me") public User me(HttpServletRequest request) { return user(request); }
    @PostMapping("/presence") public Map<String, Boolean> presence(HttpServletRequest request, @RequestBody Presence input) {
        user(request);
        if (input.clientId == null || !input.clientId.matches("[A-Za-z0-9_-]{8,80}")) throw new ChatException(400, "Invalid client ID.");
        metrics.touchHttp(token(request), input.clientId);
        return Map.of("ok", true);
    }
    @GetMapping("/users") public List<User> users(HttpServletRequest request) { user(request); return chat.users(); }

    @PostMapping("/conversations")
    public Conversation create(HttpServletRequest request, @RequestBody NewConversation input) {
        return chat.create(user(request), input.memberIds, input.title, input.group);
    }

    @PostMapping("/messages")
    public Message send(HttpServletRequest request, @RequestBody NewMessage input) {
        return chat.send(user(request), input.conversationId, input.clientMessageId, input.body);
    }

    @PostMapping("/receipts")
    public Map<String, Boolean> receipt(HttpServletRequest request, @RequestBody Receipt input) {
        chat.acknowledge(user(request), input.messageId);
        return Map.of("ok", true);
    }

    @GetMapping("/events")
    public Map<String, Object> events(HttpServletRequest request, @RequestParam(defaultValue = "0") long after,
                                    @RequestParam(defaultValue = "20") int waitSeconds) throws Exception {
        User user = user(request);
        long deadline = System.currentTimeMillis() + Math.max(0, Math.min(waitSeconds, 20)) * 1000L;
        List<ChatEvent> events;
        do {
            auth.require(token(request));
            events = chat.events(user, after);
            if (!events.isEmpty() || System.currentTimeMillis() >= deadline) break;
            Thread.sleep(100);
        } while (true);
        Map<String, Object> result = Map.of("type", "EVENTS", "events", events);
        metrics.outbound(json.writeValueAsBytes(result).length);
        return result;
    }

    @GetMapping("/metrics") public Map<String, Object> metrics(HttpServletRequest request) {
        user(request);
        return metrics.snapshot(sockets.count(), chat.messageCount());
    }

    private User user(HttpServletRequest request) { return auth.require(token(request)); }
    private String token(HttpServletRequest request) { return AuthService.tokenFromCookie(request.getHeader("Cookie")); }
    private ResponseEntity<User> signedIn(User user) {
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie(auth.createSession(user), 86400)).body(user);
    }
    private String cookie(String value, long seconds) {
        return ResponseCookie.from("LINK_SESSION", value).httpOnly(true).sameSite("Strict").path("/").maxAge(seconds).build().toString();
    }
}
