package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.model.AssistantBookSearchResult;
import com.bittercode.model.AssistantBookSummary;
import com.bittercode.service.impl.BookServiceImpl;
import com.bittercode.util.DBUtil;

/**
 * Kiểm thử tích hợp CSDL cho BookService.searchBooksForAssistant(...) (KHÔNG gọi API AI).
 * Toàn bộ dữ liệu thử dùng barcode bắt đầu bằng "AIT-" và được dọn sạch trong @AfterEach.
 * Người dùng tự chạy bằng: mvn test -Dtest=AssistantBookSearchDbTest
 */
class AssistantBookSearchDbTest {

    private static final String TEST_PREFIX = "AIT-";

    private BookService bookService;

    @BeforeEach
    void setUp() throws Exception {
        bookService = new BookServiceImpl();
        cleanupTestBooks();
    }

    @AfterEach
    void tearDown() {
        try {
            cleanupTestBooks();
        } catch (Exception ignored) {
            // Không che khuất lỗi assertion nếu có
        }
    }

    @Test
    @DisplayName("Tìm sách theo từ khóa: ưu tiên name > author > description, lọc quantity > 0 & ACTIVE, cắt mô tả 200 ký tự")
    void testSearchRankingVisibilityAndTruncation() throws Exception {
        String longDesc = "Mô tả dài có chứa ký tự điều khiển\r\n\t và " + "x".repeat(260);

        insertTestBook("AIT-NAME-01", "Lập Trình QuangTử Hiện Đại", "Nguyễn An", "NXB Trẻ",
                150000, 5, "ACTIVE", longDesc);
        insertTestBook("AIT-AUTH-02", "Cẩm Nang Khoa Học", "Tác giả QuangTử", "NXB Kim Đồng",
                120000, 5, "ACTIVE", "Sách tổng quan.");
        insertTestBook("AIT-DESC-03", "Sổ Tay Kỹ Thuật", "Trần Bình", "NXB Lao Động",
                95000, 5, "ACTIVE", "Giới thiệu ứng dụng QuangTử trong thực tế.");
        // Sách hết hàng (quantity = 0) -> PHẢI bị loại
        insertTestBook("AIT-OOS-04", "QuangTử Hết Hàng", "Lê Cường", "NXB Trẻ",
                110000, 0, "ACTIVE", "Đã bán hết.");
        // Sách không ACTIVE -> PHẢI bị loại
        insertTestBook("AIT-INACT-05", "QuangTử Ngừng Bán", "Lê Dũng", "NXB Trẻ",
                110000, 10, "INACTIVE", "Đã ẩn.");

        AssistantBookSearchResult result = bookService.searchBooksForAssistant("Tìm sách về QuangTử", 6);
        assertFalse(result.isFallback());
        List<AssistantBookSummary> books = result.getBooks();
        assertEquals(3, books.size());

        // Kiểm tra thứ tự ưu tiên: name (4) > author (2) > description (1)
        assertEquals("AIT-NAME-01", books.get(0).getBarcode());
        assertEquals("AIT-AUTH-02", books.get(1).getBarcode());
        assertEquals("AIT-DESC-03", books.get(2).getBarcode());

        // Kiểm tra cắt mô tả <= 200 ký tự và xóa ký tự điều khiển
        String desc0 = books.get(0).getDescription();
        assertTrue(desc0.length() <= 200);
        assertFalse(desc0.contains("\n"));
        assertFalse(desc0.contains("\r"));
    }

    @Test
    @DisplayName("Khi không khớp từ khóa hoặc câu hỏi toàn từ dừng -> trả sách dự phòng (tối đa 4 cuốn, fallback=true)")
    void testFallbackWhenNoMatchOrNoKeywords() throws Exception {
        insertTestBook("AIT-FB-01", "Sách Dự Phòng Một", "Tác giả A", "NXB A", 100000, 3, "ACTIVE", "Mô tả A");
        insertTestBook("AIT-FB-02", "Sách Dự Phòng Hai", "Tác giả B", "NXB B", 120000, 4, "ACTIVE", "Mô tả B");

        AssistantBookSearchResult noMatch = bookService.searchBooksForAssistant("zzzxxyyynomatch998877", 6);
        assertTrue(noMatch.isFallback());
        assertTrue(noMatch.getBooks().size() <= 4);
        assertFalse(noMatch.getBooks().isEmpty());

        AssistantBookSearchResult onlyStopwords = bookService.searchBooksForAssistant("tôi muốn tìm một cuốn sách hay", 6);
        assertTrue(onlyStopwords.isFallback());
        assertTrue(onlyStopwords.getBooks().size() <= 4);
    }

    private void insertTestBook(String barcode, String name, String author, String publisher,
                                int price, int quantity, String status, String description) throws Exception {
        String sql = "INSERT INTO books (barcode, name, author, price, quantity, publisher, image_url, description, category_id, status) "
                + "VALUES (?, ?, ?, ?, ?, ?, NULL, ?, NULL, ?)";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, barcode);
            ps.setString(2, name);
            ps.setString(3, author);
            ps.setInt(4, price);
            ps.setInt(5, quantity);
            ps.setString(6, publisher);
            ps.setString(7, description);
            ps.setString(8, status);
            ps.executeUpdate();
        }
    }

    private void cleanupTestBooks() throws Exception {
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement("DELETE FROM books WHERE barcode LIKE ?")) {
            ps.setString(1, TEST_PREFIX + "%");
            ps.executeUpdate();
        }
    }
}
