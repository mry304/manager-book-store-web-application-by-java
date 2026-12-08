package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.constant.BookCoinPolicy;
import com.bittercode.model.StoreException;
import com.bittercode.service.impl.ConsignmentServiceImpl;
import com.bittercode.util.DBUtil;

/**
 * Kiểm thử logic kiểm tra/khóa sách ký gửi trước khi tạo đơn hàng (Giai đoạn 5).
 */
class ConsignmentPurchasabilityTest {

    private ConsignmentService consignmentService;
    private ConsignmentTestHelper helper;

    @BeforeEach
    void setUp() {
        consignmentService = new ConsignmentServiceImpl();
        helper = new ConsignmentTestHelper();
    }

    @AfterEach
    void tearDown() {
        helper.cleanup();
    }

    @Test
    @DisplayName("(a) Người dùng khác có đơn PENDING < 15 phút giữ chỗ -> chặn người mua mới")
    void testPendingOrderWithinHoldBlocksOtherBuyer() throws Exception {
        String consignor = helper.createTestUser("consignor_a", 0L);
        String holder = helper.createTestUser("holder_a", 0L);
        String buyer2 = helper.createTestUser("buyer2_a", 0L);
        String barcode = createListedConsignedBook(consignor, 1);

        createOrderWithAgeMinutes(holder, "PENDING", 0, barcode, 1);

        StoreException ex = assertThrows(StoreException.class,
                () -> runAssertInTransaction(buyer2, barcode, 1));
        assertEquals(BookCoinPolicy.ERR_BOOK_HELD, ex.getErrorCode());
        assertEquals(409, ex.getStatusCode());
    }

    @Test
    @DisplayName("(b) Chính chủ đơn PENDING < 15 phút vẫn không bị chặn bởi giữ chỗ của chính mình")
    void testPendingOrderWithinHoldDoesNotBlockSameBuyer() throws Exception {
        String consignor = helper.createTestUser("consignor_b", 0L);
        String holder = helper.createTestUser("holder_b", 0L);
        String barcode = createListedConsignedBook(consignor, 1);

        createOrderWithAgeMinutes(holder, "PENDING", 0, barcode, 1);

        assertDoesNotThrow(() -> runAssertInTransaction(holder, barcode, 1));
    }

    @Test
    @DisplayName("(c) Đơn PENDING quá 15 phút hoặc đơn CANCELLED không còn giữ chỗ sách ký gửi")
    void testExpiredPendingOrCancelledOrderDoesNotBlockOtherBuyer() throws Exception {
        String consignor = helper.createTestUser("consignor_c", 0L);
        String oldHolder = helper.createTestUser("old_holder_c", 0L);
        String cancelledBuyer = helper.createTestUser("cancel_c", 0L);
        String buyer2 = helper.createTestUser("buyer2_c", 0L);

        String barcodeExpiredPending = createListedConsignedBook(consignor, 1);
        createOrderWithAgeMinutes(oldHolder, "PENDING", BookCoinPolicy.PENDING_HOLD_MINUTES + 5,
                barcodeExpiredPending, 1);
        assertDoesNotThrow(() -> runAssertInTransaction(buyer2, barcodeExpiredPending, 1));

        String barcodeCancelled = createListedConsignedBook(consignor, 1);
        createOrderWithAgeMinutes(cancelledBuyer, "CANCELLED", 0, barcodeCancelled, 1);
        assertDoesNotThrow(() -> runAssertInTransaction(buyer2, barcodeCancelled, 1));
    }

    @Test
    @DisplayName("(d) Người ký gửi tự mua sách do chính mình ký gửi -> chặn với 403 OWN_CONSIGNED_BOOK")
    void testConsignorCannotBuyOwnConsignedBook() throws Exception {
        String consignor = helper.createTestUser("consignor_d", 0L);
        String barcode = createListedConsignedBook(consignor, 1);

        StoreException ex = assertThrows(StoreException.class,
                () -> runAssertInTransaction(consignor, barcode, 1));
        assertEquals(BookCoinPolicy.ERR_OWN_CONSIGNED_BOOK, ex.getErrorCode());
        assertEquals(403, ex.getStatusCode());
    }

