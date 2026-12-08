package edu.guc.link.model;

public class Message {
    public long id;
    public long conversationId;
    public long senderId;
    public String clientMessageId;
    public String body;
    public String sentAt;

    public Message(long id, long conversationId, long senderId, String clientMessageId, String body, String sentAt) {
        this.id = id;
        this.conversationId = conversationId;
        this.senderId = senderId;
        this.clientMessageId = clientMessageId;
        this.body = body;
        this.sentAt = sentAt;
    }
}
