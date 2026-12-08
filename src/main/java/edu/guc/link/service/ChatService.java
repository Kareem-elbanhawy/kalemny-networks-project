package edu.guc.link.service;

import edu.guc.link.model.*;
import edu.guc.link.repository.ChatRepository;
import java.util.*;
import org.springframework.stereotype.Service;

/** Shared application rules, independent of HTTP and WebSocket transports. */
@Service
public class ChatService {
    private final ChatRepository repository;
    private final MetricsService metrics;

    public ChatService(ChatRepository repository, MetricsService metrics) {
        this.repository = repository;
        this.metrics = metrics;
    }

    public synchronized Message send(User sender, long conversationId, String clientId, String body) {
        if (clientId == null || !clientId.matches("[A-Za-z0-9_-]{8,80}")) throw new ChatException(400, "Invalid client message ID.");
        if (body == null || body.isBlank() || body.length() > 4000) throw new ChatException(400, "Messages must contain 1–4000 characters.");
        boolean duplicate = repository.existingMessage(sender.id, clientId) != null;
        Message result = repository.saveMessage(sender.id, conversationId, clientId, body);
        metrics.message(duplicate);
        return result;
    }

    public Conversation create(User owner, List<Long> members, String title, boolean group) {
        if (members == null || members.contains(null)) throw new ChatException(400, "Select members first.");
        if (group && (title == null || title.isBlank() || title.trim().length() > 60)) throw new ChatException(400, "Group name must be 1–60 characters.");
        return repository.createConversation(owner.id, members, group ? title.trim() : "", group);
    }

    public List<ChatEvent> events(User user, long after) {
        if (after < 0) throw new ChatException(400, "Invalid event cursor.");
        return repository.events(user.id, after);
    }

    public void acknowledge(User user, long messageId) { repository.acknowledge(user.id, messageId); }
    public List<User> users() { return repository.users(); }
    public long messageCount() { return repository.messageCount(); }
}
