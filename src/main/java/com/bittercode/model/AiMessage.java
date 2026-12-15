package com.bittercode.model;

import java.util.Locale;
import java.util.Objects;

/**
 * Một tin nhắn gửi trong mảng messages tới API chat completions.
 * Chỉ chấp nhận role: system, user, assistant.
 */
public final class AiMessage {

    public static final String ROLE_SYSTEM = "system";
    public static final String ROLE_USER = "user";
    public static final String ROLE_ASSISTANT = "assistant";

    private final String role;
    private final String content;

    public AiMessage(String role, String content) {
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        String normalizedRole = role.trim().toLowerCase(Locale.ROOT);
        if (!ROLE_SYSTEM.equals(normalizedRole)
                && !ROLE_USER.equals(normalizedRole)
                && !ROLE_ASSISTANT.equals(normalizedRole)) {
            throw new IllegalArgumentException("Unsupported AI message role: " + role);
        }
        this.role = normalizedRole;
        this.content = content != null ? content : "";
    }

    public String getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AiMessage)) return false;
        AiMessage that = (AiMessage) o;
        return Objects.equals(role, that.role) && Objects.equals(content, that.content);
    }

    @Override
    public int hashCode() {
        return Objects.hash(role, content);
    }
}
