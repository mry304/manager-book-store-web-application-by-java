package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.constant.BookCoinPolicy;
import com.bittercode.model.Book;
import com.bittercode.model.Cart;
import com.bittercode.model.CoinTransactionType;
import com.bittercode.model.ConsignmentStatus;
import com.bittercode.model.Order;
import com.bittercode.model.OrderStatus;
import com.bittercode.model.UsedBook;
import com.bittercode.service.impl.BookCoinServiceImpl;
import com.bittercode.service.impl.BookServiceImpl;
import com.bittercode.service.impl.ConsignmentServiceImpl;
import com.bittercode.service.impl.OrderServiceImpl;
import com.bittercode.util.DBUtil;

/**
 * Kiểm thử tích hợp Giai đoạn 8B-1:
 * hết hạn đơn PayOS PENDING, hoàn coin, đối soát thanh toán đến muộn/hết sách ký gửi.
 * Tuyệt đối chỉ gọi expireSinglePayOsOrder trên đơn thử do chính test tạo.
 */
class PayOsExpiryAndWebhookTest {

    private OrderService orderService;
    private BookCoinService bookCoinService;
    private BookService bookService;
    private ConsignmentService consignmentService;
    private ConsignmentTestHelper helper;

    @BeforeEach
    void setUp() {
        orderService = new OrderServiceImpl();
        bookCoinService = new BookCoinServiceImpl();
        bookService = new BookServiceImpl();
        consignmentService = new ConsignmentServiceImpl();
        helper = new ConsignmentTestHelper();
    }

    @AfterEach
    void tearDown() {
        helper.cleanup();
    }

