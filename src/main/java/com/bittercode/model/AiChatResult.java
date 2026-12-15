package com.bittercode.model;

/**
 * Kết quả trả về từ AiChatClient.
 * Không bao giờ chứa nội dung reasoning nội bộ của model.
 */
public final class AiChatResult {

    private final String content;
    private final Integer totalTokens;
    private final String requestId;

    public AiChatResult(String content, Integer totalTokens, String requestId) {
        this.content = content != null ? content : "";
        this.totalTokens = totalTokens;
        this.requestId = requestId;
    }

    public String getContent() {
        return content;
    }

    public Integer getTotalTokens() {
        return totalTokens;
    }

    public String getRequestId() {
        return requestId;
    }
}
