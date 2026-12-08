package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.constant.BookCoinPolicy;
import com.bittercode.model.Book;
import com.bittercode.model.Cart;
import com.bittercode.model.CoinTransaction;
import com.bittercode.model.CoinTransactionType;
import com.bittercode.model.ConsignmentStatus;
import com.bittercode.model.Order;
import com.bittercode.model.OrderStatus;
import com.bittercode.model.StoreException;
import com.bittercode.model.UsedBook;
import com.bittercode.service.impl.BookCoinServiceImpl;
import com.bittercode.service.impl.BookServiceImpl;
import com.bittercode.service.impl.ConsignmentServiceImpl;
import com.bittercode.service.impl.OrderServiceImpl;
import com.bittercode.util.DBUtil;

/**
 * Kiểm thử tích hợp nối quy trình ký gửi và thưởng Book Coins vào vòng đời đơn hàng (Giai đoạn 6).
 */
class ConsignmentOrderLifecycleTest {

    private OrderService orderService;
    private ConsignmentService consignmentService;
    private BookCoinService bookCoinService;
    private BookService bookService;
    private ConsignmentTestHelper helper;

    @BeforeEach
    void setUp() {
        orderService = new OrderServiceImpl();
        consignmentService = new ConsignmentServiceImpl();
        bookCoinService = new BookCoinServiceImpl();
        bookService = new BookServiceImpl();
        helper = new ConsignmentTestHelper();
    }

    @AfterEach
    void tearDown() {
        helper.cleanup();
    }

    @Test
    @DisplayName("(a) createOrder (COD) với 1 sách ký gửi -> used_books = SOLD, sold_order_id đúng, books.quantity = 0")
    void testCreateOrderCodMarksUsedBookSold() throws Exception {
        String consignor = helper.createTestUser("cons_6a", 0L);
        String buyer = helper.createTestUser("buyer_6a", 0L);
        long usedBookId = submitAndApprove(consignor, 100_000, 60_000);
        String barcode = BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + usedBookId;

        Book book = bookService.getBookById(barcode);
        String orderId = orderService.createOrder(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                60_000.0,
                null,
                "T_Dia chi COD",
                "COD"
        );
        helper.trackOrderId(orderId);

        UsedBook afterOrder = consignmentService.getById(usedBookId);
        assertEquals(ConsignmentStatus.SOLD, afterOrder.getConsignmentStatus());
        assertEquals(orderId, afterOrder.getSoldOrderId());
        assertNotNull(afterOrder.getSoldAt());

        Book bookAfter = bookService.getBookById(barcode);
        assertEquals(0, bookAfter.getQuantity());
    }

    @Test
    @DisplayName("(b) cancelOrderByCustomer cho đơn COD PENDING -> used_books về LISTED, xóa sold_*, quantity = 1")
    void testCancelPendingCodOrderRelistsUsedBook() throws Exception {
        String consignor = helper.createTestUser("cons_6b", 0L);
        String buyer = helper.createTestUser("buyer_6b", 0L);
        long usedBookId = submitAndApprove(consignor, 120_000, 70_000);
        String barcode = BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + usedBookId;

        Book book = bookService.getBookById(barcode);
        String orderId = orderService.createOrder(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                70_000.0,
                null,
                "T_Dia chi huy",
                "COD"
        );
        helper.trackOrderId(orderId);

        assertTrue(orderService.cancelOrderByCustomer(orderId, buyer, "T_Doi y"));

        UsedBook relisted = consignmentService.getById(usedBookId);
        assertEquals(ConsignmentStatus.LISTED, relisted.getConsignmentStatus());
        assertNull(relisted.getSoldOrderId());
        assertNull(relisted.getSoldAt());

        Book bookAfter = bookService.getBookById(barcode);
        assertEquals(1, bookAfter.getQuantity());
    }