    @Test
    @DisplayName("(a) Đơn PayOS PENDING quá 15 phút -> EXPIRED, hoàn coin 1 lần, không cộng tồn kho, gọi lại không đổi")
    void testExpireSingleOverduePayOsOrderRefundsCoinsOnce() throws Exception {
        String buyer = helper.createTestUser("buyer_8b_a", 50_000L);
        String barcode = createRegularBook("8B_A", 100_000, 3);
        Book book = bookService.getBookById(barcode);
        long orderCode = randomOrderCode();

        String orderId = orderService.createOrderWithCode(
                buyer, Collections.singletonList(new Cart(book, 1)), 100_000.0,
                null, "T_Dia chi expire", "Mã VietQR (PayOS)", orderCode, 30_000L);
        helper.trackOrderId(orderId);
        assertEquals(20_000L, bookCoinService.getBalance(buyer));
        assertEquals(3, bookService.getBookById(barcode).getQuantity());

        backdateOrderMinutes(orderId, BookCoinPolicy.PAYMENT_EXPIRY_MINUTES + 5);

        assertTrue(orderService.expireSinglePayOsOrder(orderId));
        Order expired = orderService.getOrderById(orderId);
        assertNotNull(expired);
        assertEquals(OrderStatus.EXPIRED.name(), expired.getStatus());
        assertEquals("SYSTEM", expired.getCancelledBy());
        assertEquals("Quá hạn thanh toán", expired.getCancelReason());
        assertEquals(50_000L, bookCoinService.getBalance(buyer));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.ORDER_REFUND.name(), orderId));
        assertEquals(3, bookService.getBookById(barcode).getQuantity());

        // Gọi lần hai -> false, không hoàn coin thêm
        assertFalse(orderService.expireSinglePayOsOrder(orderId));
        assertEquals(50_000L, bookCoinService.getBalance(buyer));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.ORDER_REFUND.name(), orderId));
    }

    @Test
    @DisplayName("(b) Đơn PayOS PENDING chưa đủ 15 phút -> không bị hết hạn")
    void testFreshPayOsOrderDoesNotExpire() throws Exception {
        String buyer = helper.createTestUser("buyer_8b_b", 0L);
        String barcode = createRegularBook("8B_B", 80_000, 2);
        Book book = bookService.getBookById(barcode);
        long orderCode = randomOrderCode();

        String orderId = orderService.createOrderWithCode(
                buyer, Collections.singletonList(new Cart(book, 1)), 80_000.0,
                null, "T_Dia chi fresh", "Mã VietQR (PayOS)", orderCode, 0L);
        helper.trackOrderId(orderId);
        backdateOrderMinutes(orderId, BookCoinPolicy.PAYMENT_EXPIRY_MINUTES - 5);

        assertFalse(orderService.expireSinglePayOsOrder(orderId));
        assertEquals(OrderStatus.PENDING.name(), orderService.getOrderById(orderId).getStatus());
    }

    @Test
    @DisplayName("(c) Đơn COD PENDING quá hạn -> không bị hết hạn")
    void testCodPendingOrderDoesNotExpire() throws Exception {
        String buyer = helper.createTestUser("buyer_8b_c", 0L);
        String barcode = createRegularBook("8B_C", 80_000, 2);
        Book book = bookService.getBookById(barcode);

        String orderId = orderService.createOrder(
                buyer, Collections.singletonList(new Cart(book, 1)), 80_000.0,
                null, "T_Dia chi COD", "COD", 0L);
        helper.trackOrderId(orderId);
        backdateOrderMinutes(orderId, 60);

        assertFalse(orderService.expireSinglePayOsOrder(orderId));
        assertEquals(OrderStatus.PENDING.name(), orderService.getOrderById(orderId).getStatus());
    }

    @Test
    @DisplayName("(d) Đơn PayOS CONFIRMED -> không bị hết hạn")
    void testConfirmedPayOsOrderDoesNotExpire() throws Exception {
        String buyer = helper.createTestUser("buyer_8b_d", 0L);
        String barcode = createRegularBook("8B_D", 90_000, 2);
        Book book = bookService.getBookById(barcode);
        long orderCode = randomOrderCode();

        String orderId = orderService.createOrderWithCode(
                buyer, Collections.singletonList(new Cart(book, 1)), 90_000.0,
                null, "T_Dia chi confirmed", "Mã VietQR (PayOS)", orderCode, 0L);
        helper.trackOrderId(orderId);
        assertTrue(orderService.confirmPaymentAndDeductStock(orderCode));
        backdateOrderMinutes(orderId, 60);

        assertFalse(orderService.expireSinglePayOsOrder(orderId));
        assertEquals(OrderStatus.CONFIRMED.name(), orderService.getOrderById(orderId).getStatus());
    }

    @Test
    @DisplayName("(e) Webhook thanh toán đến cho đơn EXPIRED -> không xác nhận, kho giữ nguyên, đúng 1 thông báo khi gọi lặp")
    void testLateWebhookOnExpiredOrderCreatesSingleReconciliationNotification() throws Exception {
        String buyer = helper.createTestUser("buyer_8b_e", 0L);
        String barcode = createRegularBook("8B_E", 100_000, 4);
        Book book = bookService.getBookById(barcode);
        long orderCode = randomOrderCode();

        String orderId = orderService.createOrderWithCode(
                buyer, Collections.singletonList(new Cart(book, 1)), 100_000.0,
                null, "T_Dia chi late webhook", "Mã VietQR (PayOS)", orderCode, 0L);
        helper.trackOrderId(orderId);
        backdateOrderMinutes(orderId, BookCoinPolicy.PAYMENT_EXPIRY_MINUTES + 10);
        assertTrue(orderService.expireSinglePayOsOrder(orderId));

        assertFalse(orderService.confirmPaymentAndDeductStock(orderCode));
        assertEquals(OrderStatus.EXPIRED.name(), orderService.getOrderById(orderId).getStatus());
        assertEquals(4, bookService.getBookById(barcode).getQuantity());
        assertEquals(1, countReconciliationNotifications(orderId));

        String message = getReconciliationNotificationMessage(orderId);
        assertNotNull(message);
        assertTrue(message.contains(orderId));
        assertTrue(message.contains("hết hạn"));

        // Gọi webhook lần 2 -> không tạo thêm thông báo trùng
        assertFalse(orderService.confirmPaymentAndDeductStock(orderCode));
        assertEquals(1, countReconciliationNotifications(orderId));
    }

    @Test
    @DisplayName("(f) Webhook khi sách ký gửi hết/không còn LISTED -> không xác nhận, giữ PENDING, tạo 1 thông báo")
    void testWebhookWithUnavailableConsignedBookCreatesReconciliationAndKeepsPending() throws Exception {
        String consignor = helper.createTestUser("cons_8b_f", 0L);
        String buyer = helper.createTestUser("buyer_8b_f", 0L);
        long usedBookId = submitAndApproveConsignedBook(consignor, 120_000, 70_000);
        String barcode = BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + usedBookId;
        Book book = bookService.getBookById(barcode);
        long orderCode = randomOrderCode();

        String orderId = orderService.createOrderWithCode(
                buyer, Collections.singletonList(new Cart(book, 1)), 70_000.0,
                null, "T_Dia chi ky gui het", "Mã VietQR (PayOS)", orderCode, 0L);
        helper.trackOrderId(orderId);

        // Giả lập sách ký gửi đã được bán ở giao dịch khác trước khi webhook này đến
        markUsedBookUnavailable(usedBookId, barcode);

        assertFalse(orderService.confirmPaymentAndDeductStock(orderCode));
        assertEquals(OrderStatus.PENDING.name(), orderService.getOrderById(orderId).getStatus());
        assertEquals(0, bookService.getBookById(barcode).getQuantity());
        assertEquals(1, countReconciliationNotifications(orderId));

        String message = getReconciliationNotificationMessage(orderId);
        assertNotNull(message);
        assertTrue(message.contains("sách ký gửi đã hết"));

        // Gọi lại không tạo trùng thông báo
        assertFalse(orderService.confirmPaymentAndDeductStock(orderCode));
        assertEquals(1, countReconciliationNotifications(orderId));
    }

    @Test
    @DisplayName("(g) Luồng PayOS bình thường vẫn xác nhận CONFIRMED và trừ kho như trước")
    void testNormalPayOsWebhookConfirmsAndDeductsStock() throws Exception {
        String consignor = helper.createTestUser("cons_8b_g", 0L);
        String buyer = helper.createTestUser("buyer_8b_g", 0L);
        long usedBookId = submitAndApproveConsignedBook(consignor, 120_000, 65_000);
        String consignedBarcode = BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + usedBookId;
        Book consignedBook = bookService.getBookById(consignedBarcode);
        long orderCode = randomOrderCode();

        String orderId = orderService.createOrderWithCode(
                buyer, Collections.singletonList(new Cart(consignedBook, 1)), 65_000.0,
                null, "T_Dia chi normal PayOS", "Mã VietQR (PayOS)", orderCode, 0L);
        helper.trackOrderId(orderId);

        assertTrue(orderService.confirmPaymentAndDeductStock(orderCode));
        Order confirmed = orderService.getOrderById(orderId);
        assertEquals(OrderStatus.CONFIRMED.name(), confirmed.getStatus());
        assertTrue(confirmed.isStockDeducted());
        assertEquals(0, bookService.getBookById(consignedBarcode).getQuantity());

        UsedBook ub = consignmentService.getById(usedBookId);
        assertEquals(ConsignmentStatus.SOLD.name(), ub.getStatus());
        assertEquals(0, countReconciliationNotifications(orderId));
    }

    private long randomOrderCode() {
        return 790_000_000_000L + ThreadLocalRandom.current().nextInt(1_000_000);
    }

    private String createRegularBook(String tag, int price, int qty) throws Exception {
        String barcode = ConsignmentTestHelper.uniqueName(tag);
        helper.trackBarcode(barcode);
        String sql = "INSERT INTO books (barcode, name, author, price, quantity, status)"
                + " VALUES (?, 'T_Book Expiry Test', 'T_Author', ?, ?, 'ACTIVE')";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, barcode);
            ps.setInt(2, price);
            ps.setInt(3, qty);
            ps.executeUpdate();
        }
        return barcode;
    }

    private long submitAndApproveConsignedBook(String consignor, int originalPrice, int resalePrice) throws Exception {
        long id = consignmentService.submit(
                consignor,
                "T_Sach ky gui 8B",
                "T_Tac gia",
                "NXB Test",
                "Mo ta",
                originalPrice,
                resalePrice,
                85,
                Arrays.asList("T_img_8b.jpg")
        );
        helper.trackUsedBookId(id);
        assertTrue(consignmentService.approve(id, "T_admin"));
        return id;
    }

    private void markUsedBookUnavailable(long usedBookId, String barcode) throws Exception {
        try (Connection con = DBUtil.getConnection()) {
            try (PreparedStatement ps1 = con.prepareStatement("UPDATE used_books SET status = ? WHERE id = ?")) {
                ps1.setString(1, ConsignmentStatus.SOLD.name());
                ps1.setLong(2, usedBookId);
                ps1.executeUpdate();
            }
            try (PreparedStatement ps2 = con.prepareStatement("UPDATE books SET quantity = 0 WHERE barcode = ?")) {
                ps2.setString(1, barcode);
                ps2.executeUpdate();
            }
        }
    }

    private void backdateOrderMinutes(String orderId, int minutes) throws Exception {
        String sql = "UPDATE orders SET order_date = DATE_SUB(CURRENT_TIMESTAMP, INTERVAL ? MINUTE) WHERE order_id = ?";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, minutes);
            ps.setString(2, orderId);
            ps.executeUpdate();
        }
    }

    private int countReconciliationNotifications(String orderId) throws Exception {
        String sql = "SELECT COUNT(*) FROM admin_notifications WHERE type = ? AND ref_id = ?";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, BookCoinPolicy.NOTIF_PAYMENT_RECONCILIATION);
            ps.setString(2, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private String getReconciliationNotificationMessage(String orderId) throws Exception {
        String sql = "SELECT message FROM admin_notifications WHERE type = ? AND ref_id = ? LIMIT 1";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, BookCoinPolicy.NOTIF_PAYMENT_RECONCILIATION);
            ps.setString(2, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString("message") : null;
            }
        }
    }
}
