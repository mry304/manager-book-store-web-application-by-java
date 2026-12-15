package com.bittercode.model;

/**
 * Kết quả trả về từ AiChatClient.
 * Không bao giờ chứa nội dung reasoning nội bộ của model.
 */
public final class AiChatResult {

    private final String content;
    private final Integer totalTokens;
    private final String requestId;
    private final boolean truncated;

    public AiChatResult(String content, Integer totalTokens, String requestId) {
        this(content, totalTokens, requestId, false);
    }

    public AiChatResult(String content, Integer totalTokens, String requestId, boolean truncated) {
        this.content = content != null ? content : "";
        this.totalTokens = totalTokens;
        this.requestId = requestId;
        this.truncated = truncated;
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

    public boolean isTruncated() {
        return truncated;
    }
}
