package com.bittercode.service;

import java.util.List;
import java.util.Optional;

import com.bittercode.model.AdvisorTurn;
import com.bittercode.model.ChatConversation;
import com.bittercode.model.ChatExchangeResult;
import com.bittercode.model.ChatMessage;
import com.bittercode.model.StoreException;

/**
 * Dịch vụ lưu và truy vấn lịch sử hội thoại Trợ lý AI tư vấn sách (chat_conversations, chat_messages).
 */
public interface ChatHistoryService {

    int MAX_CONVERSATIONS_PER_USER = 20;
    int MAX_MESSAGES_PER_CONVERSATION = 40;
    int MAX_TITLE_LENGTH = 60;
    int MAX_BARCODES_COLUMN_LENGTH = 1000;

    String ERR_CONVERSATION_LIMIT = "CHAT_CONVERSATION_LIMIT";
    String ERR_MESSAGE_LIMIT = "CHAT_MESSAGE_LIMIT";
    String ERR_CONVERSATION_NOT_FOUND = "CHAT_CONVERSATION_NOT_FOUND";

    ChatConversation createConversation(String username, String title) throws StoreException;

    Optional<ChatConversation> findConversationOwnedBy(long conversationId, String username) throws StoreException;

    List<ChatConversation> listConversations(String username, int limit) throws StoreException;

    List<ChatMessage> getMessages(long conversationId, String username, int limit) throws StoreException;

    List<AdvisorTurn> getRecentTurns(long conversationId, int n) throws StoreException;

    int countConversations(String username) throws StoreException;

    int countMessages(long conversationId) throws StoreException;

    boolean deleteConversation(long conversationId, String username) throws StoreException;

    int purgeOlderThan(int days) throws StoreException;

    ChatExchangeResult saveExchange(Long conversationIdOrNull, String username, String titleIfNew,
                                    String userText, String assistantText,
                                    List<String> recommendedBarcodes) throws StoreException;
}