    @Test
    @DisplayName("(c) createOrderWithCode (PayOS) rồi confirmPaymentAndDeductStock -> used_books = SOLD")
    void testPayOsConfirmPaymentMarksUsedBookSold() throws Exception {
        String consignor = helper.createTestUser("cons_6c", 0L);
        String buyer = helper.createTestUser("buyer_6c", 0L);
        long usedBookId = submitAndApprove(consignor, 110_000, 65_000);
        String barcode = BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + usedBookId;

        Book book = bookService.getBookById(barcode);
        long orderCode = 900_000_000_000L + ThreadLocalRandom.current().nextInt(1_000_000);
        String orderId = orderService.createOrderWithCode(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                65_000.0,
                null,
                "T_Dia chi PayOS",
                "PAYOS",
                orderCode
        );
        helper.trackOrderId(orderId);

        // Chưa thanh toán: sách vẫn đang LISTED, tồn kho giữ nguyên = 1
        UsedBook beforeConfirm = consignmentService.getById(usedBookId);
        assertEquals(ConsignmentStatus.LISTED, beforeConfirm.getConsignmentStatus());
        assertEquals(1, bookService.getBookById(barcode).getQuantity());

        assertTrue(orderService.confirmPaymentAndDeductStock(orderCode));

        UsedBook afterConfirm = consignmentService.getById(usedBookId);
        assertEquals(ConsignmentStatus.SOLD, afterConfirm.getConsignmentStatus());
        assertEquals(orderId, afterConfirm.getSoldOrderId());
        assertNotNull(afterConfirm.getSoldAt());
        assertEquals(0, bookService.getBookById(barcode).getQuantity());
    }

