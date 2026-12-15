package com.bittercode.model;

/**
 * Kết quả trả về sau khi lưu thành công 1 lượt trao đổi (USER + ASSISTANT) trong giao dịch.
 */
public final class ChatExchangeResult {

    private final long conversationId;
    private final long userMessageId;
    private final long assistantMessageId;
    private final String conversationTitle;

    public ChatExchangeResult(long conversationId, long userMessageId,
                              long assistantMessageId, String conversationTitle) {
        this.conversationId = conversationId;
        this.userMessageId = userMessageId;
        this.assistantMessageId = assistantMessageId;
        this.conversationTitle = conversationTitle != null ? conversationTitle : "";
    }

    public long getConversationId() {
        return conversationId;
    }

    public long getUserMessageId() {
        return userMessageId;
    }

    public long getAssistantMessageId() {
        return assistantMessageId;
    }

    public String getConversationTitle() {
        return conversationTitle;
    }
}
