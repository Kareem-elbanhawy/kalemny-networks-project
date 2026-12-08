package edu.guc.link.service;

import edu.guc.link.model.User;
import edu.guc.link.repository.ChatRepository;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class AuthService {
    private final ChatRepository repository;
    private final Map<String, LoginSession> sessions = new ConcurrentHashMap<>();

    private static class LoginSession {
        final User user;
        final long expires = System.currentTimeMillis() + 24 * 60 * 60 * 1000L;
        LoginSession(User user) { this.user = user; }
    }

    public AuthService(ChatRepository repository) { this.repository = repository; }

    public User register(String username, String name, String password) {
        username = normalize(username);
        if (!username.matches("[a-z0-9_]{3,24}")) throw new ChatException(400, "Username: use 3–24 lowercase letters, numbers or underscores.");
        if (name == null || name.isBlank() || name.trim().length() > 40) throw new ChatException(400, "Display name must be 1–40 characters.");
        validatePassword(password);
        return repository.register(username, name.trim(), Passwords.hash(password));
    }

    public User login(String username, String password) {
        validatePassword(password);
        String name = normalize(username);
        String hash = repository.passwordHash(name);
        if (hash == null || !Passwords.matches(password, hash)) throw new ChatException(401, "Username or password is incorrect.");
        return repository.userByName(name);
    }

    public String createSession(User user) {
        String token = UUID.randomUUID().toString() + UUID.randomUUID();
        sessions.put(token, new LoginSession(user));
        return token;
    }

    public User require(String token) {
        LoginSession session = token == null ? null : sessions.get(token);
        if (session == null || session.expires < System.currentTimeMillis()) throw new ChatException(401, "Please sign in again.");
        return session.user;
    }

    public void logout(String token) { if (token != null) sessions.remove(token); }

    @Scheduled(fixedDelay = 60000)
    public void cleanExpired() { sessions.values().removeIf(s -> s.expires < System.currentTimeMillis()); }

    public static String tokenFromCookie(String cookie) {
        if (cookie != null) for (String part : cookie.split(";")) {
            String trimmed = part.trim();
            if (trimmed.startsWith("LINK_SESSION=")) return trimmed.substring(13);
        }
        return null;
    }

    private String normalize(String text) { return text == null ? "" : text.trim().toLowerCase(Locale.ROOT); }
    private void validatePassword(String password) {
        if (password == null || password.length() < 8 || password.length() > 128) throw new ChatException(400, "Use a password between 8 and 128 characters.");
    }
}
