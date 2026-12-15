package com.bittercode.service.impl;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import com.bittercode.constant.ResponseCode;
import com.bittercode.constant.db.BooksDBConstants;
import com.bittercode.model.Book;
import com.bittercode.model.StoreException;
import com.bittercode.service.BookService;
import com.bittercode.util.DBUtil;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import com.bittercode.model.AssistantBookSearchResult;
import com.bittercode.model.AssistantBookSummary;
import java.util.logging.Level;
import java.util.logging.Logger;
public class BookServiceImpl implements BookService {
    private static final Logger LOGGER = Logger.getLogger(BookServiceImpl.class.getName());


    private static final String getAllBooksQuery = "SELECT * FROM " + BooksDBConstants.TABLE_BOOK;
    private static final String getBookByIdQuery = "SELECT * FROM " + BooksDBConstants.TABLE_BOOK
            + " WHERE " + BooksDBConstants.COLUMN_BARCODE + " = ?";

    private static final String deleteBookByIdQuery = "DELETE FROM " + BooksDBConstants.TABLE_BOOK + "  WHERE "
            + BooksDBConstants.COLUMN_BARCODE + "=?";

    private static final String addBookQuery = "INSERT INTO " + BooksDBConstants.TABLE_BOOK
            + " (barcode, name, author, price, quantity, publisher, image_url, description, category_id, status)"
            + " VALUES(?,?,?,?,?,?,?,?,?,?)";

    private static final String updateBookQtyByIdQuery = "UPDATE " + BooksDBConstants.TABLE_BOOK + " SET "
            + BooksDBConstants.COLUMN_QUANTITY + "=? WHERE " + BooksDBConstants.COLUMN_BARCODE
            + "=?";

    private static final String updateBookByIdQuery = "UPDATE " + BooksDBConstants.TABLE_BOOK + " SET "
            + BooksDBConstants.COLUMN_NAME + "=? , "
            + BooksDBConstants.COLUMN_AUTHOR + "=?, "
            + BooksDBConstants.COLUMN_PRICE + "=?, "
            + BooksDBConstants.COLUMN_QUANTITY + "=?, "
            + BooksDBConstants.COLUMN_PUBLISHER + "=?, "
            + BooksDBConstants.COLUMN_IMAGE_URL + "=?, "
            + BooksDBConstants.COLUMN_DESCRIPTION + "=?, "
            + BooksDBConstants.COLUMN_CATEGORY_ID + "=?, "
            + BooksDBConstants.COLUMN_STATUS + "=? "
            + "  WHERE " + BooksDBConstants.COLUMN_BARCODE
            + "=?";

    /**
     * Tiện ích: đọc tất cả cột của 1 ResultSet row thành đối tượng Book,
     * bao gồm cả các cột mới (publisher, image_url, description, category_id,
     * status).
     * Sử dụng tên cột thay vì chỉ số để tương thích khi schema thay đổi.
     */
    private Book mapRow(ResultSet rs) throws SQLException {
        Book book = new Book(
                rs.getString(BooksDBConstants.COLUMN_BARCODE),
                rs.getString(BooksDBConstants.COLUMN_NAME),
                rs.getString(BooksDBConstants.COLUMN_AUTHOR),
                rs.getDouble(BooksDBConstants.COLUMN_PRICE),
                rs.getInt(BooksDBConstants.COLUMN_QUANTITY));
        // Đọc các cột mở rộng — bỏ qua nếu cột chưa tồn tại
        try {
            book.setPublisher(rs.getString(BooksDBConstants.COLUMN_PUBLISHER));
        } catch (SQLException ignored) {
        }
        try {
            book.setImageUrl(rs.getString(BooksDBConstants.COLUMN_IMAGE_URL));
        } catch (SQLException ignored) {
        }
        try {
            book.setDescription(rs.getString(BooksDBConstants.COLUMN_DESCRIPTION));
        } catch (SQLException ignored) {
        }
        try {
            book.setCategoryId(rs.getInt(BooksDBConstants.COLUMN_CATEGORY_ID));
        } catch (SQLException ignored) {
        }
        try {
            book.setStatus(rs.getString(BooksDBConstants.COLUMN_STATUS));
        } catch (SQLException ignored) {
        }
        return book;
    }

