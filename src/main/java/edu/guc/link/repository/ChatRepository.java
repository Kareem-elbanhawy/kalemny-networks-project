package edu.guc.link.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.guc.link.model.*;
import edu.guc.link.service.ChatException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Owns SQL and persistence. Writes are serialized for this single-laptop server.
 * Each transaction commits before releasing this object's lock, so event IDs
 * cannot be exposed out of commit order. Message + delivery events are atomic.
 */
@Repository
public class ChatRepository {
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;

    public ChatRepository(JdbcTemplate db, TransactionTemplate transactions, ObjectMapper json) {
        this.db = db;
        this.transactions = transactions;
        this.json = json;
    }

    public synchronized User register(String username, String displayName, String hash) {
        if (!db.queryForList("SELECT id FROM chat_user WHERE username=?", username).isEmpty()) {
            throw new ChatException(409, "That username is already taken.");
        }
        db.update("INSERT INTO chat_user(username, display_name, password_hash) VALUES(?,?,?)", username, displayName, hash);
        return userByName(username);
    }

    public synchronized User userByName(String username) {
        List<User> users = db.query("SELECT * FROM chat_user WHERE username=?", this::readUser, username);
        return users.isEmpty() ? null : users.get(0);
    }

    public synchronized String passwordHash(String username) {
        List<String> hashes = db.query("SELECT password_hash FROM chat_user WHERE username=?", (r, n) -> r.getString(1), username);
        return hashes.isEmpty() ? null : hashes.get(0);
    }

    public synchronized List<User> users() {
        return db.query("SELECT * FROM chat_user ORDER BY display_name", this::readUser);
    }

    public synchronized Conversation createConversation(long owner, List<Long> requested, String title, boolean group) {
        Set<Long> members = new TreeSet<>(requested);
        members.add(owner);
        if (members.size() < 2 || members.size() > 20 || (!group && members.size() != 2)) {
            throw new ChatException(400, "Choose one person for a private chat, or 1–19 people for a group.");
        }
        for (long id : members) {
            if (db.queryForObject("SELECT COUNT(*) FROM chat_user WHERE id=?", Integer.class, id) == 0) {
                throw new ChatException(400, "A selected user no longer exists.");
            }
        }
        String directKey = group ? null : members.toString();
        if (!group) {
            List<Long> existing = db.queryForList("SELECT id FROM conversation WHERE direct_key=?", Long.class, directKey);
            if (!existing.isEmpty()) return conversation(existing.get(0));
        }
        return transactions.execute(status -> {
            db.update("INSERT INTO conversation(title,is_group,direct_key) VALUES(?,?,?)", title, group, directKey);
            long id = db.queryForObject("SELECT MAX(id) FROM conversation", Long.class);
            for (long member : members) db.update("INSERT INTO membership VALUES(?,?)", id, member);
            Conversation chat = conversation(id);
            for (long member : members) addEvent(member, Map.of("type", "CONVERSATION", "conversation", chat));
            return chat;
        });
    }

    public synchronized Conversation conversation(long id) {
        List<User> members = db.query("SELECT u.* FROM chat_user u JOIN membership m ON u.id=m.user_id WHERE m.conversation_id=? ORDER BY u.id", this::readUser, id);
        return db.queryForObject("SELECT * FROM conversation WHERE id=?", (r, n) -> new Conversation(id, r.getString("title"), r.getBoolean("is_group"), members), id);
    }

    public synchronized void requireMember(long userId, long conversationId) {
        int count = db.queryForObject("SELECT COUNT(*) FROM membership WHERE user_id=? AND conversation_id=?", Integer.class, userId, conversationId);
        if (count == 0) throw new ChatException(403, "You are not a member of this conversation.");
    }

    public synchronized Message existingMessage(long sender, String clientId) {
        List<Message> messages = db.query("SELECT * FROM chat_message WHERE sender_id=? AND client_message_id=?", this::readMessage, sender, clientId);
        return messages.isEmpty() ? null : messages.get(0);
    }

    public synchronized Message saveMessage(long sender, long chat, String clientId, String body) {
        requireMember(sender, chat);
        Message previous = existingMessage(sender, clientId);
        if (previous != null) {
            if (previous.conversationId != chat || !previous.body.equals(body)) {
                throw new ChatException(409, "This message ID was already used for different content.");
            }
            return previous;
        }
        return transactions.execute(status -> {
            db.update("INSERT INTO chat_message(conversation_id,sender_id,client_message_id,body,sent_at) VALUES(?,?,?,?,?)", chat, sender, clientId, body, Instant.now().toString());
            Message message = existingMessage(sender, clientId);
            for (User member : conversation(chat).members) addEvent(member.id, Map.of("type", "MESSAGE", "message", message));
            return message;
        });
    }

    public synchronized void acknowledge(long userId, long messageId) {
        List<Message> messages = db.query("SELECT * FROM chat_message WHERE id=?", this::readMessage, messageId);
        if (messages.isEmpty()) throw new ChatException(404, "Message not found.");
        Message message = messages.get(0);
        requireMember(userId, message.conversationId);
        if (userId == message.senderId) return;
        if (db.queryForObject("SELECT COUNT(*) FROM receipt WHERE message_id=? AND user_id=?", Integer.class, messageId, userId) != 0) return;
        transactions.executeWithoutResult(status -> {
            db.update("INSERT INTO receipt VALUES(?,?)", messageId, userId);
            addEvent(message.senderId, Map.of("type", "DELIVERED", "messageId", messageId, "userId", userId));
        });
    }

    public synchronized List<ChatEvent> events(long userId, long after) {
        return db.query("SELECT id,payload FROM delivery_event WHERE user_id=? AND id>? ORDER BY id LIMIT 250", (r, n) -> {
            try { return new ChatEvent(r.getLong(1), json.readTree(r.getString(2))); }
            catch (Exception e) { throw new IllegalStateException("Invalid stored event", e); }
        }, userId, after);
    }

    public synchronized long messageCount() {
        return db.queryForObject("SELECT COUNT(*) FROM chat_message", Long.class);
    }

    private void addEvent(long userId, Object payload) {
        try { db.update("INSERT INTO delivery_event(user_id,payload) VALUES(?,?)", userId, json.writeValueAsString(payload)); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    private User readUser(ResultSet r, int row) throws SQLException {
        return new User(r.getLong("id"), r.getString("username"), r.getString("display_name"));
    }

    private Message readMessage(ResultSet r, int row) throws SQLException {
        return new Message(r.getLong("id"), r.getLong("conversation_id"), r.getLong("sender_id"), r.getString("client_message_id"), r.getString("body"), r.getString("sent_at"));
    }
}
