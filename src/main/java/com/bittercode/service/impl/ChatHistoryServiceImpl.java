package com.bittercode.service.impl;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import com.bittercode.model.AdvisorTurn;
import com.bittercode.model.AiMessage;
import com.bittercode.model.BookCard;
import com.bittercode.model.ChatConversation;
import com.bittercode.model.ChatExchangeResult;
import com.bittercode.model.ChatMessage;
import com.bittercode.model.StoreException;
import com.bittercode.service.ChatHistoryService;
import com.bittercode.util.DBUtil;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Triển khai JDBC thuần cho ChatHistoryService trên 2 bảng chat_conversations và chat_messages.
 * Không ghi log nội dung tin nhắn của người dùng/AI.
 */
public class ChatHistoryServiceImpl implements ChatHistoryService {

    private static final Logger LOGGER = Logger.getLogger(ChatHistoryServiceImpl.class.getName());
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<List<String>>() {
    };

    public static final String DEFAULT_CONVERSATION_TITLE = "Cuộc trò chuyện mới";

    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}]+");
    private static final Pattern MULTI_WHITESPACE = Pattern.compile("\\s+");

    // Điều kiện hiển thị/được bán khớp BookServiceImpl.searchBooksForAssistant
    private static final String VISIBLE_BOOK_WHERE =
            "quantity > 0 AND (status IS NULL OR UPPER(status) = 'ACTIVE')";

    private static final String SQL_INSERT_CONVERSATION =
            "INSERT INTO chat_conversations (username, title) VALUES (?, ?)";

    private static final String SQL_SELECT_CONVERSATION_BY_ID_AND_USER =
            "SELECT id, username, title, created_at, updated_at "
            + "FROM chat_conversations WHERE id = ? AND username = ?";

    private static final String SQL_SELECT_CONVERSATION_FOR_UPDATE =
            "SELECT id, title FROM chat_conversations WHERE id = ? AND username = ? FOR UPDATE";

    private static final String SQL_LIST_CONVERSATIONS =
            "SELECT id, username, title, created_at, updated_at "
            + "FROM chat_conversations WHERE username = ? "
            + "ORDER BY updated_at DESC, id DESC LIMIT ?";

    private static final String SQL_COUNT_CONVERSATIONS =
            "SELECT COUNT(*) FROM chat_conversations WHERE username = ?";

    private static final String SQL_COUNT_MESSAGES =
            "SELECT COUNT(*) FROM chat_messages WHERE conversation_id = ?";

    private static final String SQL_SELECT_MESSAGES_OWNED =
            "SELECT m.id, m.conversation_id, m.role, m.content, m.recommended_barcodes, m.created_at "
            + "FROM chat_messages m "
            + "JOIN chat_conversations c ON c.id = m.conversation_id "
            + "WHERE m.conversation_id = ? AND c.username = ? "
            + "ORDER BY m.created_at ASC, m.id ASC LIMIT ?";

    private static final String SQL_SELECT_RECENT_TURNS =
            "SELECT role, content FROM chat_messages "
            + "WHERE conversation_id = ? "
            + "ORDER BY created_at DESC, id DESC LIMIT ?";

    private static final String SQL_INSERT_MESSAGE =
            "INSERT INTO chat_messages (conversation_id, role, content, recommended_barcodes) "
            + "VALUES (?, ?, ?, ?)";

    private static final String SQL_TOUCH_CONVERSATION_UPDATED_AT =
            "UPDATE chat_conversations SET updated_at = CURRENT_TIMESTAMP WHERE id = ? AND username = ?";

    private static final String SQL_DELETE_CONVERSATION =
            "DELETE FROM chat_conversations WHERE id = ? AND username = ?";

    private static final String SQL_PURGE_OLDER_THAN =
            "DELETE FROM chat_conversations WHERE updated_at < DATE_SUB(NOW(), INTERVAL ? DAY)";

    @Override
    public ChatConversation createConversation(String username, String title) throws StoreException {
        String cleanUser = requireUsername(username);
        String cleanTitle = buildTitleFromMessage(title);

        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                int existingCount = countConversationsInConnection(con, cleanUser);
                if (existingCount >= MAX_CONVERSATIONS_PER_USER) {
                    rollbackQuietly(con);
                    throw new StoreException(400, ERR_CONVERSATION_LIMIT,
                            "Bạn đã đạt tối đa " + MAX_CONVERSATIONS_PER_USER
                                    + " cuộc trò chuyện. Vui lòng xóa bớt hội thoại cũ trước khi tạo cuộc trò chuyện mới.");
                }

                long newId = insertConversationInConnection(con, cleanUser, cleanTitle);
                ChatConversation created = findConversationInConnection(con, newId, cleanUser)
                        .orElseGet(() -> new ChatConversation(newId, cleanUser, cleanTitle, null, null));
                con.commit();
                return created;
            } catch (StoreException e) {
                rollbackQuietly(con);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "[ChatHistoryService] Failed to create conversation", e);
                throw new StoreException(500, "DB_ERROR", "Không thể tạo cuộc trò chuyện mới lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[ChatHistoryService] Connection error in createConversation", e);
            throw new StoreException(500, "DB_ERROR", "Không thể tạo cuộc trò chuyện mới lúc này.");
        }
    }

    @Override
    public Optional<ChatConversation> findConversationOwnedBy(long conversationId, String username) throws StoreException {
        if (conversationId <= 0 || username == null || username.trim().isEmpty()) {
            return Optional.empty();
        }
        String cleanUser = username.trim();
        try (Connection con = DBUtil.getConnection()) {
            return findConversationInConnection(con, conversationId, cleanUser);
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[ChatHistoryService] Error finding conversation id=" + conversationId, e);
            throw new StoreException(500, "DB_ERROR", "Không thể tải thông tin cuộc trò chuyện.");
        }
    }

    @Override
    public List<ChatConversation> listConversations(String username, int limit) throws StoreException {
        String cleanUser = requireUsername(username);
        int safeLimit = limit > 0 ? Math.min(limit, MAX_CONVERSATIONS_PER_USER) : MAX_CONVERSATIONS_PER_USER;
        List<ChatConversation> list = new ArrayList<>();
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(SQL_LIST_CONVERSATIONS)) {
            ps.setString(1, cleanUser);
            ps.setInt(2, safeLimit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapConversation(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[ChatHistoryService] Error listing conversations", e);
            throw new StoreException(500, "DB_ERROR", "Không thể tải danh sách cuộc trò chuyện.");
        }
        return list;
    }

    @Override
    public List<ChatMessage> getMessages(long conversationId, String username, int limit) throws StoreException {
        if (conversationId <= 0 || username == null || username.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String cleanUser = username.trim();
        int safeLimit = limit > 0 ? limit : MAX_MESSAGES_PER_CONVERSATION;
        List<ChatMessage> messages = new ArrayList<>();
        Set<String> allBarcodes = new LinkedHashSet<>();

        try (Connection con = DBUtil.getConnection()) {
            try (PreparedStatement ps = con.prepareStatement(SQL_SELECT_MESSAGES_OWNED)) {
                ps.setLong(1, conversationId);
                ps.setString(2, cleanUser);
                ps.setInt(3, safeLimit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        ChatMessage msg = new ChatMessage();
                        msg.setId(rs.getLong("id"));
                        msg.setConversationId(rs.getLong("conversation_id"));
                        msg.setRole(rs.getString("role"));
                        msg.setContent(rs.getString("content"));
                        msg.setCreatedAt(rs.getTimestamp("created_at"));
                        List<String> barcodes = deserializeBarcodesJson(rs.getString("recommended_barcodes"));
                        msg.setRecommendedBarcodes(barcodes);
                        allBarcodes.addAll(barcodes);
                        messages.add(msg);
                    }
                }
            }

            if (!allBarcodes.isEmpty()) {
                Map<String, BookCard> liveBookCards = loadVisibleBookCards(con, allBarcodes);
                for (ChatMessage msg : messages) {
                    if (!msg.getRecommendedBarcodes().isEmpty()) {
                        List<BookCard> cards = new ArrayList<>();
                        for (String barcode : msg.getRecommendedBarcodes()) {
                            BookCard card = liveBookCards.get(barcode);
                            if (card != null) {
                                cards.add(card);
                            }
                        }
                        msg.setBooks(cards);
                    }
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[ChatHistoryService] Error loading messages for conversationId=" + conversationId, e);
            throw new StoreException(500, "DB_ERROR", "Không thể tải nội dung cuộc trò chuyện.");
        }
        return messages;
    }

    @Override
    public List<AdvisorTurn> getRecentTurns(long conversationId, int n) throws StoreException {
        if (conversationId <= 0 || n <= 0) {
            return Collections.emptyList();
        }
        List<AdvisorTurn> turns = new ArrayList<>();
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(SQL_SELECT_RECENT_TURNS)) {
            ps.setLong(1, conversationId);
            ps.setInt(2, n);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String dbRole = rs.getString("role");
                    String content = rs.getString("content");
                    String turnRole = ChatMessage.ROLE_ASSISTANT.equalsIgnoreCase(dbRole)
                            ? AiMessage.ROLE_ASSISTANT
                            : AiMessage.ROLE_USER;
                    turns.add(new AdvisorTurn(turnRole, content));
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[ChatHistoryService] Error loading recent turns for conversationId=" + conversationId, e);
            throw new StoreException(500, "DB_ERROR", "Không thể tải ngữ cảnh cuộc trò chuyện.");
        }
        Collections.reverse(turns);
        return turns;
    }

    @Override
    public int countConversations(String username) throws StoreException {
        String cleanUser = requireUsername(username);
        try (Connection con = DBUtil.getConnection()) {
            return countConversationsInConnection(con, cleanUser);
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[ChatHistoryService] Error counting conversations", e);
            throw new StoreException(500, "DB_ERROR", "Không thể kiểm tra số cuộc trò chuyện.");
        }
    }

    @Override
    public int countMessages(long conversationId) throws StoreException {
        if (conversationId <= 0) {
            return 0;
        }
        try (Connection con = DBUtil.getConnection()) {
            return countMessagesInConnection(con, conversationId);
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[ChatHistoryService] Error counting messages for conversationId=" + conversationId, e);
            throw new StoreException(500, "DB_ERROR", "Không thể kiểm tra số tin nhắn trong cuộc trò chuyện.");
        }
    }

    @Override
    public boolean deleteConversation(long conversationId, String username) throws StoreException {
        if (conversationId <= 0 || username == null || username.trim().isEmpty()) {
            return false;
        }
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(SQL_DELETE_CONVERSATION)) {
            ps.setLong(1, conversationId);
            ps.setString(2, username.trim());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[ChatHistoryService] Error deleting conversationId=" + conversationId, e);
            throw new StoreException(500, "DB_ERROR", "Không thể xóa cuộc trò chuyện lúc này.");
        }
    }

    @Override
    public int purgeOlderThan(int days) throws StoreException {
        int safeDays = Math.max(1, days);
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(SQL_PURGE_OLDER_THAN)) {
            ps.setInt(1, safeDays);
            return ps.executeUpdate();
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[ChatHistoryService] Error purging old conversations (days=" + safeDays + ")", e);
            throw new StoreException(500, "DB_ERROR", "Không thể dọn dẹp lịch sử hội thoại cũ.");
        }
    }

    @Override
    public ChatExchangeResult saveExchange(Long conversationIdOrNull, String username, String titleIfNew,
                                           String userText, String assistantText,
                                           List<String> recommendedBarcodes) throws StoreException {
        String cleanUser = requireUsername(username);
        String serializedBarcodes = serializeBarcodesJson(recommendedBarcodes);

        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                long conversationId;
                String title;

                if (conversationIdOrNull == null) {
                    int convCount = countConversationsInConnection(con, cleanUser);
                    if (convCount >= MAX_CONVERSATIONS_PER_USER) {
                        rollbackQuietly(con);
                        throw new StoreException(400, ERR_CONVERSATION_LIMIT,
                                "Bạn đã đạt tối đa " + MAX_CONVERSATIONS_PER_USER
                                        + " cuộc trò chuyện. Vui lòng xóa bớt hội thoại cũ trước khi tạo cuộc trò chuyện mới.");
                    }
                    title = buildTitleFromMessage(titleIfNew != null ? titleIfNew : userText);
                    conversationId = insertConversationInConnection(con, cleanUser, title);
                } else {
                    if (conversationIdOrNull <= 0) {
                        rollbackQuietly(con);
                        throw new StoreException(404, ERR_CONVERSATION_NOT_FOUND, "Không tìm thấy cuộc trò chuyện.");
                    }
                    title = lockOwnedConversationTitle(con, conversationIdOrNull, cleanUser);
                    if (title == null) {
                        rollbackQuietly(con);
                        throw new StoreException(404, ERR_CONVERSATION_NOT_FOUND, "Không tìm thấy cuộc trò chuyện.");
                    }
                    int msgCount = countMessagesInConnection(con, conversationIdOrNull);
                    if (msgCount + 2 > MAX_MESSAGES_PER_CONVERSATION) {
                        rollbackQuietly(con);
                        throw new StoreException(400, ERR_MESSAGE_LIMIT,
                                "Cuộc trò chuyện này đã đạt tối đa " + MAX_MESSAGES_PER_CONVERSATION
                                        + " tin nhắn. Vui lòng tạo cuộc trò chuyện mới để tiếp tục.");
                    }
                    conversationId = conversationIdOrNull;
                }

                long userMsgId = insertMessageInConnection(con, conversationId, ChatMessage.ROLE_USER, userText, null);
                long assistantMsgId = insertMessageInConnection(
                        con, conversationId, ChatMessage.ROLE_ASSISTANT, assistantText, serializedBarcodes);

                try (PreparedStatement psTouch = con.prepareStatement(SQL_TOUCH_CONVERSATION_UPDATED_AT)) {
                    psTouch.setLong(1, conversationId);
                    psTouch.setString(2, cleanUser);
                    psTouch.executeUpdate();
                }

                con.commit();
                return new ChatExchangeResult(conversationId, userMsgId, assistantMsgId, title);
            } catch (StoreException e) {
                rollbackQuietly(con);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "[ChatHistoryService] Failed to save exchange, rolled back", e);
                throw new StoreException(500, "DB_ERROR", "Không thể lưu lịch sử cuộc trò chuyện lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[ChatHistoryService] Connection error in saveExchange", e);
            throw new StoreException(500, "DB_ERROR", "Không thể lưu lịch sử cuộc trò chuyện lúc này.");
        }
    }

    /**
     * Tạo tiêu đề hội thoại mới từ tin nhắn đầu tiên: loại ký tự điều khiển, cắt tối đa 60 ký tự.
     */
    public static String buildTitleFromMessage(String firstMessage) {
        if (firstMessage == null) {
            return DEFAULT_CONVERSATION_TITLE;
        }
        String cleaned = CONTROL_CHARS.matcher(firstMessage).replaceAll(" ");
        cleaned = MULTI_WHITESPACE.matcher(cleaned).replaceAll(" ").trim();
        if (cleaned.isEmpty()) {
            return DEFAULT_CONVERSATION_TITLE;
        }
        if (cleaned.length() <= MAX_TITLE_LENGTH) {
            return cleaned;
        }
        return cleaned.substring(0, MAX_TITLE_LENGTH - 3).trim() + "...";
    }

    /**
     * Chuyển danh sách barcode thành mảng JSON (Jackson) vừa gọn trong VARCHAR(1000).
     * Nếu dài quá 1000 ký tự thì bỏ bớt phần tử cuối. Trả null nếu danh sách rỗng.
     */
    public static String serializeBarcodesJson(List<String> barcodes) {
        if (barcodes == null || barcodes.isEmpty()) {
            return null;
        }
        List<String> unique = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String bc : barcodes) {
            if (bc != null) {
                String trimmed = bc.trim();
                if (!trimmed.isEmpty() && seen.add(trimmed)) {
                    unique.add(trimmed);
                }
            }
        }
        if (unique.isEmpty()) {
            return null;
        }
        while (!unique.isEmpty()) {
            try {
                String json = MAPPER.writeValueAsString(unique);
                if (json.length() <= MAX_BARCODES_COLUMN_LENGTH) {
                    return json;
                }
                unique.remove(unique.size() - 1);
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    /**
     * Đọc mảng JSON barcode từ cột recommended_barcodes. Nếu chuỗi lỗi hoặc rỗng thì trả danh sách rỗng.
     */
    public static List<String> deserializeBarcodesJson(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            List<String> parsed = MAPPER.readValue(json, STRING_LIST_TYPE);
            if (parsed == null || parsed.isEmpty()) {
                return Collections.emptyList();
            }
            List<String> clean = new ArrayList<>(parsed.size());
            Set<String> seen = new LinkedHashSet<>();
            for (String item : parsed) {
                if (item != null) {
                    String trimmed = item.trim();
                    if (!trimmed.isEmpty() && seen.add(trimmed)) {
                        clean.add(trimmed);
                    }
                }
            }
            return clean;
        } catch (Exception e) {
            // Dữ liệu cũ hoặc chuỗi JSON lỗi -> coi như rỗng, không báo lỗi
            return Collections.emptyList();
        }
    }

    private Optional<ChatConversation> findConversationInConnection(Connection con, long id, String username)
            throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_SELECT_CONVERSATION_BY_ID_AND_USER)) {
            ps.setLong(1, id);
            ps.setString(2, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapConversation(rs));
                }
            }
        }
        return Optional.empty();
    }

    private String lockOwnedConversationTitle(Connection con, long id, String username) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_SELECT_CONVERSATION_FOR_UPDATE)) {
            ps.setLong(1, id);
            ps.setString(2, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("title");
                }
            }
        }
        return null;
    }

    private long insertConversationInConnection(Connection con, String username, String title) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_INSERT_CONVERSATION, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, username);
            ps.setString(2, title);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
        }
        throw new SQLException("Failed to retrieve generated conversation id");
    }

    private long insertMessageInConnection(Connection con, long conversationId, String role,
                                           String content, String barcodesJson) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_INSERT_MESSAGE, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, conversationId);
            ps.setString(2, role);
            if (content == null) {
                ps.setNull(3, Types.LONGVARCHAR);
            } else {
                ps.setString(3, content);
            }
            if (barcodesJson == null) {
                ps.setNull(4, Types.VARCHAR);
            } else {
                ps.setString(4, barcodesJson);
            }
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
        }
        throw new SQLException("Failed to retrieve generated message id");
    }

    private int countConversationsInConnection(Connection con, String username) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_COUNT_CONVERSATIONS)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private int countMessagesInConnection(Connection con, long conversationId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_COUNT_MESSAGES)) {
            ps.setLong(1, conversationId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /**
     * Dựng lại BookCard theo dữ liệu HIỆN TẠI của bảng books; sách hết hàng / ngừng bán / đã xóa sẽ bị bỏ qua.
     */
    private Map<String, BookCard> loadVisibleBookCards(Connection con, Set<String> barcodes) throws SQLException {
        if (barcodes == null || barcodes.isEmpty()) {
            return Collections.emptyMap();
        }
        List<String> barcodeList = new ArrayList<>(barcodes);
        String placeholders = String.join(",", Collections.nCopies(barcodeList.size(), "?"));
        String sql = "SELECT barcode, name, author, price, image_url FROM books "
                + "WHERE barcode IN (" + placeholders + ") AND " + VISIBLE_BOOK_WHERE;

        Map<String, BookCard> map = new HashMap<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < barcodeList.size(); i++) {
                ps.setString(i + 1, barcodeList.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String barcode = rs.getString("barcode");
                    String name = rs.getString("name");
                    String author = rs.getString("author");
                    double price = rs.getDouble("price");
                    String imageUrl = "";
                    try {
                        String rawImg = rs.getString("image_url");
                        imageUrl = rawImg != null ? rawImg.trim() : "";
                    } catch (SQLException ignored) {
                    }
                    String detailUrl = BookAdvisorServiceImpl.buildBookDetailUrl(barcode);
                    map.put(barcode, new BookCard(barcode, name, author, price, imageUrl, detailUrl));
                }
            }
        }
        return map;
    }

    private static ChatConversation mapConversation(ResultSet rs) throws SQLException {
        return new ChatConversation(
                rs.getLong("id"),
                rs.getString("username"),
                rs.getString("title"),
                rs.getTimestamp("created_at"),
                rs.getTimestamp("updated_at"));
    }

    private static String requireUsername(String username) throws StoreException {
        if (username == null || username.trim().isEmpty()) {
            throw new StoreException(403, "ACCESS_DENIED", "Vui lòng đăng nhập để tiếp tục.");
        }
        return username.trim();
    }

    private static void rollbackQuietly(Connection con) {
        if (con != null) {
            try {
                con.rollback();
            } catch (SQLException ignored) {
            }
        }
    }

    private static void restoreAutoCommitQuietly(Connection con, boolean originalAutoCommit) {
        if (con != null) {
            try {
                con.setAutoCommit(originalAutoCommit);
            } catch (SQLException ignored) {
            }
        }
    }
}