    @Override
    public Book getBookById(String bookId) throws StoreException {
        Book book = null;
        try (Connection con = DBUtil.getConnection();
                PreparedStatement ps = con.prepareStatement(getBookByIdQuery)) {
            ps.setString(1, bookId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    book = mapRow(rs);
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
        return book;
    }

    @Override
    public List<Book> getAllBooks() throws StoreException {
        List<Book> books = new ArrayList<Book>();
        try (Connection con = DBUtil.getConnection();
                PreparedStatement ps = con.prepareStatement(getAllBooksQuery);
                ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                books.add(mapRow(rs));
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
        return books;
    }

    @Override
    public List<Book> getBooksPage(int page, int pageSize) throws StoreException {
        List<Book> books = new ArrayList<Book>();
        int safePage = Math.max(1, page);
        int safePageSize = Math.max(1, pageSize);
        String query = getAllBooksQuery + " ORDER BY " + BooksDBConstants.COLUMN_NAME + " ASC LIMIT ? OFFSET ?";

        try (Connection con = DBUtil.getConnection();
                PreparedStatement ps = con.prepareStatement(query)) {
            ps.setInt(1, safePageSize);
            ps.setInt(2, (safePage - 1) * safePageSize);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    books.add(mapRow(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
        return books;
    }

    @Override
    public int getBookCount() throws StoreException {
        String query = "SELECT COUNT(*) FROM " + BooksDBConstants.TABLE_BOOK;
        try (Connection con = DBUtil.getConnection();
                PreparedStatement ps = con.prepareStatement(query);
                ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            return 0;
        }
    }

    @Override
    public List<Book> getBooksByCategory(String category, int page, int pageSize) throws StoreException {
        String normalized = normalizeCategory(category);
        if ("ALL".equals(normalized))
            return getBooksPage(page, pageSize);

        String query;
        if ("BESTSELLER".equals(normalized)) {
            query = "SELECT b.* FROM books b "
                    + "JOIN order_details od ON od.book_barcode = b.barcode "
                    + "JOIN orders o ON o.order_id = od.order_id AND o.status = 'COMPLETED' "
                    + "GROUP BY b.barcode "
                    + "ORDER BY SUM(od.quantity) DESC, MAX(o.order_date) DESC LIMIT ? OFFSET ?";
        } else if ("NEW".equals(normalized)) {
            query = "SELECT * FROM books ORDER BY created_at DESC, barcode DESC LIMIT ? OFFSET ?";
        } else {
            query = "SELECT * FROM books WHERE quantity > 0 ORDER BY quantity DESC, created_at DESC LIMIT ? OFFSET ?";
        }
        return executeBookPageQuery(query, page, pageSize);
    }

    @Override
    public int getBookCountByCategory(String category) throws StoreException {
        String normalized = normalizeCategory(category);
        if ("ALL".equals(normalized))
            return getBookCount();
        String query;
        if ("BESTSELLER".equals(normalized)) {
            query = "SELECT COUNT(DISTINCT b.barcode) FROM books b JOIN order_details od ON od.book_barcode = b.barcode "
                    + "JOIN orders o ON o.order_id = od.order_id AND o.status = 'COMPLETED'";
        } else if ("NEW".equals(normalized)) {
            query = "SELECT COUNT(*) FROM books";
        } else {
            query = "SELECT COUNT(*) FROM books WHERE quantity > 0";
        }
        try (Connection con = DBUtil.getConnection();
                PreparedStatement ps = con.prepareStatement(query);
                ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            return 0;
        }
    }

    private List<Book> executeBookPageQuery(String query, int page, int pageSize) throws StoreException {
        List<Book> books = new ArrayList<>();
        try (Connection con = DBUtil.getConnection();
                PreparedStatement ps = con.prepareStatement(query)) {
            ps.setInt(1, Math.max(1, pageSize));
            ps.setInt(2, (Math.max(1, page) - 1) * Math.max(1, pageSize));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next())
                    books.add(mapRow(rs));
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
        return books;
    }

    private String normalizeCategory(String category) {
        if ("BESTSELLER".equalsIgnoreCase(category) || "FEATURED".equalsIgnoreCase(category)
                || "NEW".equalsIgnoreCase(category))
            return category.trim().toUpperCase();
        return "ALL";
    }

    @Override
    public String deleteBookById(String bookId) throws StoreException {
        String response = ResponseCode.FAILURE.name();
        try (Connection con = DBUtil.getConnection();
                PreparedStatement ps = con.prepareStatement(deleteBookByIdQuery)) {
            ps.setString(1, bookId);
            int k = ps.executeUpdate();
            if (k == 1) {
                response = ResponseCode.SUCCESS.name();
            }
        } catch (Exception e) {
            response += " : " + e.getMessage();
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
        return response;
    }

    @Override
    public String addBook(Book book) throws StoreException {
        String responseCode = ResponseCode.FAILURE.name();
        try (Connection con = DBUtil.getConnection();
                PreparedStatement ps = con.prepareStatement(addBookQuery)) {
            ps.setString(1, book.getBarcode());
            ps.setString(2, book.getName());
            ps.setString(3, book.getAuthor());
            ps.setDouble(4, book.getPrice());
            ps.setInt(5, book.getQuantity());
            ps.setString(6, book.getPublisher());
            ps.setString(7, book.getImageUrl());
            ps.setString(8, book.getDescription());
            ps.setInt(9, book.getCategoryId());
            ps.setString(10, book.getStatus() != null ? book.getStatus() : "ACTIVE");
            int k = ps.executeUpdate();
            if (k == 1) {
                responseCode = ResponseCode.SUCCESS.name();
            }
        } catch (Exception e) {
            responseCode += " : " + e.getMessage();
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
        return responseCode;
    }

    @Override
    public String updateBookQtyById(String bookId, int quantity) throws StoreException {
        String responseCode = ResponseCode.FAILURE.name();
        try (Connection con = DBUtil.getConnection();
                PreparedStatement ps = con.prepareStatement(updateBookQtyByIdQuery)) {
            ps.setInt(1, quantity);
            ps.setString(2, bookId);
            ps.executeUpdate();
            responseCode = ResponseCode.SUCCESS.name();
        } catch (Exception e) {
            responseCode += " : " + e.getMessage();
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
        return responseCode;
    }

    @Override
    public List<Book> getBooksByCommaSeperatedBookIds(String commaSeperatedBookIds) throws StoreException {
        List<Book> books = new ArrayList<Book>();
        if (commaSeperatedBookIds == null || commaSeperatedBookIds.trim().isEmpty()) {
            return books;
        }
        String[] ids = commaSeperatedBookIds.split(",");
        List<String> validIds = new ArrayList<>();
        for (String id : ids) {
            String trimmed = id.trim();
            if (!trimmed.isEmpty()) {
                validIds.add(trimmed);
            }
        }
        if (validIds.isEmpty()) {
            return books;
        }

        String placeholders = String.join(",", java.util.Collections.nCopies(validIds.size(), "?"));
        String getBooksByCommaSeperatedBookIdsQuery = "SELECT * FROM " + BooksDBConstants.TABLE_BOOK
                + " WHERE " + BooksDBConstants.COLUMN_BARCODE + " IN (" + placeholders + ")";

        try (Connection con = DBUtil.getConnection();
                PreparedStatement ps = con.prepareStatement(getBooksByCommaSeperatedBookIdsQuery)) {
            for (int i = 0; i < validIds.size(); i++) {
                ps.setString(i + 1, validIds.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    books.add(mapRow(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
        return books;
    }

    private static final int ASSISTANT_DEFAULT_LIMIT = 6;
    private static final int ASSISTANT_FALLBACK_LIMIT = 4;
    private static final int ASSISTANT_MAX_KEYWORDS = 6;
    private static final int ASSISTANT_MAX_DESCRIPTION_CHARS = 200;

    private static final Locale VI_LOCALE = Locale.forLanguageTag("vi");
    private static final Pattern NON_KEYWORD_SPLIT = Pattern.compile("[^\\p{L}\\p{N}+#]+");
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}]+");
    private static final Pattern BOOK_TAG_INJECTION = Pattern.compile("\\[\\[\\s*BOOK\\s*:[^\\]]*\\]\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern LINE_START_TRIPLE_DASH = Pattern.compile("(?m)^[ \\t]*-{3,}[^\\n]*");
    private static final Pattern BOOK_LIST_PHRASE = Pattern.compile("(?iu)danh\\s+sách\\s+sách");
    private static final Pattern MULTI_WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern MULTI_WORD_STOP_PHRASES = Pattern.compile(
            "(?<=^|[^\\p{L}\\p{N}])(gợi\\s+ý|tư\\s+vấn|giới\\s+thiệu|đề\\s+xuất|cho\\s+mình|cho\\s+tôi|làm\\s+ơn|vui\\s+lòng)(?=$|[^\\p{L}\\p{N}])",
            Pattern.UNICODE_CHARACTER_CLASS);

    private static final Set<String> VIETNAMESE_STOPWORDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "sách", "cuốn", "quyển", "tập", "tôi", "mình", "bạn", "em", "anh", "chị", "shop", "cửa", "hàng",
            "muốn", "cần", "thích", "đang", "xin", "hỏi", "biết", "xem",
            "cho", "về", "của", "và", "hoặc", "với", "từ", "đến", "tại", "trong", "ngoài", "trên", "dưới",
            "một", "những", "các", "vài", "mấy", "nhiều", "ít", "mọi", "tất", "cả",
            "có", "không", "chưa", "phải", "được", "bị", "là", "thì", "mà", "nhưng", "nếu", "vì", "nên", "để",
            "nào", "gì", "đâu", "sao", "như", "thế", "này", "kia", "đó", "ấy",
            "gợi", "tìm", "mua", "đọc", "người", "hay", "tốt", "giúp", "nhé", "nha", "ơi", "ạ", "đi",
            "rất", "quá", "lắm", "hơn", "nhất", "tầm", "khoảng", "giá", "tiền", "vnd", "vnđ", "đồng"
    )));

    // Điều kiện hiển thị/có thể mua cho trợ lý AI: khớp sách đang ACTIVE và còn hàng trên kệ (gồm cả sách ký gửi đã duyệt)
    private static final String ASSISTANT_VISIBLE_WHERE =
            "quantity > 0 AND (status IS NULL OR UPPER(status) = 'ACTIVE')";
    private static final String ASSISTANT_VISIBLE_WHERE_ALIASED =
            "b.quantity > 0 AND (b.status IS NULL OR UPPER(b.status) = 'ACTIVE')";

    private static final String ASSISTANT_FALLBACK_BESTSELLER_SQL =
            "SELECT b.barcode, b.name, b.author, b.publisher, b.price, b.image_url, b.description "
            + "FROM books b "
            + "JOIN order_details od ON od.book_barcode = b.barcode "
            + "JOIN orders o ON o.order_id = od.order_id AND o.status = 'COMPLETED' "
            + "WHERE " + ASSISTANT_VISIBLE_WHERE_ALIASED + " "
            + "GROUP BY b.barcode, b.name, b.author, b.publisher, b.price, b.image_url, b.description "
            + "ORDER BY SUM(od.quantity) DESC, MAX(o.order_date) DESC LIMIT ?";

    private static final String ASSISTANT_FALLBACK_NEW_SQL =
            "SELECT barcode, name, author, publisher, price, image_url, description "
            + "FROM books "
            + "WHERE " + ASSISTANT_VISIBLE_WHERE + " "
            + "ORDER BY created_at DESC, barcode DESC LIMIT ?";

    @Override
    public AssistantBookSearchResult searchBooksForAssistant(String userMessage, int limit) throws StoreException {
        int safeLimit = limit > 0 ? limit : ASSISTANT_DEFAULT_LIMIT;
        List<String> keywords = extractKeywords(userMessage);

        if (keywords.isEmpty()) {
            List<AssistantBookSummary> fallbackBooks = fetchAssistantFallbackBooks(Math.min(ASSISTANT_FALLBACK_LIMIT, safeLimit));
            return new AssistantBookSearchResult(fallbackBooks, true, keywords);
        }

        List<AssistantBookSummary> matchedBooks = new ArrayList<>();
        String sql = buildAssistantSearchSql(keywords.size());

        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            int idx = 1;
            for (String kw : keywords) {
                String pattern = "%" + escapeLikePattern(kw) + "%";
                ps.setString(idx++, pattern); // name
                ps.setString(idx++, pattern); // author
                ps.setString(idx++, pattern); // publisher
                ps.setString(idx++, pattern); // description
            }
            ps.setInt(idx, safeLimit);

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    matchedBooks.add(mapAssistantBookSummary(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error searching books for AI assistant", e);
            throw new StoreException("Không thể tìm sách trong cơ sở dữ liệu lúc này.");
        }

        if (matchedBooks.isEmpty()) {
            List<AssistantBookSummary> fallbackBooks = fetchAssistantFallbackBooks(Math.min(ASSISTANT_FALLBACK_LIMIT, safeLimit));
            return new AssistantBookSearchResult(fallbackBooks, true, keywords);
        }

        return new AssistantBookSearchResult(matchedBooks, false, keywords);
    }

    private List<AssistantBookSummary> fetchAssistantFallbackBooks(int fallbackLimit) throws StoreException {
        int safeLimit = Math.max(1, fallbackLimit);
        List<AssistantBookSummary> result = new ArrayList<>(safeLimit);
        Set<String> seenBarcodes = new HashSet<>();

        try (Connection con = DBUtil.getConnection()) {
            // Ưu tiên BESTSELLER (giống nhánh BESTSELLER hiện có, bổ sung điều kiện còn hàng & ACTIVE)
            try (PreparedStatement ps = con.prepareStatement(ASSISTANT_FALLBACK_BESTSELLER_SQL)) {
                ps.setInt(1, safeLimit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next() && result.size() < safeLimit) {
                        AssistantBookSummary summary = mapAssistantBookSummary(rs);
                        if (seenBarcodes.add(summary.getBarcode())) {
                            result.add(summary);
                        }
                    }
                }
            }

            // Bổ sung từ NEW nếu chưa đủ số lượng dự phòng
            if (result.size() < safeLimit) {
                int fetchSize = safeLimit + seenBarcodes.size();
                try (PreparedStatement ps = con.prepareStatement(ASSISTANT_FALLBACK_NEW_SQL)) {
                    ps.setInt(1, fetchSize);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next() && result.size() < safeLimit) {
                            AssistantBookSummary summary = mapAssistantBookSummary(rs);
                            if (seenBarcodes.add(summary.getBarcode())) {
                                result.add(summary);
                            }
                        }
                    }
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error fetching fallback books for AI assistant", e);
            throw new StoreException("Không thể tải danh sách sách dự phòng lúc này.");
        }

        return result;
    }

    /**
     * Dựng câu SQL tìm sách cho trợ lý AI theo số lượng từ khóa (1..6).
     * Ưu tiên: số từ khóa khớp giảm dần, sau đó trọng số trường (name=4 > author=2 > publisher/description=1).
     */
    public static String buildAssistantSearchSql(int keywordCount) {
        if (keywordCount <= 0) {
            throw new IllegalArgumentException("keywordCount must be positive");
        }
        StringBuilder selectScores = new StringBuilder();
        StringBuilder sumScoreExpr = new StringBuilder();
        StringBuilder matchedCountExpr = new StringBuilder();

        for (int i = 0; i < keywordCount; i++) {
            String alias = "s" + i;
            if (i > 0) {
                selectScores.append(", ");
                sumScoreExpr.append(" + ");
                matchedCountExpr.append(" + ");
            }
            selectScores.append("(CASE ")
                    .append("WHEN LOWER(name) LIKE ? ESCAPE '\\\\' THEN 4 ")
                    .append("WHEN LOWER(author) LIKE ? ESCAPE '\\\\' THEN 2 ")
                    .append("WHEN LOWER(COALESCE(publisher, '')) LIKE ? ESCAPE '\\\\' ")
                    .append("OR LOWER(COALESCE(description, '')) LIKE ? ESCAPE '\\\\' THEN 1 ")
                    .append("ELSE 0 END) AS ").append(alias);

            sumScoreExpr.append(alias);
            matchedCountExpr.append("(CASE WHEN ").append(alias).append(" > 0 THEN 1 ELSE 0 END)");
        }

        return "SELECT barcode, name, author, publisher, price, image_url, description "
                + "FROM ("
                + "SELECT barcode, name, author, publisher, price, image_url, description, quantity, created_at, "
                + selectScores
                + " FROM " + BooksDBConstants.TABLE_BOOK
                + " WHERE " + ASSISTANT_VISIBLE_WHERE
                + ") scored "
                + "WHERE (" + sumScoreExpr + ") > 0 "
                + "ORDER BY (" + matchedCountExpr + ") DESC, (" + sumScoreExpr + ") DESC, quantity DESC, created_at DESC "
                + "LIMIT ?";
    }

    /**
     * Hàm tĩnh thuần trích tối đa 6 từ khóa có nghĩa từ câu hỏi tiếng Việt/Anh của người dùng.
     */
    public static List<String> extractKeywords(String userMessage) {
        if (userMessage == null || userMessage.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String normalized = CONTROL_CHARS.matcher(userMessage.toLowerCase(VI_LOCALE)).replaceAll(" ");
        normalized = MULTI_WORD_STOP_PHRASES.matcher(normalized).replaceAll(" ");

        String[] rawTokens = NON_KEYWORD_SPLIT.split(normalized);
        Set<String> keywords = new LinkedHashSet<>();

        for (String raw : rawTokens) {
            if (raw == null || raw.isEmpty()) {
                continue;
            }
            // Loại bỏ dấu +/# đứng đầu không có chữ cái phía trước (giữ lại c++, c#)
            String token = raw.replaceAll("^[+#]+", "");
            if (token.length() < 2) {
                continue;
            }
            if (VIETNAMESE_STOPWORDS.contains(token)) {
                continue;
            }
            keywords.add(token);
            if (keywords.size() >= ASSISTANT_MAX_KEYWORDS) {
                break;
            }
        }
        return new ArrayList<>(keywords);
    }

    /**
     * Escape các ký tự đặc biệt của SQL LIKE (\, %, _) dùng kèm ESCAPE '\\'.
     */
    public static String escapeLikePattern(String keyword) {
        if (keyword == null || keyword.isEmpty()) {
            return "";
        }
        return keyword
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    /**
     * Làm sạch dữ liệu chuỗi của sách (loại ký tự điều khiển, loại dòng bắt đầu bằng ---,
     * loại cụm "DANH SÁCH SÁCH", vô hiệu hóa [[ / ]] và giả mạo thẻ [[BOOK:...]], cắt độ dài).
     */
    public static String sanitizeBookText(String raw, int maxLength) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.replace("\r\n", "\n").replace('\r', '\n');
        cleaned = LINE_START_TRIPLE_DASH.matcher(cleaned).replaceAll("");
        cleaned = BOOK_TAG_INJECTION.matcher(cleaned).replaceAll(" ");
        cleaned = BOOK_LIST_PHRASE.matcher(cleaned).replaceAll(" ");
        cleaned = CONTROL_CHARS.matcher(cleaned).replaceAll(" ");
        while (cleaned.contains("[[") || cleaned.contains("]]")) {
            cleaned = cleaned.replace("[[", "").replace("]]", "");
        }
        cleaned = MULTI_WHITESPACE.matcher(cleaned).replaceAll(" ").trim();
        if (maxLength > 0 && cleaned.length() > maxLength) {
            if (maxLength <= 3) {
                return cleaned.substring(0, maxLength);
            }
            return cleaned.substring(0, maxLength - 3).trim() + "...";
        }
        return cleaned;
    }

    private AssistantBookSummary mapAssistantBookSummary(ResultSet rs) throws SQLException {
        String barcode = rs.getString(BooksDBConstants.COLUMN_BARCODE);
        String name = sanitizeBookText(rs.getString(BooksDBConstants.COLUMN_NAME), 0);
        String author = sanitizeBookText(rs.getString(BooksDBConstants.COLUMN_AUTHOR), 0);
        String publisher = "";
        String imageUrl = "";
        String description = "";
        try {
            publisher = sanitizeBookText(rs.getString(BooksDBConstants.COLUMN_PUBLISHER), 0);
        } catch (SQLException ignored) {
        }
        try {
            String rawImg = rs.getString(BooksDBConstants.COLUMN_IMAGE_URL);
            imageUrl = rawImg != null ? rawImg.trim() : "";
        } catch (SQLException ignored) {
        }
        try {
            description = sanitizeBookText(rs.getString(BooksDBConstants.COLUMN_DESCRIPTION),
                    ASSISTANT_MAX_DESCRIPTION_CHARS);
        } catch (SQLException ignored) {
        }
        double price = rs.getDouble(BooksDBConstants.COLUMN_PRICE);
        return new AssistantBookSummary(barcode, name, author, publisher, price, imageUrl, description);
    }

    @Override
    public String updateBook(Book book) throws StoreException {
        String responseCode = ResponseCode.FAILURE.name();
        try (Connection con = DBUtil.getConnection();
                PreparedStatement ps = con.prepareStatement(updateBookByIdQuery)) {
            ps.setString(1, book.getName());
            ps.setString(2, book.getAuthor());
            ps.setDouble(3, book.getPrice());
            ps.setInt(4, book.getQuantity());
            ps.setString(5, book.getPublisher());
            ps.setString(6, book.getImageUrl());
            ps.setString(7, book.getDescription());
            ps.setInt(8, book.getCategoryId());
            ps.setString(9, book.getStatus() != null ? book.getStatus() : "ACTIVE");
            ps.setString(10, book.getBarcode());
            ps.executeUpdate();
            responseCode = ResponseCode.SUCCESS.name();
        } catch (Exception e) {
            responseCode += " : " + e.getMessage();
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
        return responseCode;
    }

}
