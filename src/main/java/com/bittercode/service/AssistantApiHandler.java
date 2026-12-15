package com.bittercode.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.bittercode.model.AdvisorReply;
import com.bittercode.model.AdvisorTurn;
import com.bittercode.model.AiConfigException;
import com.bittercode.model.AiException;
import com.bittercode.model.AiInputValidationException;
import com.bittercode.model.AiRateLimitException;
import com.bittercode.model.AiUnavailableException;
import com.bittercode.model.BookCard;
import com.bittercode.model.ChatConversation;
import com.bittercode.model.ChatExchangeResult;
import com.bittercode.model.ChatMessage;
import com.bittercode.model.StoreException;
import com.bittercode.service.impl.BookAdvisorServiceImpl;
import com.bittercode.service.impl.ChatHistoryServiceImpl;
import com.bittercode.util.AiConfig;
import com.bittercode.util.AiRateLimiter;
import com.bittercode.util.AiRateLimiter.AcquireResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Lớp xử lý nghiệp vụ các endpoint JSON /api/assistant/* tách khỏi HttpServletRequest/Response
 * để dễ kiểm thử thuần bằng JUnit 5 mà không cần thư viện mock servlet.
 *
 * Mọi JSON trả về đều được tuần tự hóa bằng Jackson ObjectMapper (không ghép chuỗi).
 * Không bao giờ ghi nội dung tin nhắn hay khóa API vào log.
 */
public class AssistantApiHandler {

    private static final Logger LOGGER = Logger.getLogger(AssistantApiHandler.class.getName());
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static final String CSRF_HEADER_NAME = "X-CSRF-Token";
    public static final int MAX_REQUEST_BODY_BYTES = 4096;
    public static final int RECENT_HISTORY_TURNS = 6;

    private final BookAdvisorService advisorService;
    private final ChatHistoryService historyService;
    private final AiRateLimiter rateLimiter;
    private final BooleanSupplier aiReadySupplier;
    private final Set<String> inFlightUsers = ConcurrentHashMap.newKeySet();

    public AssistantApiHandler() {
        this(new BookAdvisorServiceImpl(),
                new ChatHistoryServiceImpl(),
                AiRateLimiter.getDefault(),
                AiConfig::isReady);
    }

    public AssistantApiHandler(BookAdvisorService advisorService,
                               ChatHistoryService historyService,
                               AiRateLimiter rateLimiter,
                               BooleanSupplier aiReadySupplier) {
        if (advisorService == null || historyService == null || rateLimiter == null || aiReadySupplier == null) {
            throw new IllegalArgumentException("Dependencies must not be null");
        }
        this.advisorService = advisorService;
        this.historyService = historyService;
        this.rateLimiter = rateLimiter;
        this.aiReadySupplier = aiReadySupplier;
    }

