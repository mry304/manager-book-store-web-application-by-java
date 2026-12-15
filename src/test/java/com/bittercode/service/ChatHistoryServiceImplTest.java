package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.model.AdvisorTurn;
import com.bittercode.model.ChatConversation;
import com.bittercode.model.ChatExchangeResult;
import com.bittercode.model.ChatMessage;
import com.bittercode.model.StoreException;
import com.bittercode.service.impl.ChatHistoryServiceImpl;
import com.bittercode.util.DBUtil;

/**
 * Kiểm thử tích hợp CSDL cho ChatHistoryServiceImpl (KHÔNG gọi API Groq).
 * - User thử có tiền tố "T_", sách thử có barcode bắt đầu bằng "AIT-".
 * - Dọn sạch toàn bộ dữ liệu thử trong @AfterEach.
 *
 * Người dùng tự chạy bằng:
 *   mvn test -Dtest=ChatHistoryServiceImplTest
 */
class ChatHistoryServiceImplTest {

    private static final String USER_PREFIX = "T_AI_";
    private static final String BOOK_PREFIX = "AIT-";

    private ChatHistoryService historyService;
    private String userA;
    private String userB;

    @BeforeEach
    void setUp() throws Exception {
        historyService = new ChatHistoryServiceImpl();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        userA = USER_PREFIX + "A_" + suffix;
        userB = USER_PREFIX + "B_" + suffix;
        insertTestUser(userA);
        insertTestUser(userB);
    }

    @AfterEach
    void tearDown() {
        try (Connection con = DBUtil.getConnection()) {
            execUpdate(con, "DELETE FROM chat_conversations WHERE username LIKE ?", USER_PREFIX + "%");
            execUpdate(con, "DELETE FROM books WHERE barcode LIKE ?", BOOK_PREFIX + "%");
            execUpdate(con, "DELETE FROM users WHERE username LIKE ?", USER_PREFIX + "%");
        } catch (Exception ignored) {
            // Không che khuất lỗi assertion nếu có
        }
    }

    @Test
    @DisplayName("saveExchange tạo hội thoại mới, thêm vào hội thoại cũ và cập nhật updated_at")
    void testSaveExchangeNewAndExistingUpdatesTimestamp() throws Exception {
        ChatExchangeResult first = historyService.saveExchange(
                null, userA, "Gợi ý sách Java", "Gợi ý sách Java", "Bạn nên đọc Clean Code.",
                Collections.emptyList());
        assertTrue(first.getConversationId() > 0);
        assertEquals(1, historyService.countConversations(userA));
        assertEquals(2, historyService.countMessages(first.getConversationId()));

        // Đẩy updated_at lùi lại 10 phút để kiểm chứng saveExchange cập nhật tường minh updated_at
        try (Connection con = DBUtil.getConnection()) {
            execUpdate(con,
                    "UPDATE chat_conversations SET updated_at = DATE_SUB(NOW(), INTERVAL 10 MINUTE) WHERE id = ?",
                    first.getConversationId());
        }
        Timestamp beforeUpdate = historyService.findConversationOwnedBy(first.getConversationId(), userA)
                .orElseThrow().getUpdatedAt();

        ChatExchangeResult second = historyService.saveExchange(
                first.getConversationId(), userA, null, "Còn sách Python?", "Có Fluent Python.",
                Collections.emptyList());
        assertEquals(first.getConversationId(), second.getConversationId());
        assertEquals(4, historyService.countMessages(first.getConversationId()));

        Timestamp afterUpdate = historyService.findConversationOwnedBy(first.getConversationId(), userA)
                .orElseThrow().getUpdatedAt();
        assertNotNull(beforeUpdate);
        assertNotNull(afterUpdate);
        assertTrue(afterUpdate.after(beforeUpdate), "chat_conversations.updated_at phải được cập nhật khi thêm tin nhắn");

        List<AdvisorTurn> recent = historyService.getRecentTurns(first.getConversationId(), 2);
        assertEquals(2, recent.size());
        assertEquals("user", recent.get(0).getRole());
        assertEquals("Còn sách Python?", recent.get(0).getContent());
        assertEquals("assistant", recent.get(1).getRole());
        assertEquals("Có Fluent Python.", recent.get(1).getContent());
    }

