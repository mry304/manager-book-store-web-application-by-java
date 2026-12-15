package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.model.AdminAnalyticsSnapshot;
import com.bittercode.model.AdminReportPeriod;
import com.bittercode.service.impl.AdminAiReportServiceImpl;
import com.bittercode.service.impl.AdminAnalyticsServiceImpl;
import com.bittercode.util.DBUtil;

/**
 * Kiểm thử tích hợp CSDL cho AdminAnalyticsServiceImpl (KHÔNG gọi API Groq).
 * - Dữ liệu thử dùng tiền tố T_AN_ / AIT-AN- / T_ORD_AN_ và tự dọn sạch trong @AfterEach.
 *
 * Người dùng tự chạy bằng:
 *   mvn test -Dtest=AdminAnalyticsServiceDbTest
 */
class AdminAnalyticsServiceDbTest {

    private static final String USER_PREFIX = "T_AN_";
    private static final String BOOK_PREFIX = "AIT-AN-";
    private static final String ORDER_PREFIX = "T_ORD_AN_";

    private AdminAnalyticsService analyticsService;
    private String testUser;
    private String testEmail;
    private String testPhone;
    private String testBookLow;
    private String testOrderCur;
    private String testOrderPrev;

    @BeforeEach
    void setUp() throws Exception {
        analyticsService = new AdminAnalyticsServiceImpl();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        testUser = USER_PREFIX + suffix;
        testEmail = testUser + "@secret-pii.local";
        testPhone = "0999888777";
        testBookLow = BOOK_PREFIX + suffix;
        testOrderCur = ORDER_PREFIX + "CUR_" + suffix;
        testOrderPrev = ORDER_PREFIX + "PREV_" + suffix;
    }

    @AfterEach
    void tearDown() {
        try (Connection con = DBUtil.getConnection()) {
            execUpdate(con, "DELETE FROM order_details WHERE order_id LIKE ?", ORDER_PREFIX + "%");
            execUpdate(con, "DELETE FROM orders WHERE order_id LIKE ?", ORDER_PREFIX + "%");
            execUpdate(con, "DELETE FROM books WHERE barcode LIKE ?", BOOK_PREFIX + "%");
            execUpdate(con, "DELETE FROM users WHERE username LIKE ?", USER_PREFIX + "%");
        } catch (Exception ignored) {
        }
    }

    @Test
    @DisplayName("collectSnapshot tổng hợp số liệu theo tháng, so sánh tháng trước và KHÔNG rò rỉ PII")
    void testCollectMonthlySnapshotAndNoPiiLeak() throws Exception {
        LocalDate ref = LocalDate.of(2026, 12, 15);
        insertUser(testUser, testEmail, testPhone);
        insertBook(testBookLow, "Sách Thử Nghiệm Thống Kê", "Tác giả Test", 200000, 2);

        // Đơn tháng 12/2026: 400.000đ (COMPLETED)
        insertOrder(testOrderCur, testUser, Timestamp.valueOf("2026-12-10 10:00:00"), 400000.0, "COMPLETED", "Mã VietQR (PayOS)");
        insertOrderDetail(testOrderCur, testBookLow, 2, 400000.0);

        // Đơn tháng 11/2026: 200.000đ (COMPLETED)
        insertOrder(testOrderPrev, testUser, Timestamp.valueOf("2026-11-10 10:00:00"), 200000.0, "COMPLETED", "COD");
        insertOrderDetail(testOrderPrev, testBookLow, 1, 200000.0);

        AdminReportPeriod period = AdminReportPeriod.resolve("month", "2026-12", ref);
        AdminAnalyticsSnapshot snap = analyticsService.collectSnapshot(period);

        assertNotNull(snap);
        assertTrue(snap.getPeriodRevenue() >= 400000.0);
        assertTrue(snap.getValidOrders() >= 1);
        assertTrue(snap.getBooksSold() >= 2);
        assertNotNull(snap.getPreviousRevenue());
        assertTrue(snap.getPreviousRevenue() >= 200000.0);
        assertTrue(snap.getLowStockTitleCount() >= 1);

        // Đảm bảo văn bản snapshot gửi lên AI tuyệt đối không chứa PII của khách hàng
        String promptText = AdminAiReportServiceImpl.formatSnapshotForPrompt(snap);
        assertFalse(promptText.contains(testUser));
        assertFalse(promptText.contains(testEmail));
        assertFalse(promptText.contains(testPhone));
        assertFalse(promptText.contains(testOrderCur));
    }

    private void insertUser(String username, String email, String phone) throws Exception {
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "INSERT INTO users (username, password, firstname, lastname, address, phone, mailid, usertype) "
                             + "VALUES (?, 'pass', 'Test', 'PII', '123 Secret Street', ?, ?, 2)")) {
            ps.setString(1, username);
            ps.setString(2, phone);
            ps.setString(3, email);
            ps.executeUpdate();
        }
    }

    private void insertBook(String barcode, String name, String author, int price, int qty) throws Exception {
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "INSERT INTO books (barcode, name, author, price, quantity, status) VALUES (?, ?, ?, ?, ?, 'ACTIVE')")) {
            ps.setString(1, barcode);
            ps.setString(2, name);
            ps.setString(3, author);
            ps.setInt(4, price);
            ps.setInt(5, qty);
            ps.executeUpdate();
        }
    }

    private void insertOrder(String orderId, String username, Timestamp orderDate, double amount,
                             String status, String paymentMethod) throws Exception {
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "INSERT INTO orders (order_id, username, order_date, total_amount, status, payment_method) "
                             + "VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, orderId);
            ps.setString(2, username);
            ps.setTimestamp(3, orderDate);
            ps.setDouble(4, amount);
            ps.setString(5, status);
            ps.setString(6, paymentMethod);
            ps.executeUpdate();
        }
    }

    private void insertOrderDetail(String orderId, String barcode, int qty, double amount) throws Exception {
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "INSERT INTO order_details (order_id, book_barcode, quantity, amount) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, orderId);
            ps.setString(2, barcode);
            ps.setInt(3, qty);
            ps.setDouble(4, amount);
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