    @Test
    @DisplayName("(d) updateOrderStatusBySeller hoàn tất đơn -> cộng đúng floor(10%*resale), gọi lại lần 2 không cộng thêm")
    void testSellerCompleteOrderRewardsConsignorIdempotently() throws Exception {
        String consignor = helper.createTestUser("cons_6d", 1_000L);
        String buyer = helper.createTestUser("buyer_6d", 0L);
        int resalePrice = 75_555; // floor(10% * 75_555) = 7_555
        long expectedReward = resalePrice / BookCoinPolicy.CONSIGNMENT_REWARD_DIVISOR;
        long usedBookId = submitAndApprove(consignor, 150_000, resalePrice);
        String barcode = BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + usedBookId;

        Book book = bookService.getBookById(barcode);
        String orderId = orderService.createOrder(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                resalePrice,
                null,
                "T_Dia chi giao",
                "COD"
        );
        helper.trackOrderId(orderId);

        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.CONFIRMED.name(), null));
        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.SHIPPING.name(), null));
        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.COMPLETED.name(), null));

        long expectedBalanceAfter = 1_000L + expectedReward;
        assertEquals(expectedBalanceAfter, bookCoinService.getBalance(consignor));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.CONSIGN_REWARD.name(), String.valueOf(usedBookId)));

        List<CoinTransaction> history = bookCoinService.getHistory(consignor, 10, 0);
        assertEquals(1, history.size());
        assertEquals(expectedReward, history.get(0).getAmount());
        assertEquals(expectedBalanceAfter, history.get(0).getBalanceAfter());
        assertEquals(orderId, history.get(0).getOrderId());

        // Gọi hoàn tất lần 2 -> không cập nhật/cộng thêm
        assertThrows(StoreException.class,
                () -> orderService.updateOrderStatusBySeller(orderId, OrderStatus.COMPLETED.name(), null));
        assertEquals(expectedBalanceAfter, bookCoinService.getBalance(consignor));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.CONSIGN_REWARD.name(), String.valueOf(usedBookId)));
    }

    @Test
    @DisplayName("(e) checkAndAutoCompleteOrders với đơn SHIPPING quá 3 ngày -> cộng đúng 1 lần, chạy lại không cộng thêm")
    void testCheckAndAutoCompleteOrdersRewardsOnce() throws Exception {
        String consignor = helper.createTestUser("cons_6e", 0L);
        String buyer = helper.createTestUser("buyer_6e", 0L);
        int resalePrice = 82_009; // floor = 8_200
        long expectedReward = resalePrice / BookCoinPolicy.CONSIGNMENT_REWARD_DIVISOR;
        long usedBookId = submitAndApprove(consignor, 140_000, resalePrice);
        String barcode = BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + usedBookId;

        Book book = bookService.getBookById(barcode);
        String orderId = orderService.createOrder(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                resalePrice,
                null,
                "T_Dia chi auto complete",
                "COD"
        );
        helper.trackOrderId(orderId);

        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.CONFIRMED.name(), null));
        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.SHIPPING.name(), null));
        backdateShippedAtDays(orderId, 4);

        // Gọi trực tiếp trên đơn thử để tránh xử lý các đơn không thuộc test này
        OrderServiceImpl orderServiceImpl = (OrderServiceImpl) orderService;
        assertTrue(orderServiceImpl.autoCompleteSingleOrder(orderId));

        Order updated = orderService.getOrderById(orderId);
        assertEquals(OrderStatus.COMPLETED.name(), updated.getStatus());
        assertEquals(expectedReward, bookCoinService.getBalance(consignor));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.CONSIGN_REWARD.name(), String.valueOf(usedBookId)));

        // Chạy lại -> không cộng lại
        assertFalse(orderServiceImpl.autoCompleteSingleOrder(orderId));
        assertEquals(expectedReward, bookCoinService.getBalance(consignor));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.CONSIGN_REWARD.name(), String.valueOf(usedBookId)));
    }

    @Test
    @DisplayName("(f) Đơn gồm 2 sách ký gửi của 2 người ký gửi khác nhau -> cả 2 nhận đúng thưởng")
    void testOrderWithTwoConsignedBooksRewardsBothConsignors() throws Exception {
        String consignor1 = helper.createTestUser("cons1_6f", 500L);
        String consignor2 = helper.createTestUser("cons2_6f", 2_000L);
        String buyer = helper.createTestUser("buyer_6f", 0L);

        long ub1 = submitAndApprove(consignor1, 100_000, 45_000); // reward = 4_500
        long ub2 = submitAndApprove(consignor2, 160_000, 99_999); // reward = 9_999
        Book b1 = bookService.getBookById(BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + ub1);
        Book b2 = bookService.getBookById(BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + ub2);

        String orderId = orderService.createOrder(
                buyer,
                Arrays.asList(new Cart(b1, 1), new Cart(b2, 1)),
                45_000.0 + 99_999.0,
                null,
                "T_Dia chi 2 sach",
                "COD"
        );
        helper.trackOrderId(orderId);

        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.CONFIRMED.name(), null));
        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.SHIPPING.name(), null));
        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.COMPLETED.name(), null));

        assertEquals(500L + 4_500L, bookCoinService.getBalance(consignor1));
        assertEquals(2_000L + 9_999L, bookCoinService.getBalance(consignor2));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.CONSIGN_REWARD.name(), String.valueOf(ub1)));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.CONSIGN_REWARD.name(), String.valueOf(ub2)));
    }

    @Test
    @DisplayName("(g) Đơn chỉ có sách thường -> không tạo coin_transactions, không lỗi")
    void testRegularBookOnlyOrderDoesNotCreateCoinTransactions() throws Exception {
        String buyer = helper.createTestUser("buyer_6g", 0L);
        String regularBarcode = createRegularBook(3);
        Book regBook = bookService.getBookById(regularBarcode);

        String orderId = orderService.createOrder(
                buyer,
                Collections.singletonList(new Cart(regBook, 2)),
                160_000.0,
                null,
                "T_Dia chi sach thuong",
                "COD"
        );
        helper.trackOrderId(orderId);

        assertEquals(1, bookService.getBookById(regularBarcode).getQuantity());
        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.CONFIRMED.name(), null));
        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.SHIPPING.name(), null));
        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.COMPLETED.name(), null));

        assertEquals(0L, bookCoinService.getBalance(buyer));
        assertEquals(0, countCoinTxForOrder(orderId));
    }

    private long submitAndApprove(String consignor, int originalPrice, int resalePrice) throws Exception {
        long id = consignmentService.submit(
                consignor,
                "T_Sach ky gui lifecycle",
                "T_Tac gia",
                "NXB Test",
                "Mo ta sach cu",
                originalPrice,
                resalePrice,
                85,
                Arrays.asList("T_img_life.jpg")
        );
        helper.trackUsedBookId(id);
        assertTrue(consignmentService.approve(id, "T_admin"));
        return id;
    }

    private String createRegularBook(int qty) throws Exception {
        String barcode = ConsignmentTestHelper.uniqueName("REG_L");
        helper.trackBarcode(barcode);
        String sql = "INSERT INTO books (barcode, name, author, price, quantity, status)"
                + " VALUES (?, 'T_Regular Lifecycle Book', 'T_Author', 80000, ?, 'ACTIVE')";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, barcode);
            ps.setInt(2, qty);
            ps.executeUpdate();
        }
        return barcode;
    }

    @Test
    @DisplayName("(g) PayOS đơn PENDING bị từ chối tạo vận đơn GHN, trạng thái không đổi")
    void testPayOsPendingOrderBlocksGhnCreation() throws Exception {
        String consignor = helper.createTestUser("cons_7g", 0L);
        String buyer = helper.createTestUser("buyer_7g", 0L);
        long usedBookId = submitAndApprove(consignor, 100_000, 60_000);
        Book book = bookService.getBookById(BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + usedBookId);

        long orderCode = 999_000_000_000L + ThreadLocalRandom.current().nextInt(1_000_000);
        String orderId = orderService.createOrderWithCode(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                60_000.0,
                null,
                "T_Dia chi payos ghn block",
                "PAYOS",
                orderCode
        );
        helper.trackOrderId(orderId);

        // Đơn PayOS PENDING: createGHNOrderForSeller phải ném StoreException trước khi gọi API GHN
        StoreException ex = assertThrows(StoreException.class,
                () -> orderService.createGHNOrderForSeller(orderId));
        assertTrue(ex.getMessage().contains("chưa thanh toán"),
                "Thông báo lỗi phải chứa 'chưa thanh toán', thực tế: " + ex.getMessage());

        // Trạng thái đơn vẫn PENDING, không bị tự động nâng lên CONFIRMED
        Order stillPending = orderService.getOrderById(orderId);
        assertEquals(OrderStatus.PENDING.name(), stillPending.getStatus(),
                "Đơn PayOS PENDING không được bị nâng lên CONFIRMED");
    }

    @Test
    @DisplayName("(h-a) PayOS PENDING: updateOrderStatusBySeller -> CONFIRMED ném StoreException, đơn vẫn PENDING")
    void testPayOsPendingBlockedFromSellerConfirm() throws Exception {
        String consignor = helper.createTestUser("cons_8ha", 0L);
        String buyer = helper.createTestUser("buyer_8ha", 0L);
        long usedBookId = submitAndApprove(consignor, 100_000, 55_000);
        Book book = bookService.getBookById(BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + usedBookId);

        long orderCode = 888_000_000_000L + ThreadLocalRandom.current().nextInt(1_000_000);
        String orderId = orderService.createOrderWithCode(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                55_000.0,
                null,
                "T_Dia chi payos block confirm",
                "PAYOS",
                orderCode
        );
        helper.trackOrderId(orderId);

        // Người bán không được phép nâng PayOS PENDING -> CONFIRMED
        StoreException ex = assertThrows(StoreException.class,
                () -> orderService.updateOrderStatusBySeller(orderId, OrderStatus.CONFIRMED.name(), null));
        assertTrue(ex.getMessage().contains("chưa thanh toán"),
                "Thông báo phải chứa 'chưa thanh toán', thực tế: " + ex.getMessage());

        // Trạng thái không đổi
        Order still = orderService.getOrderById(orderId);
        assertEquals(OrderStatus.PENDING.name(), still.getStatus(),
                "Đơn PayOS PENDING phải ở nguyên PENDING sau khi bị từ chối");
    }

    @Test
    @DisplayName("(h-b) COD PENDING: updateOrderStatusBySeller -> CONFIRMED vẫn hoạt động bình thường")
    void testCodPendingCanBeConfirmedBySeller() throws Exception {
        String consignor = helper.createTestUser("cons_8hb", 0L);
        String buyer = helper.createTestUser("buyer_8hb", 0L);
        long usedBookId = submitAndApprove(consignor, 90_000, 48_000);
        Book book = bookService.getBookById(BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + usedBookId);

        String orderId = orderService.createOrder(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                48_000.0,
                null,
                "T_Dia chi cod confirm",
                "COD"
        );
        helper.trackOrderId(orderId);

        // Đơn COD: người bán được phép nâng PENDING -> CONFIRMED
        boolean ok = orderService.updateOrderStatusBySeller(orderId, OrderStatus.CONFIRMED.name(), null);
        assertTrue(ok, "COD PENDING phải chuyển được sang CONFIRMED");

        Order confirmed = orderService.getOrderById(orderId);
        assertEquals(OrderStatus.CONFIRMED.name(), confirmed.getStatus(),
                "Đơn COD phải ở CONFIRMED sau khi xác nhận");
    }

    private void backdateShippedAtDays(String orderId, int days) throws Exception {
        String sql = "UPDATE orders SET shipped_at = DATE_SUB(CURRENT_TIMESTAMP, INTERVAL ? DAY) WHERE order_id = ?";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, days);
            ps.setString(2, orderId);
            ps.executeUpdate();
        }
    }

    private int countCoinTxForOrder(String orderId) throws Exception {
        String sql = "SELECT COUNT(*) FROM coin_transactions WHERE order_id = ? OR ref_id = ?";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, orderId);
            ps.setString(2, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }
}