    @Test
    @DisplayName("Chống IDOR: userB không thể xem, tải tin nhắn, ghi thêm hay xóa hội thoại của userA")
    void testIdorProtection() throws Exception {
        ChatExchangeResult saved = historyService.saveExchange(
                null, userA, "Hội thoại riêng của A", "Xin chào", "Chào bạn!", Collections.emptyList());
        long convId = saved.getConversationId();

        assertEquals(Optional.empty(), historyService.findConversationOwnedBy(convId, userB));
        assertTrue(historyService.getMessages(convId, userB, 40).isEmpty());
        assertFalse(historyService.deleteConversation(convId, userB));

        StoreException ex = assertThrows(StoreException.class, () ->
                historyService.saveExchange(convId, userB, null, "Đột nhập", "Trả lời", Collections.emptyList()));
        assertEquals(404, ex.getStatusCode());

        // Hội thoại của A vẫn nguyên vẹn
        assertTrue(historyService.findConversationOwnedBy(convId, userA).isPresent());
        assertEquals(2, historyService.countMessages(convId));
    }

    @Test
    @DisplayName("Giới hạn tối đa 20 hội thoại mỗi người dùng")
    void testConversationLimit20() throws Exception {
        for (int i = 1; i <= ChatHistoryService.MAX_CONVERSATIONS_PER_USER; i++) {
            historyService.createConversation(userA, "Hội thoại " + i);
        }
        assertEquals(20, historyService.countConversations(userA));

        StoreException ex = assertThrows(StoreException.class, () ->
                historyService.saveExchange(null, userA, "Hội thoại 21", "Xin chào", "Chào", Collections.emptyList()));
        assertEquals(400, ex.getStatusCode());
        assertEquals(ChatHistoryService.ERR_CONVERSATION_LIMIT, ex.getErrorCode());
    }

    @Test
    @DisplayName("Giới hạn tối đa 40 tin nhắn mỗi hội thoại")
    void testMessageLimit40() throws Exception {
        ChatConversation conv = historyService.createConversation(userA, "Hội thoại dài");
        for (int i = 1; i <= 20; i++) {
            historyService.saveExchange(conv.getId(), userA, null, "Q" + i, "A" + i, Collections.emptyList());
        }
        assertEquals(40, historyService.countMessages(conv.getId()));

        StoreException ex = assertThrows(StoreException.class, () ->
                historyService.saveExchange(conv.getId(), userA, null, "Q21", "A21", Collections.emptyList()));
        assertEquals(400, ex.getStatusCode());
        assertEquals(ChatHistoryService.ERR_MESSAGE_LIMIT, ex.getErrorCode());
    }

    @Test
    @DisplayName("ROLLBACK giao dịch khi lỗi giữa chừng trong saveExchange (không để lại hội thoại hay tin nhắn mồ côi)")
    void testSaveExchangeRollbackOnMidTransactionError() throws Exception {
        // assistantText = null vi phạm NOT NULL của chat_messages.content sau khi đã chèn conversation + tin USER
        assertThrows(StoreException.class, () ->
                historyService.saveExchange(null, userA, "Sẽ rollback", "Tin nhắn user", null, Collections.emptyList()));

        assertEquals(0, historyService.countConversations(userA),
                "Giao dịch lỗi phải ROLLBACK hoàn toàn, không để lại hội thoại rỗng");
    }

    @Test
    @DisplayName("Xóa hội thoại xóa luôn toàn bộ tin nhắn theo ON DELETE CASCADE")
    void testDeleteConversationCascadesMessages() throws Exception {
        ChatExchangeResult saved = historyService.saveExchange(
                null, userA, "Sắp xóa", "Câu hỏi", "Trả lời", Collections.emptyList());
        long convId = saved.getConversationId();
        assertEquals(2, historyService.countMessages(convId));

        assertTrue(historyService.deleteConversation(convId, userA));
        assertTrue(historyService.findConversationOwnedBy(convId, userA).isEmpty());
        assertEquals(0, historyService.countMessages(convId));
    }

