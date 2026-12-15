package com.bittercode.model;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Thực thể đại diện 1 tin nhắn trong bảng chat_messages, kèm danh sách BookCard dựng lại từ bảng books.
 */
public class ChatMessage {

    public static final String ROLE_USER = "USER";
    public static final String ROLE_ASSISTANT = "ASSISTANT";

    private long id;
    private long conversationId;
    private String role;
    private String content;
    private List<String> recommendedBarcodes = Collections.emptyList();
    private List<BookCard> books = Collections.emptyList();
    private Timestamp createdAt;

    public ChatMessage() {
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public long getConversationId() {
        return conversationId;
    }

    public void setConversationId(long conversationId) {
        this.conversationId = conversationId;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public List<String> getRecommendedBarcodes() {
        return recommendedBarcodes;
    }

    public void setRecommendedBarcodes(List<String> recommendedBarcodes) {
        this.recommendedBarcodes = recommendedBarcodes != null
                ? Collections.unmodifiableList(new ArrayList<>(recommendedBarcodes))
                : Collections.emptyList();
    }

    public List<BookCard> getBooks() {
        return books;
    }

    public void setBooks(List<BookCard> books) {
        this.books = books != null
                ? Collections.unmodifiableList(new ArrayList<>(books))
                : Collections.emptyList();
    }

    public Timestamp getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Timestamp createdAt) {
        this.createdAt = createdAt;
    }
}
