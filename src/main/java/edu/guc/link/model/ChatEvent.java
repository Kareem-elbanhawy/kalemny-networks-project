package edu.guc.link.model;

import com.fasterxml.jackson.databind.JsonNode;

/** The cursor is an event ID, not a message ID. */
public class ChatEvent {
    public long sequence;
    public JsonNode data;

    public ChatEvent(long sequence, JsonNode data) {
        this.sequence = sequence;
        this.data = data;
    }
}