    @Test
    @DisplayName("Dựng lại BookCard theo dữ liệu hiện tại trong bảng books và bỏ qua sách đã hết hàng")
    void testGetMessagesHydratesLiveBooksAndSkipsOutOfStock() throws Exception {
        String bcAvailable = BOOK_PREFIX + "LIVE-01";
        String bcOutOfStock = BOOK_PREFIX + "OOS-02";
        insertTestBook(bcAvailable, "Sách Còn Hàng", "Tác giả A", 120000, 5, "ACTIVE");
        insertTestBook(bcOutOfStock, "Sách Sắp Hết", "Tác giả B", 90000, 1, "ACTIVE");

        ChatExchangeResult saved = historyService.saveExchange(
                null, userA, "Tư vấn sách", "Tìm sách", "Gợi ý 2 cuốn.",
                Arrays.asList(bcAvailable, bcOutOfStock));

        // Cập nhật giá sách 1 và cho sách 2 hết hàng (quantity = 0)
        try (Connection con = DBUtil.getConnection()) {
            execUpdate(con, "UPDATE books SET price = 135000 WHERE barcode = ?", bcAvailable);
            execUpdate(con, "UPDATE books SET quantity = 0 WHERE barcode = ?", bcOutOfStock);
        }

        List<ChatMessage> messages = historyService.getMessages(saved.getConversationId(), userA, 40);
        assertEquals(2, messages.size());
        ChatMessage assistantMsg = messages.get(1);
        assertEquals(ChatMessage.ROLE_ASSISTANT, assistantMsg.getRole());
        assertEquals(1, assistantMsg.getBooks().size(), "Sách đã hết hàng phải bị bỏ qua không báo lỗi");
        assertEquals(bcAvailable, assistantMsg.getBooks().get(0).getBarcode());
        assertEquals(135000.0, assistantMsg.getBooks().get(0).getPrice(), "Giá thẻ sách phải lấy theo giá hiện tại trong DB");
    }

    @Test
    @DisplayName("purgeOlderThan xóa hội thoại cũ quá hạn và giữ lại hội thoại mới")
    void testPurgeOlderThan() throws Exception {
        ChatConversation oldConv = historyService.createConversation(userA, "Hội thoại rất cũ");
        ChatConversation newConv = historyService.createConversation(userA, "Hội thoại mới");

        try (Connection con = DBUtil.getConnection()) {
            execUpdate(con,
                    "UPDATE chat_conversations SET updated_at = DATE_SUB(NOW(), INTERVAL 120 DAY) WHERE id = ?",
                    oldConv.getId());
        }

        int purged = historyService.purgeOlderThan(90);
        assertTrue(purged >= 1);
        assertTrue(historyService.findConversationOwnedBy(oldConv.getId(), userA).isEmpty());
        assertTrue(historyService.findConversationOwnedBy(newConv.getId(), userA).isPresent());
    }

    private void insertTestUser(String username) throws Exception {
        String sql = "INSERT INTO users (username, password, firstname, lastname, address, phone, mailid, usertype) "
                + "VALUES (?, 'test_pass', 'Test', 'User', 'Addr', '0900000000', ?, 2)";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, username);
            ps.setString(2, username + "@test.local");
            ps.executeUpdate();
        }
    }

    private void insertTestBook(String barcode, String name, String author, int price, int quantity, String status)
            throws Exception {
        String sql = "INSERT INTO books (barcode, name, author, price, quantity, publisher, image_url, description, category_id, status) "
                + "VALUES (?, ?, ?, ?, ?, 'NXB Test', NULL, 'Mô tả test', NULL, ?)";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, barcode);
            ps.setString(2, name);
            ps.setString(3, author);
            ps.setInt(4, price);
            ps.setInt(5, quantity);
            ps.setString(6, status);
            ps.executeUpdate();
        }
    }

    private void execUpdate(Connection con, String sql, Object... params) throws Exception {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            ps.executeUpdate();
        }
    }
}