    /**
     * GET /api/assistant/init
     */
    public ApiResponse handleInit(String username, String csrfToken) {
        String cleanUser = username != null ? username.trim() : "";
        try {
            List<ChatConversation> conversations = historyService.listConversations(
                    cleanUser, ChatHistoryService.MAX_CONVERSATIONS_PER_USER);

            List<Map<String, Object>> convList = new ArrayList<>(conversations.size());
            for (ChatConversation conv : conversations) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", conv.getId());
                item.put("title", conv.getTitle());
                item.put("updatedAt", formatTimestampIso(conv.getUpdatedAt()));
                convList.add(item);
            }

            Map<String, Object> limits = new LinkedHashMap<>();
            limits.put("maxMessageLength", BookAdvisorServiceImpl.MAX_USER_MESSAGE_CHARS);

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("csrfToken", csrfToken != null ? csrfToken : "");
            body.put("conversations", convList);
            body.put("limits", limits);

            return ApiResponse.ok(body);
        } catch (StoreException e) {
            return mapStoreExceptionToResponse(e);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[AssistantApiHandler] Unexpected error in handleInit", e);
            return ApiResponse.error(500, "Không thể khởi tạo Trợ lý AI lúc này. Vui lòng thử lại sau.");
        }
    }

    /**
     * GET /api/assistant/messages?conversationId=...
     */
    public ApiResponse handleGetMessages(String username, String conversationIdParam) {
        String cleanUser = username != null ? username.trim() : "";
        Long conversationId = parsePositiveLongParam(conversationIdParam);
        if (conversationId == null) {
            return ApiResponse.error(400, "Tham số conversationId không hợp lệ.");
        }

        try {
            Optional<ChatConversation> owned = historyService.findConversationOwnedBy(conversationId, cleanUser);
            if (owned.isEmpty()) {
                return ApiResponse.error(404, "Không tìm thấy cuộc trò chuyện.");
            }

            List<ChatMessage> messages = historyService.getMessages(
                    conversationId, cleanUser, ChatHistoryService.MAX_MESSAGES_PER_CONVERSATION);

            List<Map<String, Object>> msgList = new ArrayList<>(messages.size());
            for (ChatMessage msg : messages) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("role", msg.getRole());
                item.put("content", msg.getContent());
                item.put("createdAt", formatTimestampIso(msg.getCreatedAt()));
                item.put("books", serializeBookCards(msg.getBooks()));
                msgList.add(item);
            }

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("conversationId", conversationId);
            body.put("messages", msgList);
            return ApiResponse.ok(body);
        } catch (StoreException e) {
            return mapStoreExceptionToResponse(e);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[AssistantApiHandler] Unexpected error in handleGetMessages", e);
            return ApiResponse.error(500, "Không thể tải tin nhắn của cuộc trò chuyện lúc này.");
        }
    }

    /**
     * POST /api/assistant/chat
     * (Phiên CUSTOMER, CSRF header và giới hạn đọc body 4 KB đã được kiểm tra ở tầng Servlet.)
     */
    public ApiResponse handleChat(String username, String contentType, String rawBody) {
        String cleanUser = username != null ? username.trim() : "";
        String normalizedLockKey = cleanUser.toLowerCase(Locale.ROOT);

        // (c) Kiểm tra Content-Type và phân tích JSON đầu vào
        if (!isJsonContentType(contentType)) {
            return ApiResponse.error(415, "Content-Type phải là application/json.");
        }

        JsonNode root;
        try {
            if (rawBody == null || rawBody.trim().isEmpty()) {
                return ApiResponse.error(400, "Dữ liệu yêu cầu không được rỗng.");
            }
            root = MAPPER.readTree(rawBody);
            if (root == null || !root.isObject()) {
                return ApiResponse.error(400, "Dữ liệu JSON không hợp lệ.");
            }
        } catch (Exception e) {
            return ApiResponse.error(400, "Dữ liệu JSON không hợp lệ.");
        }

        Long conversationId = null;
        if (root.has("conversationId") && !root.get("conversationId").isNull()) {
            JsonNode idNode = root.get("conversationId");
            if (!idNode.isIntegralNumber() || idNode.asLong() <= 0) {
                return ApiResponse.error(400, "Mã cuộc trò chuyện không hợp lệ.");
            }
            conversationId = idNode.asLong();
        }

        if (!root.has("message") || !root.get("message").isTextual()) {
            return ApiResponse.error(400, "Vui lòng nhập câu hỏi cần tư vấn sách.");
        }
        String rawMessage = root.get("message").asText();

        String cleanMessage;
        try {
            cleanMessage = BookAdvisorServiceImpl.validateAndNormalizeUserMessage(rawMessage);
        } catch (AiInputValidationException e) {
            return mapAiExceptionToResponse(e);
        }

        // Kiểm tra cấu hình AI trước khi trừ hạn mức người dùng
        if (!aiReadySupplier.getAsBoolean()) {
            AiConfig.warnIfNotConfigured();
            return ApiResponse.error(503, "Trợ lý AI hiện chưa được cấu hình. Vui lòng liên hệ quản trị viên.");
        }

        // (d) Chặn đồng thời theo username
        if (!inFlightUsers.add(normalizedLockKey)) {
            return ApiResponse.error(429, "Yêu cầu trước của bạn vẫn đang được xử lý. Vui lòng chờ hoàn tất rồi thử lại.");
        }

        try {
            // (e) Kiểm tra giới hạn tần suất (phút / ngày / toàn hệ thống)
            AcquireResult acquire = rateLimiter.tryAcquire(normalizedLockKey);
            if (!acquire.isAllowed()) {
                Map<String, String> headers = Collections.singletonMap(
                        "Retry-After", String.valueOf(acquire.getRetryAfterSeconds()));
                return ApiResponse.error(429, acquire.getUserMessage(), headers);
            }

            // (f) Kiểm tra quyền sở hữu & giới hạn hội thoại / tin nhắn
            if (conversationId != null) {
                Optional<ChatConversation> owned = historyService.findConversationOwnedBy(conversationId, cleanUser);
                if (owned.isEmpty()) {
                    return ApiResponse.error(404, "Không tìm thấy cuộc trò chuyện.");
                }
                int msgCount = historyService.countMessages(conversationId);
                if (msgCount + 2 > ChatHistoryService.MAX_MESSAGES_PER_CONVERSATION) {
                    return ApiResponse.error(400,
                            "Cuộc trò chuyện này đã đạt tối đa " + ChatHistoryService.MAX_MESSAGES_PER_CONVERSATION
                                    + " tin nhắn. Vui lòng tạo cuộc trò chuyện mới để tiếp tục.");
                }
            } else {
                int convCount = historyService.countConversations(cleanUser);
                if (convCount >= ChatHistoryService.MAX_CONVERSATIONS_PER_USER) {
                    return ApiResponse.error(400,
                            "Bạn đã đạt tối đa " + ChatHistoryService.MAX_CONVERSATIONS_PER_USER
                                    + " cuộc trò chuyện. Vui lòng xóa bớt hội thoại cũ trước khi tạo cuộc trò chuyện mới.");
                }
            }

            // (g) Lấy tối đa 6 lượt gần nhất làm lịch sử
            List<AdvisorTurn> history = (conversationId != null)
                    ? historyService.getRecentTurns(conversationId, RECENT_HISTORY_TURNS)
                    : Collections.emptyList();

            // (h) Gọi BookAdvisorService
            AdvisorReply reply = advisorService.advise(cleanMessage, history);

            // (i) CHỈ KHI thành công mới lưu trao đổi vào CSDL (barcode lấy từ BookCard đã kiểm tra)
            List<String> verifiedBarcodes = new ArrayList<>(reply.getBooks().size());
            for (BookCard card : reply.getBooks()) {
                verifiedBarcodes.add(card.getBarcode());
            }
            ChatExchangeResult saved = historyService.saveExchange(
                    conversationId,
                    cleanUser,
                    cleanMessage,
                    cleanMessage,
                    reply.getText(),
                    verifiedBarcodes);

            // (j) Trả JSON {conversationId, reply: {text, books}}
            Map<String, Object> replyObj = new LinkedHashMap<>();
            replyObj.put("text", reply.getText());
            replyObj.put("books", serializeBookCards(reply.getBooks()));

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("conversationId", saved.getConversationId());
            body.put("reply", replyObj);
            return ApiResponse.ok(body);
        } catch (AiException e) {
            LOGGER.warning("[AssistantApiHandler] AI error (" + e.getClass().getSimpleName()
                    + ", httpStatus=" + e.getHttpStatus() + "): " + e.getTechnicalDetail());
            return mapAiExceptionToResponse(e);
        } catch (StoreException e) {
            return mapStoreExceptionToResponse(e);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[AssistantApiHandler] Unexpected error in handleChat", e);
            return ApiResponse.error(500, "Đã xảy ra lỗi hệ thống. Vui lòng thử lại sau.");
        } finally {
            inFlightUsers.remove(normalizedLockKey);
        }
    }

    /**
     * POST /api/assistant/delete-conversation
     */
    public ApiResponse handleDeleteConversation(String username, String contentType, String rawBody) {
        String cleanUser = username != null ? username.trim() : "";

        if (!isJsonContentType(contentType)) {
            return ApiResponse.error(415, "Content-Type phải là application/json.");
        }

        JsonNode root;
        try {
            if (rawBody == null || rawBody.trim().isEmpty()) {
                return ApiResponse.error(400, "Dữ liệu yêu cầu không được rỗng.");
            }
            root = MAPPER.readTree(rawBody);
            if (root == null || !root.isObject()) {
                return ApiResponse.error(400, "Dữ liệu JSON không hợp lệ.");
            }
        } catch (Exception e) {
            return ApiResponse.error(400, "Dữ liệu JSON không hợp lệ.");
        }

        if (!root.has("conversationId") || !root.get("conversationId").isIntegralNumber()
                || root.get("conversationId").asLong() <= 0) {
            return ApiResponse.error(400, "Mã cuộc trò chuyện không hợp lệ.");
        }
        long conversationId = root.get("conversationId").asLong();

        try {
            boolean deleted = historyService.deleteConversation(conversationId, cleanUser);
            if (!deleted) {
                return ApiResponse.error(404, "Không tìm thấy cuộc trò chuyện.");
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("deleted", true);
            body.put("conversationId", conversationId);
            return ApiResponse.ok(body);
        } catch (StoreException e) {
            return mapStoreExceptionToResponse(e);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[AssistantApiHandler] Unexpected error in handleDeleteConversation", e);
            return ApiResponse.error(500, "Không thể xóa cuộc trò chuyện lúc này.");
        }
    }

    /**
     * Đọc luồng body UTF-8 với giới hạn byte tối đa (4 KB). Vượt ngưỡng thì ném BodyTooLargeException.
     */
    public static String readLimitedBody(InputStream in, int maxBytes) throws BodyTooLargeException, IOException {
        if (in == null) {
            return "";
        }
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 1024));
        byte[] buffer = new byte[512];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new BodyTooLargeException("Request body exceeds " + maxBytes + " bytes");
            }
            out.write(buffer, 0, read);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    /**
     * Kiểm tra Content-Type có phải application/json (cho phép kèm tham số charset).
     */
    public static boolean isJsonContentType(String contentType) {
        if (contentType == null) {
            return false;
        }
        String normalized = contentType.trim().toLowerCase(Locale.ROOT);
        if ("application/json".equals(normalized)) {
            return true;
        }
        return normalized.startsWith("application/json;");
    }

    /**
     * Ánh xạ AiException sang mã HTTP và thông báo tiếng Việt thân thiện (không lộ technicalDetail).
     */
    public static ApiResponse mapAiExceptionToResponse(AiException ex) {
        if (ex == null) {
            return ApiResponse.error(500, "Đã xảy ra lỗi hệ thống. Vui lòng thử lại sau.");
        }
        String userMessage = (ex.getUserMessage() != null && !ex.getUserMessage().trim().isEmpty())
                ? ex.getUserMessage()
                : "Đã xảy ra lỗi khi xử lý yêu cầu tư vấn. Vui lòng thử lại sau.";

        if (ex instanceof AiInputValidationException) {
            return ApiResponse.error(400, userMessage);
        }
        if (ex instanceof AiRateLimitException) {
            AiRateLimitException rle = (AiRateLimitException) ex;
            Map<String, String> headers = (rle.getRetryAfterSeconds() != null && rle.getRetryAfterSeconds() > 0)
                    ? Collections.singletonMap("Retry-After", String.valueOf(rle.getRetryAfterSeconds()))
                    : Collections.emptyMap();
            return ApiResponse.error(429, userMessage, headers);
        }
        if (ex instanceof AiConfigException || ex instanceof AiUnavailableException) {
            return ApiResponse.error(503, userMessage);
        }
        return ApiResponse.error(500, userMessage);
    }

    /**
     * Tuần tự hóa đối tượng sang JSON bằng Jackson ObjectMapper.
     */
    public static String toJson(Object value) throws IOException {
        return MAPPER.writeValueAsString(value);
    }

    private static ApiResponse mapStoreExceptionToResponse(StoreException ex) {
        int status = ex.getStatusCode();
        if (status == 400 || status == 404 || status == 403) {
            return ApiResponse.error(status, ex.getErrorMessage());
        }
        LOGGER.log(Level.WARNING, "[AssistantApiHandler] StoreException status=" + status + ", code=" + ex.getErrorCode());
        return ApiResponse.error(500, "Đã xảy ra lỗi cơ sở dữ liệu. Vui lòng thử lại sau.");
    }

    private static List<Map<String, Object>> serializeBookCards(List<BookCard> cards) {
        if (cards == null || cards.isEmpty()) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> list = new ArrayList<>(cards.size());
        for (BookCard card : cards) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("barcode", card.getBarcode());
            item.put("name", card.getName());
            item.put("author", card.getAuthor());
            item.put("price", card.getPrice());
            item.put("imageUrl", card.getImageUrl());
            item.put("detailUrl", card.getDetailUrl());
            list.add(item);
        }
        return list;
    }

    private static Long parsePositiveLongParam(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            long val = Long.parseLong(raw.trim());
            return val > 0 ? val : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String formatTimestampIso(Timestamp ts) {
        if (ts == null) {
            return null;
        }
        return Instant.ofEpochMilli(ts.getTime()).toString();
    }

    public static final class BodyTooLargeException extends IOException {
        private static final long serialVersionUID = 1L;

        public BodyTooLargeException(String message) {
            super(message);
        }
    }

    public static final class ApiResponse {
        private final int statusCode;
        private final Map<String, Object> body;
        private final Map<String, String> headers;

        public ApiResponse(int statusCode, Map<String, Object> body, Map<String, String> headers) {
            this.statusCode = statusCode;
            this.body = body != null ? Collections.unmodifiableMap(body) : Collections.emptyMap();
            this.headers = headers != null ? Collections.unmodifiableMap(headers) : Collections.emptyMap();
        }

        public static ApiResponse ok(Map<String, Object> body) {
            return new ApiResponse(200, body, Collections.emptyMap());
        }

        public static ApiResponse error(int statusCode, String message) {
            return error(statusCode, message, Collections.emptyMap());
        }

        public static ApiResponse error(int statusCode, String message, Map<String, String> headers) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("error", 1);
            body.put("message", message != null ? message : "");
            return new ApiResponse(statusCode, body, headers);
        }

        public int getStatusCode() {
            return statusCode;
        }

        public Map<String, Object> getBody() {
            return body;
        }

        public Map<String, String> getHeaders() {
            return headers;
        }
    }
}
