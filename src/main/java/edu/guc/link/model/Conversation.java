package edu.guc.link.model;

import java.util.List;

public class Conversation {
    public long id;
    public String title;
    public boolean group;
    public List<User> members;

    public Conversation(long id, String title, boolean group, List<User> members) {
        this.id = id;
        this.title = title;
        this.group = group;
        this.members = members;
    }
}
