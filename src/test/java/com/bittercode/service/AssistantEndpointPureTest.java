package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.model.AdvisorReply;
import com.bittercode.model.AdvisorTurn;
import com.bittercode.model.AiChatResult;
import com.bittercode.model.AiConfigException;
import com.bittercode.model.AiException;
import com.bittercode.model.AiInputValidationException;
import com.bittercode.model.AiMessage;
import com.bittercode.model.AiRateLimitException;
import com.bittercode.model.AiUnavailableException;
import com.bittercode.model.AssistantBookSummary;
import com.bittercode.model.BookCard;
import com.bittercode.model.ChatConversation;
import com.bittercode.model.ChatExchangeResult;
import com.bittercode.model.ChatMessage;
import com.bittercode.model.StoreException;
import com.bittercode.service.AssistantApiHandler.ApiResponse;
import com.bittercode.service.AssistantApiHandler.BodyTooLargeException;
import com.bittercode.service.impl.BookAdvisorServiceImpl;
import com.bittercode.service.impl.ChatHistoryServiceImpl;
import com.bittercode.service.impl.MockAiChatClient;
import com.bittercode.service.impl.OpenAiCompatibleChatClient;
import com.bittercode.util.AiChatClientFactory;
import com.bittercode.util.AiRateLimiter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Kiểm thử thuần (KHÔNG DB, KHÔNG gọi mạng) cho Giai đoạn 3:
 * - Ánh xạ AiException -> mã HTTP và không lộ technicalDetail
 * - Đọc và giới hạn body 4 KB, kiểm tra Content-Type và JSON đầu vào lỗi
 * - Luồng handleChat: chưa cấu hình (503), chặn đồng thời (429), rate limit (429 + Retry-After),
 *   IDOR (404), vượt 40 tin nhắn (400), lỗi AI không lưu DB, thành công lưu DB & trả JSON chuẩn
 * - Tạo tiêu đề hội thoại <= 60 ký tự, (de)serialize mảng JSON barcode (<= 1000 ký tự, chịu lỗi JSON hỏng)
 * - MockAiChatClient và AiChatClientFactory
 */
class AssistantEndpointPureTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String JSON_CT = "application/json; charset=UTF-8";

    @Test
    @DisplayName("Ánh xạ AiException -> mã HTTP chuẩn và chỉ trả userMessage (không lộ technicalDetail)")
    void testMapAiExceptionToResponse() {
        ApiResponse r400 = AssistantApiHandler.mapAiExceptionToResponse(
                new AiInputValidationException("Câu hỏi không hợp lệ", "SECRET_TECH_400"));
        assertEquals(400, r400.getStatusCode());
        assertEquals("Câu hỏi không hợp lệ", r400.getBody().get("message"));
        assertFalse(r400.getBody().toString().contains("SECRET_TECH_400"));

        ApiResponse r429 = AssistantApiHandler.mapAiExceptionToResponse(
                new AiRateLimitException("Quá tải", "SECRET_TECH_429", 35L));
        assertEquals(429, r429.getStatusCode());
        assertEquals("35", r429.getHeaders().get("Retry-After"));
        assertEquals("Quá tải", r429.getBody().get("message"));

        ApiResponse r503Config = AssistantApiHandler.mapAiExceptionToResponse(
                new AiConfigException("Chưa cấu hình", "SECRET_API_KEY_DETAIL", 401));
        assertEquals(503, r503Config.getStatusCode());
        assertFalse(r503Config.getBody().toString().contains("SECRET_API_KEY_DETAIL"));

        ApiResponse r503Unavail = AssistantApiHandler.mapAiExceptionToResponse(
                new AiUnavailableException("Tạm gián đoạn", "stacktrace detail", 500));
        assertEquals(503, r503Unavail.getStatusCode());

        ApiResponse r500 = AssistantApiHandler.mapAiExceptionToResponse(
                new AiException("Lỗi chung", "internal detail", 400));
        assertEquals(500, r500.getStatusCode());
    }

    @Test
    @DisplayName("readLimitedBody đọc UTF-8 đúng và chặn body > 4 KB")
    void testReadLimitedBody() throws Exception {
        String okText = "{\"message\":\"Xin chào Trợ lý AI tư vấn sách\"}";
        String read = AssistantApiHandler.readLimitedBody(
                new ByteArrayInputStream(okText.getBytes(StandardCharsets.UTF_8)), 4096);
        assertEquals(okText, read);

        byte[] oversized = new byte[4097];
        Arrays.fill(oversized, (byte) 'a');
        assertThrows(BodyTooLargeException.class, () ->
                AssistantApiHandler.readLimitedBody(new ByteArrayInputStream(oversized), 4096));
    }

    @Test
    @DisplayName("Kiểm tra Content-Type và JSON đầu vào lỗi trong handleChat / handleDeleteConversation")
    void testInvalidContentTypeAndMalformedJson() {
        StubChatHistoryService history = new StubChatHistoryService();
        AssistantApiHandler handler = new AssistantApiHandler(
                (msg, h) -> new AdvisorReply("OK", Collections.emptyList(), false, 10, "r1"),
                history,
                new AiRateLimiter(5, 15, 80),
                () -> true);

        // Content-Type sai -> 415
        assertEquals(415, handler.handleChat("alice", "text/plain", "{\"message\":\"hi\"}").getStatusCode());
        assertEquals(415, handler.handleDeleteConversation("alice", "application/x-www-form-urlencoded", "{}").getStatusCode());

        // JSON lỗi cú pháp hoặc không phải object -> 400
        assertEquals(400, handler.handleChat("alice", JSON_CT, "{broken-json").getStatusCode());
        assertEquals(400, handler.handleChat("alice", JSON_CT, "[\"array\"]").getStatusCode());
        assertEquals(400, handler.handleChat("alice", JSON_CT, "").getStatusCode());

        // conversationId sai kiểu hoặc <= 0 -> 400
        assertEquals(400, handler.handleChat("alice", JSON_CT, "{\"conversationId\":-1,\"message\":\"hi\"}").getStatusCode());
        assertEquals(400, handler.handleChat("alice", JSON_CT, "{\"conversationId\":\"abc\",\"message\":\"hi\"}").getStatusCode());

        // message rỗng hoặc > 500 ký tự -> 400
        assertEquals(400, handler.handleChat("alice", JSON_CT, "{\"message\":\"   \"}").getStatusCode());
        assertEquals(400, handler.handleChat("alice", JSON_CT, "{\"message\":\"" + "a".repeat(501) + "\"}").getStatusCode());

        // delete-conversation thiếu hoặc sai conversationId -> 400
        assertEquals(400, handler.handleDeleteConversation("alice", JSON_CT, "{}").getStatusCode());
        assertEquals(400, handler.handleDeleteConversation("alice", JSON_CT, "{\"conversationId\":0}").getStatusCode());
    }

    @Test
    @DisplayName("Chưa cấu hình AI (không phải mock) -> trả 503 trước khi trừ hạn mức hay gọi DB")
    void testUnconfiguredAiReturns503() {
        StubChatHistoryService history = new StubChatHistoryService();
        AtomicInteger adviseCalls = new AtomicInteger(0);
        AssistantApiHandler handler = new AssistantApiHandler(
                (msg, h) -> {
                    adviseCalls.incrementAndGet();
                    return new AdvisorReply("OK", Collections.emptyList(), false, 1, "r");
                },
                history,
                new AiRateLimiter(1, 1, 1),
                () -> false);

        ApiResponse res = handler.handleChat("alice", JSON_CT, "{\"message\":\"Tìm sách Java\"}");
        assertEquals(503, res.getStatusCode());
        assertTrue(res.getBody().get("message").toString().contains("chưa được cấu hình"));
        assertEquals(0, adviseCalls.get());
        assertEquals(0, history.saveExchangeCalls.get());
    }

    @Test
    @DisplayName("Chặn yêu cầu đồng thời cùng username (429) và luôn giải phóng khóa trong finally kể cả khi AI lỗi")
    void testConcurrentRequestBlockedAndLockReleased() throws Exception {
        CountDownLatch enteredAdvise = new CountDownLatch(1);
        CountDownLatch releaseAdvise = new CountDownLatch(1);

        BookAdvisorService slowAdvisor = (msg, h) -> {
            enteredAdvise.countDown();
            try {
                releaseAdvise.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new AiUnavailableException("AI bận", "simulated failure", 503);
        };

        StubChatHistoryService history = new StubChatHistoryService();
        AssistantApiHandler handler = new AssistantApiHandler(
                slowAdvisor, history, new AiRateLimiter(10, 20, 100), () -> true);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<ApiResponse> firstFuture = pool.submit(() ->
                    handler.handleChat("alice", JSON_CT, "{\"message\":\"Câu hỏi 1\"}"));

            assertTrue(enteredAdvise.await(3, TimeUnit.SECONDS));

            // Yêu cầu thứ 2 cùng username trong lúc yêu cầu 1 chưa xong -> 429
            ApiResponse second = handler.handleChat("alice", JSON_CT, "{\"message\":\"Câu hỏi 2\"}");
            assertEquals(429, second.getStatusCode());
            assertTrue(second.getBody().get("message").toString().contains("đang được xử lý"));

            // Cho yêu cầu 1 kết thúc bằng lỗi -> phải trả 503, KHÔNG gọi saveExchange, và giải phóng khóa
            releaseAdvise.countDown();
            ApiResponse first = firstFuture.get(3, TimeUnit.SECONDS);
            assertEquals(503, first.getStatusCode());
            assertEquals(0, history.saveExchangeCalls.get(), "Lỗi AI không được lưu vào DB");
        } finally {
            pool.shutdownNow();
        }

        // Sau khi yêu cầu 1 kết thúc, username không còn bị kẹt khóa đồng thời
        ApiResponse after = handler.handleChat("alice", JSON_CT, "{\"message\":\"Câu hỏi 3\"}");
        assertEquals(503, after.getStatusCode()); // đi tới advisor (không bị 429 in-flight)
    }

    @Test
    @DisplayName("handleChat: rate limit (429 + Retry-After), IDOR (404), vượt 40 tin nhắn (400), và thành công (200)")
    void testHandleChatFlows() throws Exception {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC);
        AiRateLimiter limiter = new AiRateLimiter(2, 10, 50, fixedClock);
        StubChatHistoryService history = new StubChatHistoryService();
        history.ownedConversationIds.add(10L);
        history.messageCount = 0;

        BookCard card = new BookCard("BC-1", "Clean Code", "Robert C. Martin", 288000, "img/c.jpg",
                "book-detail?barcode=BC-1");
        BookAdvisorService advisor = (msg, h) -> new AdvisorReply(
                "Gợi ý bạn đọc Clean Code.", Collections.singletonList(card), false, 150, "req-1");

        AssistantApiHandler handler = new AssistantApiHandler(advisor, history, limiter, () -> true);

        // 1. Thành công -> 200, lưu exchange với barcode đã kiểm tra, JSON đúng cấu trúc
        ApiResponse ok = handler.handleChat("alice", JSON_CT, "{\"conversationId\":10,\"message\":\"Sách Java\"}");
        assertEquals(200, ok.getStatusCode());
        assertEquals(1, history.saveExchangeCalls.get());
        assertEquals(Collections.singletonList("BC-1"), history.lastSavedBarcodes.get());

        String json = AssistantApiHandler.toJson(ok.getBody());
        JsonNode parsed = MAPPER.readTree(json);
        assertEquals(10L, parsed.get("conversationId").asLong());
        assertEquals("Gợi ý bạn đọc Clean Code.", parsed.get("reply").get("text").asText());
        assertEquals(1, parsed.get("reply").get("books").size());
        assertEquals("BC-1", parsed.get("reply").get("books").get(0).get("barcode").asText());

        // 2. conversationId không thuộc user -> 404 (không lưu DB)
        ApiResponse notOwned = handler.handleChat("alice", JSON_CT, "{\"conversationId\":999,\"message\":\"Sách\"}");
        assertEquals(404, notOwned.getStatusCode());
        assertEquals(1, history.saveExchangeCalls.get());

        // 3. Lượt thứ 3 trong cùng 1 phút -> bị AiRateLimiter chặn 429 + Retry-After
        ApiResponse rateLimited = handler.handleChat("alice", JSON_CT, "{\"message\":\"Lượt 3\"}");
        assertEquals(429, rateLimited.getStatusCode());
        assertNotNull(rateLimited.getHeaders().get("Retry-After"));

        // 4. Kiểm tra vượt 40 tin nhắn -> 400 (dùng limiter mới)
        history.messageCount = 40;
        AssistantApiHandler handlerMsgLimit = new AssistantApiHandler(
                advisor, history, new AiRateLimiter(10, 20, 100, fixedClock), () -> true);
        ApiResponse msgLimitRes = handlerMsgLimit.handleChat("alice", JSON_CT,
                "{\"conversationId\":10,\"message\":\"Tin nhắn thứ 41\"}");
        assertEquals(400, msgLimitRes.getStatusCode());
        assertTrue(msgLimitRes.getBody().get("message").toString().contains("40"));
    }

    @Test
    @DisplayName("Tạo tiêu đề hội thoại từ tin nhắn đầu: loại ký tự điều khiển và cắt tối đa 60 ký tự")
    void testBuildTitleFromMessage() {
        assertEquals("Cuộc trò chuyện mới", ChatHistoryServiceImpl.buildTitleFromMessage(null));
        assertEquals("Cuộc trò chuyện mới", ChatHistoryServiceImpl.buildTitleFromMessage("  \r\n\t  "));
        assertEquals("Gợi ý sách Java cơ bản",
                ChatHistoryServiceImpl.buildTitleFromMessage("  Gợi ý\r\n sách\tJava   cơ bản  "));

        String longTitle = ChatHistoryServiceImpl.buildTitleFromMessage("Sách lập trình " + "rất hay ".repeat(20));
        assertTrue(longTitle.length() <= 60);
        assertTrue(longTitle.endsWith("..."));
    }

    @Test
    @DisplayName("(De)serialize mảng JSON barcode: hỗ trợ ký tự đặc biệt, cắt gọn <= 1000 ký tự, chịu chuỗi lỗi")
    void testBarcodeJsonSerializationAndDeserialization() {
        List<String> special = Arrays.asList("A,B", "C\"D", "UB-12/A B", "A,B");
        String json = ChatHistoryServiceImpl.serializeBarcodesJson(special);
        assertNotNull(json);
        assertEquals(Arrays.asList("A,B", "C\"D", "UB-12/A B"),
                ChatHistoryServiceImpl.deserializeBarcodesJson(json));

        // Danh sách dài vượt 1000 ký tự -> bỏ bớt phần tử cuối để vừa <= 1000
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            many.add("BARCODE-VERY-LONG-IDENTIFIER-" + String.format("%03d", i));
        }
        String capped = ChatHistoryServiceImpl.serializeBarcodesJson(many);
        assertNotNull(capped);
        assertTrue(capped.length() <= ChatHistoryService.MAX_BARCODES_COLUMN_LENGTH);
        List<String> restored = ChatHistoryServiceImpl.deserializeBarcodesJson(capped);
        assertFalse(restored.isEmpty());
        assertTrue(restored.size() < many.size());
        assertEquals(many.get(0), restored.get(0));

        // Chuỗi rỗng hoặc JSON lỗi -> coi như rỗng, không ném ngoại lệ
        assertNull(ChatHistoryServiceImpl.serializeBarcodesJson(Collections.emptyList()));
        assertTrue(ChatHistoryServiceImpl.deserializeBarcodesJson(null).isEmpty());
        assertTrue(ChatHistoryServiceImpl.deserializeBarcodesJson("").isEmpty());
        assertTrue(ChatHistoryServiceImpl.deserializeBarcodesJson("not-json-at-all").isEmpty());
        assertTrue(ChatHistoryServiceImpl.deserializeBarcodesJson("{\"not\":\"array\"}").isEmpty());
    }

    @Test
    @DisplayName("MockAiChatClient trích barcode đầu tiên từ khối DANH SÁCH SÁCH và hỏi lại nếu danh sách rỗng")
    void testMockAiChatClient() throws Exception {
        MockAiChatClient mockClient = new MockAiChatClient(0L);

        List<AssistantBookSummary> twoBooks = Arrays.asList(
                new AssistantBookSummary("9780132350884", "Clean Code", "Robert C. Martin", "NXB A", 288000, "", "Hay"),
                new AssistantBookSummary("9780132778046", "Effective Java", "Joshua Bloch", "NXB B", 368000, "", "Tốt")
        );
        String userWithBooks = BookAdvisorServiceImpl.buildUserMessageWithBooks("Tìm sách Java", twoBooks, false);
        AiChatResult withBooksResult = mockClient.chat(Arrays.asList(
                new AiMessage(AiMessage.ROLE_SYSTEM, BookAdvisorServiceImpl.buildSystemPrompt()),
                new AiMessage(AiMessage.ROLE_USER, userWithBooks)
        ));
        assertTrue(withBooksResult.getContent().contains("[[BOOK:9780132350884]]"));
        assertFalse(withBooksResult.getContent().contains("[[BOOK:9780132778046]]"));

        String userWithoutBooks = BookAdvisorServiceImpl.buildUserMessageWithBooks("Tìm sách", Collections.emptyList(), true);
        AiChatResult noBooksResult = mockClient.chat(Collections.singletonList(
                new AiMessage(AiMessage.ROLE_USER, userWithoutBooks)));
        assertFalse(noBooksResult.getContent().contains("[[BOOK:"));
        assertFalse(noBooksResult.getContent().trim().isEmpty());
    }

    @Test
    @DisplayName("AiChatClientFactory chỉ trả MockAiChatClient khi AI_PROVIDER=mock; mặc định là OpenAiCompatibleChatClient")
    void testAiChatClientFactory() {
        assertInstanceOf(MockAiChatClient.class, AiChatClientFactory.create("mock"));
        assertInstanceOf(MockAiChatClient.class, AiChatClientFactory.create("  MOCK "));
        assertInstanceOf(OpenAiCompatibleChatClient.class, AiChatClientFactory.create("groq"));
        assertInstanceOf(OpenAiCompatibleChatClient.class, AiChatClientFactory.create(""));
        assertInstanceOf(OpenAiCompatibleChatClient.class, AiChatClientFactory.create(null));
        assertInstanceOf(OpenAiCompatibleChatClient.class, AiChatClientFactory.create("openai"));
    }

    private static final class StubChatHistoryService implements ChatHistoryService {
        final List<Long> ownedConversationIds = new ArrayList<>();
        final AtomicInteger saveExchangeCalls = new AtomicInteger(0);
        final AtomicReference<List<String>> lastSavedBarcodes = new AtomicReference<>();
        int conversationCount = 0;
        int messageCount = 0;

        @Override
        public ChatConversation createConversation(String username, String title) {
            return new ChatConversation(1L, username, title, new Timestamp(System.currentTimeMillis()),
                    new Timestamp(System.currentTimeMillis()));
        }

        @Override
        public Optional<ChatConversation> findConversationOwnedBy(long conversationId, String username) {
            if (ownedConversationIds.contains(conversationId)) {
                return Optional.of(new ChatConversation(conversationId, username, "Test",
                        new Timestamp(System.currentTimeMillis()), new Timestamp(System.currentTimeMillis())));
            }
            return Optional.empty();
        }

        @Override
        public List<ChatConversation> listConversations(String username, int limit) {
            return Collections.emptyList();
        }

        @Override
        public List<ChatMessage> getMessages(long conversationId, String username, int limit) {
            return Collections.emptyList();
        }

        @Override
        public List<AdvisorTurn> getRecentTurns(long conversationId, int n) {
            return Collections.emptyList();
        }

        @Override
        public int countConversations(String username) {
            return conversationCount;
        }

        @Override
        public int countMessages(long conversationId) {
            return messageCount;
        }

        @Override
        public boolean deleteConversation(long conversationId, String username) {
            return ownedConversationIds.remove(conversationId);
        }

        @Override
        public int purgeOlderThan(int days) {
            return 0;
        }

        @Override
        public ChatExchangeResult saveExchange(Long conversationIdOrNull, String username, String titleIfNew,
                                               String userText, String assistantText, List<String> recommendedBarcodes)
                throws StoreException {
            saveExchangeCalls.incrementAndGet();
            lastSavedBarcodes.set(recommendedBarcodes);
            long cid = conversationIdOrNull != null ? conversationIdOrNull : 100L;
            return new ChatExchangeResult(cid, 1L, 2L, titleIfNew);
        }
    }
}
