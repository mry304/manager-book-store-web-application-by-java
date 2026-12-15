package com.bittercode.service.impl;

import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.bittercode.model.AiChatResult;
import com.bittercode.model.AiException;
import com.bittercode.model.AiMessage;
import com.bittercode.service.AiChatClient;

/**
 * Cài đặt AiChatClient giả lập phục vụ phát triển giao diện mà không tốn hạn mức API thật.
 * CHỈ được kích hoạt tường minh khi AI_PROVIDER=mock (không bao giờ là mặc định).
 */
public class MockAiChatClient implements AiChatClient {

    public static final long DEFAULT_SIMULATED_DELAY_MS = 300L;

    private static final String BOOK_LIST_START = "--- DANH SÁCH SÁCH ---";
    private static final String BOOK_LIST_END = "--- HẾT DANH SÁCH SÁCH ---";
    private static final Pattern FIRST_BOOK_PATTERN =
            Pattern.compile("(?m)^-\\s*barcode:\\s*([^|\\r\\n]+?)\\s*\\|\\s*tên:\\s*([^|\\r\\n]+?)\\s*\\|");

    private final long simulatedDelayMs;

    public MockAiChatClient() {
        this(DEFAULT_SIMULATED_DELAY_MS);
    }

    public MockAiChatClient(long simulatedDelayMs) {
        this.simulatedDelayMs = Math.max(0L, simulatedDelayMs);
    }

    @Override
    public AiChatResult chat(List<AiMessage> messages) throws AiException {
        if (messages == null || messages.isEmpty()) {
            throw new AiException("Danh sách tin nhắn gửi AI không hợp lệ.", "messages is null or empty", 400);
        }

        if (simulatedDelayMs > 0L) {
            try {
                Thread.sleep(simulatedDelayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        String latestUserContent = findLatestUserContent(messages);
        String bookBlock = extractBookBlock(latestUserContent);
        String replyText;

        if (bookBlock != null) {
            Matcher matcher = FIRST_BOOK_PATTERN.matcher(bookBlock);
            if (matcher.find()) {
                String firstBarcode = matcher.group(1).trim();
                String firstTitle = matcher.group(2).trim();
                replyText = "Đây là phản hồi mẫu ở chế độ giả lập. Mình gợi ý bạn tham khảo cuốn "
                        + firstTitle + " [[BOOK:" + firstBarcode + "]] hiện có tại cửa hàng. "
                        + "Bạn muốn mình tìm thêm sách theo tác giả hoặc chủ đề cụ thể nào nữa không?";
            } else {
                replyText = buildClarifyingReply();
            }
        } else {
            replyText = buildClarifyingReply();
        }

        String requestId = "mock-" + UUID.randomUUID().toString().substring(0, 8);
        return new AiChatResult(replyText, 0, requestId);
    }

    private static String findLatestUserContent(List<AiMessage> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            AiMessage msg = messages.get(i);
            if (msg != null && AiMessage.ROLE_USER.equals(msg.getRole())) {
                return msg.getContent();
            }
        }
        return "";
    }

    private static String extractBookBlock(String userContent) {
        if (userContent == null || userContent.isEmpty()) {
            return null;
        }
        int start = userContent.indexOf(BOOK_LIST_START);
        if (start < 0) {
            return null;
        }
        int contentStart = start + BOOK_LIST_START.length();
        int end = userContent.indexOf(BOOK_LIST_END, contentStart);
        if (end < 0) {
            return userContent.substring(contentStart);
        }
        return userContent.substring(contentStart, end);
    }

    private static String buildClarifyingReply() {
        return "Đây là phản hồi mẫu ở chế độ giả lập. Hiện chưa có cuốn sách nào trong danh sách khớp với yêu cầu của bạn. "
                + "Bạn có thể chia sẻ thêm thể loại, chủ đề hoặc mục tiêu đọc để mình tư vấn chính xác hơn nhé!";
    }
}
