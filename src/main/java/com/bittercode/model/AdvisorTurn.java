package com.bittercode.model;

import java.util.Locale;

/**
 * Một lượt hội thoại lịch sử truyền vào BookAdvisorService (chỉ nhận role user hoặc assistant).
 */
public final class AdvisorTurn {

    private final String role;
    private final String content;

    public AdvisorTurn(String role, String content) {
        this.role = role != null ? role.trim().toLowerCase(Locale.ROOT) : "";
        this.content = content != null ? content : "";
    }

    public String getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }
}