    @Test
    @DisplayName("(e) Sách ký gửi đã hết tồn kho (books.quantity = 0) -> báo OUT_OF_STOCK")
    void testOutOfStockUsedBookThrowsOutOfStock() throws Exception {
        String consignor = helper.createTestUser("consignor_e", 0L);
        String buyer = helper.createTestUser("buyer_e", 0L);
        String barcode = createListedConsignedBook(consignor, 0);

        StoreException ex = assertThrows(StoreException.class,
                () -> runAssertInTransaction(buyer, barcode, 1));
        assertEquals(BookCoinPolicy.ERR_OUT_OF_STOCK, ex.getErrorCode());
        assertEquals(409, ex.getStatusCode());
    }

    @Test
    @DisplayName("(f) Sách thường (không ký gửi) không bị kiểm tra giữ chỗ sách ký gửi")
    void testRegularBookPassesEvenWithOtherUsersPendingOrder() throws Exception {
        String holder = helper.createTestUser("holder_f", 0L);
        String buyer2 = helper.createTestUser("buyer2_f", 0L);
        String regularBarcode = createRegularBook(5);

        createOrderWithAgeMinutes(holder, "PENDING", 0, regularBarcode, 1);

        assertDoesNotThrow(() -> runAssertInTransaction(buyer2, regularBarcode, 2));
    }

    private String createListedConsignedBook(String consignor, int targetQty) throws Exception {
        long id = consignmentService.submit(
                consignor,
                "T_Sách cũ test",
                "T_Tác giả",
                "NXB Test",
                "Mô tả sách cũ",
                100_000,
                60_000,
                85,
                Arrays.asList("T_cover.jpg")
        );
        helper.trackUsedBookId(id);
        consignmentService.approve(id, "T_admin");
        String barcode = BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + id;
        if (targetQty != 1) {
            try (Connection con = DBUtil.getConnection();
                 PreparedStatement ps = con.prepareStatement("UPDATE books SET quantity = ? WHERE barcode = ?")) {
                ps.setInt(1, targetQty);
                ps.setString(2, barcode);
                ps.executeUpdate();
            }
        }
        return barcode;
    }

    private String createRegularBook(int qty) throws Exception {
        String barcode = ConsignmentTestHelper.uniqueName("REG_BK");
        helper.trackBarcode(barcode);
        String sql = "INSERT INTO books (barcode, name, author, price, quantity, status)"
                + " VALUES (?, 'T_Regular Book', 'T_Author', 80000, ?, 'ACTIVE')";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, barcode);
            ps.setInt(2, qty);
            ps.executeUpdate();
        }
        return barcode;
    }

    private void createOrderWithAgeMinutes(String username, String status, int ageMinutes,
                                           String barcode, int qty) throws Exception {
        String orderId = helper.createTestOrder(username, 60_000.0, 0, status);
        helper.addOrderDetail(orderId, barcode, qty, 60_000.0);
        if (ageMinutes > 0) {
            String sql = "UPDATE orders SET order_date = DATE_SUB(CURRENT_TIMESTAMP, INTERVAL ? MINUTE)"
                    + " WHERE order_id = ?";
            try (Connection con = DBUtil.getConnection();
                 PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setInt(1, ageMinutes);
                ps.setString(2, orderId);
                ps.executeUpdate();
            }
        }
    }

    private void runAssertInTransaction(String username, String barcode, int qty) throws Exception {
        try (Connection con = DBUtil.getConnection()) {
            try {
                con.setAutoCommit(false);
                consignmentService.assertUsedBooksPurchasable(
                        con,
                        username,
                        Collections.singletonList(new ConsignmentService.PurchaseLine(barcode, qty))
                );
            } finally {
                try {
                    con.rollback();
                } catch (Exception ignored) {
                }
                try {
                    con.setAutoCommit(true);
                } catch (Exception ignored) {
                }
            }
        }
    }
}
