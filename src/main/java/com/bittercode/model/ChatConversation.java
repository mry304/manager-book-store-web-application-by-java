package com.bittercode.model;

import java.sql.Timestamp;

/**
 * Thực thể đại diện 1 bản ghi trong bảng chat_conversations.
 */
public class ChatConversation {

    private long id;
    private String username;
    private String title;
    private Timestamp createdAt;
    private Timestamp updatedAt;

    public ChatConversation() {
    }

    public ChatConversation(long id, String username, String title, Timestamp createdAt, Timestamp updatedAt) {
        this.id = id;
        this.username = username;
        this.title = title;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Timestamp getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Timestamp createdAt) {
        this.createdAt = createdAt;
    }

    public Timestamp getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Timestamp updatedAt) {
        this.updatedAt = updatedAt;
    }
}
