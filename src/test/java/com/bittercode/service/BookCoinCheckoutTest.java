package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.constant.BookCoinPolicy;
import com.bittercode.model.Book;
import com.bittercode.model.Cart;
import com.bittercode.model.CoinTransactionType;
import com.bittercode.model.Order;
import com.bittercode.model.OrderStatus;
import com.bittercode.model.StoreException;
import com.bittercode.service.impl.BookCoinServiceImpl;
import com.bittercode.service.impl.BookServiceImpl;
import com.bittercode.service.impl.OrderServiceImpl;
import com.bittercode.util.DBUtil;
import servlets.CreateQRPaymentServlet;

/**
 * Kiểm thử tích hợp Giai đoạn 8A-1: trừ Book Coins khi tạo đơn (COD/PayOS)
 * và hoàn coin khi hủy đơn trong cùng transaction.
 */
class BookCoinCheckoutTest {

    private OrderService orderService;
    private BookCoinService bookCoinService;
    private BookService bookService;
    private ConsignmentTestHelper helper;

    @BeforeEach
    void setUp() {
        orderService = new OrderServiceImpl();
        bookCoinService = new BookCoinServiceImpl();
        bookService = new BookServiceImpl();
        helper = new ConsignmentTestHelper();
    }

    @AfterEach
    void tearDown() {
        helper.cleanup();
    }

    @Test
    @DisplayName("(a) createOrder (COD) với coin hợp lệ: coins_used, total_amount, số dư và ORDER_REDEEM đúng")
    void testCreateOrderCodWithValidCoins() throws Exception {
        String buyer = helper.createTestUser("buyer_8a", 80_000L);
        String barcode = createRegularBook("8A_A", 100_000, 3);
        Book book = bookService.getBookById(barcode);

        String orderId = orderService.createOrder(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                100_000.0,
                null,
                "T_Dia chi COD coin",
                "COD",
                40_000L
        );
        helper.trackOrderId(orderId);

        Order order = orderService.getOrderById(orderId);
        assertNotNull(order);
        assertEquals(40_000L, order.getCoinsUsed());
        assertEquals(60_000.0, order.getTotalAmount(), 0.01);
        assertEquals(1, order.getItems().size());
        assertEquals(100_000.0, order.getItems().get(0).getAmount(), 0.01);
        assertEquals(40_000L, bookCoinService.getBalance(buyer));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.ORDER_REDEEM.name(), orderId));
    }

    @Test
    @DisplayName("(b) Dùng coin vượt mức tối đa 50%: ném COIN_LIMIT_EXCEEDED, không tạo đơn, giữ nguyên số dư và kho")
    void testCreateOrderCoinExceedsPolicyLimit() throws Exception {
        String buyer = helper.createTestUser("buyer_8b", 200_000L);
        String barcode = createRegularBook("8A_B", 100_000, 3);
        Book book = bookService.getBookById(barcode);

        StoreException ex = assertThrows(StoreException.class, () -> orderService.createOrder(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                100_000.0,
                null,
                "T_Dia chi vuot han muc",
                "COD",
                60_000L
        ));
        assertEquals(BookCoinPolicy.ERR_COIN_LIMIT_EXCEEDED, ex.getErrorCode());
        assertTrue(ex.getErrorMessage().contains("50.000"));
        assertEquals(0, countOrdersForUser(buyer));
        assertEquals(200_000L, bookCoinService.getBalance(buyer));
        assertEquals(0, countCoinTxForUser(buyer));
        assertEquals(3, bookService.getBookById(barcode).getQuantity());
    }

    @Test
    @DisplayName("(c) Dùng coin vượt số dư hiện có: bị từ chối, không tạo đơn, số dư không đổi")
    void testCreateOrderCoinExceedsBalance() throws Exception {
        String buyer = helper.createTestUser("buyer_8c", 10_000L);
        String barcode = createRegularBook("8A_C", 100_000, 2);
        Book book = bookService.getBookById(barcode);

        StoreException ex = assertThrows(StoreException.class, () -> orderService.createOrder(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                100_000.0,
                null,
                "T_Dia chi vuot so du",
                "COD",
                20_000L
        ));
        assertNotNull(ex.getErrorCode());
        assertEquals(0, countOrdersForUser(buyer));
        assertEquals(10_000L, bookCoinService.getBalance(buyer));
        assertEquals(0, countCoinTxForUser(buyer));
        assertEquals(2, bookService.getBookById(barcode).getQuantity());
    }

    @Test
    @DisplayName("(d) createOrderWithCode (PayOS) với coin hợp lệ: coins_used, total_amount, số dư và ORDER_REDEEM đúng")
    void testCreateOrderPayOsWithValidCoins() throws Exception {
        String buyer = helper.createTestUser("buyer_8d", 60_000L);
        String barcode = createRegularBook("8A_D", 100_000, 2);
        Book book = bookService.getBookById(barcode);
        long orderCode = 777_000_000_000L + ThreadLocalRandom.current().nextInt(1_000_000);

        String orderId = orderService.createOrderWithCode(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                100_000.0,
                null,
                "T_Dia chi PayOS coin",
                "PAYOS",
                orderCode,
                30_000L
        );
        helper.trackOrderId(orderId);

        Order order = orderService.getOrderById(orderId);
        assertNotNull(order);
        assertEquals(30_000L, order.getCoinsUsed());
        assertEquals(70_000.0, order.getTotalAmount(), 0.01);
        assertEquals(30_000L, bookCoinService.getBalance(buyer));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.ORDER_REDEEM.name(), orderId));
    }

    @Test
    @DisplayName("(e) cancelOrderByCustomer đơn đã dùng coin (kể cả PayOS PENDING chưa trừ kho): hoàn coin 1 lần, gọi lại không cộng thêm")
    void testCancelOrderByCustomerRefundsCoinsIdempotently() throws Exception {
        String buyer = helper.createTestUser("buyer_8e", 50_000L);
        String barcode = createRegularBook("8A_E", 100_000, 2);
        Book book = bookService.getBookById(barcode);
        long orderCode = 778_000_000_000L + ThreadLocalRandom.current().nextInt(1_000_000);

        String orderId = orderService.createOrderWithCode(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                100_000.0,
                null,
                "T_Dia chi huy don coin",
                "PAYOS",
                orderCode,
                25_000L
        );
        helper.trackOrderId(orderId);
        assertEquals(25_000L, bookCoinService.getBalance(buyer));

        // PayOS PENDING (stock_deducted = 0) vẫn phải được hoàn coin
        assertTrue(orderService.cancelOrderByCustomer(orderId, buyer, "T_Khach doi y"));
        assertEquals(50_000L, bookCoinService.getBalance(buyer));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.ORDER_REFUND.name(), orderId));

        // Gọi hủy/hoàn lần 2 phải an toàn và không hoàn thêm
        assertThrows(StoreException.class,
                () -> orderService.cancelOrderByCustomer(orderId, buyer, "T_Huy lan 2"));
        try (Connection con = DBUtil.getConnection()) {
            con.setAutoCommit(false);
            assertFalse(bookCoinService.refundForOrder(con, orderId));
            con.commit();
        }
        assertEquals(50_000L, bookCoinService.getBalance(buyer));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.ORDER_REFUND.name(), orderId));
    }

    @Test
    @DisplayName("(f) Người bán hủy đơn PayOS đã CONFIRMED có dùng coin: hoàn coin và hoàn kho đúng")
    void testSellerCancelConfirmedPayOsOrderRefundsCoins() throws Exception {
        String buyer = helper.createTestUser("buyer_8f", 50_000L);
        String barcode = createRegularBook("8A_F", 100_000, 2);
        Book book = bookService.getBookById(barcode);
        long orderCode = 779_000_000_000L + ThreadLocalRandom.current().nextInt(1_000_000);

        String orderId = orderService.createOrderWithCode(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                100_000.0,
                null,
                "T_Dia chi seller cancel PayOS",
                "PAYOS",
                orderCode,
                25_000L
        );
        helper.trackOrderId(orderId);
        assertTrue(orderService.confirmPaymentAndDeductStock(orderCode));
        assertEquals(1, bookService.getBookById(barcode).getQuantity());
        assertEquals(25_000L, bookCoinService.getBalance(buyer));

        assertTrue(orderService.updateOrderStatusBySeller(orderId, OrderStatus.CANCELLED.name(), "T_Het hang"));
        Order cancelled = orderService.getOrderById(orderId);
        assertEquals(OrderStatus.CANCELLED.name(), cancelled.getStatus());
        assertEquals(50_000L, bookCoinService.getBalance(buyer));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.ORDER_REFUND.name(), orderId));
        assertEquals(2, bookService.getBookById(barcode).getQuantity());
    }

    @Test
    @DisplayName("(g) Đơn không dùng coin: không phát sinh dòng ledger, số dư không đổi")
    void testOrderWithoutCoinsCreatesNoLedger() throws Exception {
        String buyer = helper.createTestUser("buyer_8g", 30_000L);
        String barcode = createRegularBook("8A_G", 80_000, 2);
        Book book = bookService.getBookById(barcode);

        String orderId = orderService.createOrder(
                buyer,
                Collections.singletonList(new Cart(book, 1)),
                80_000.0,
                null,
                "T_Dia chi khong coin",
                "COD",
                0L
        );
        helper.trackOrderId(orderId);

        Order order = orderService.getOrderById(orderId);
        assertEquals(0L, order.getCoinsUsed());
        assertEquals(80_000.0, order.getTotalAmount(), 0.01);
        assertEquals(30_000L, bookCoinService.getBalance(buyer));
        assertEquals(0, countCoinTxForUser(buyer));
    }

    @Test
    @DisplayName("(h) Hai createOrder đồng thời với số dư chỉ đủ 1 đơn: đúng 1 đơn thành công, số dư không âm")
    void testConcurrentCreateOrderAllowsOnlyOneRedemption() throws Exception {
        String buyer = helper.createTestUser("buyer_8h", 50_000L);
        String barcode1 = createRegularBook("8A_H1", 100_000, 5);
        String barcode2 = createRegularBook("8A_H2", 100_000, 5);
        Book book1 = bookService.getBookById(barcode1);
        Book book2 = bookService.getBookById(barcode2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        try {
            Future<String> f1 = pool.submit(() -> runConcurrentOrder(buyer, book1, ready, start));
            Future<String> f2 = pool.submit(() -> runConcurrentOrder(buyer, book2, ready, start));

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            String ord1 = f1.get(20, TimeUnit.SECONDS);
            String ord2 = f2.get(20, TimeUnit.SECONDS);
            if (ord1 != null) helper.trackOrderId(ord1);
            if (ord2 != null) helper.trackOrderId(ord2);

            boolean oneSucceeded = (ord1 != null) ^ (ord2 != null);
            assertTrue(oneSucceeded, "Phải có đúng 1 đơn thành công và 1 đơn bị từ chối");
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, countOrdersForUser(buyer));
        assertEquals(0L, bookCoinService.getBalance(buyer));
        assertEquals(1, countCoinTxForUser(buyer));
        int totalRemainingStock = bookService.getBookById(barcode1).getQuantity()
                + bookService.getBookById(barcode2).getQuantity();
        assertEquals(9, totalRemainingStock);
    }

    @Test
    @DisplayName("(i) Hàm thuần calculateGhnInsuranceValue và buildPayOsItemsJson tính đúng cả khi có/không dùng coin")
    void testPureHelpersInsuranceAndPayOsItems() {
        Order coinOrder = new Order();
        coinOrder.setTotalAmount(60_000.0);
        coinOrder.setCoinsUsed(40_000L);
        assertEquals(100_000, OrderServiceImpl.calculateGhnInsuranceValue(coinOrder));
        assertEquals(80_000, OrderServiceImpl.calculateGhnInsuranceValue(80_000.0, 0L));

        Book b1 = new Book();
        b1.setName("Sách \"A\"");
        b1.setPrice(60_000);
        Book b2 = new Book();
        b2.setName("Sách B");
        b2.setPrice(40_000);

        String itemsWithCoins = CreateQRPaymentServlet.buildPayOsItemsJson(
                "ORD12345", 30_000L, 70_000, Arrays.asList(new Cart(b1, 1), new Cart(b2, 1)));
        assertEquals("[{\"name\":\"Đơn hàng ORD12345\",\"quantity\":1,\"price\":70000}]", itemsWithCoins);

        String itemsNoCoins = CreateQRPaymentServlet.buildPayOsItemsJson(
                "ORD12345", 0L, 100_000, Arrays.asList(new Cart(b1, 1), new Cart(b2, 1)));
        assertEquals("[{\"name\":\"Sách \\\"A\\\"\",\"quantity\":1,\"price\":60000},{\"name\":\"Sách B\",\"quantity\":1,\"price\":40000}]",
                itemsNoCoins);
    }

    @Test
    @DisplayName("(j) cancelOrderBySystem hủy đơn PayOS PENDING mồ côi (có coin và không coin) bằng SYSTEM")
    void testCancelOrderBySystemRefundsCoinAndCancelsOrphan() throws Exception {
        String buyer = helper.createTestUser("buyer_8j", 50_000L);
        String barcode = createRegularBook("8A_J", 100_000, 2);
        Book book = bookService.getBookById(barcode);

        long codeWithCoin = 780_000_000_000L + ThreadLocalRandom.current().nextInt(1_000_000);
        String ordWithCoin = orderService.createOrderWithCode(
                buyer, Collections.singletonList(new Cart(book, 1)), 100_000.0,
                null, "T_Addr system cancel", "PAYOS", codeWithCoin, 20_000L);
        helper.trackOrderId(ordWithCoin);
        assertEquals(30_000L, bookCoinService.getBalance(buyer));

        assertTrue(orderService.cancelOrderBySystem(ordWithCoin, "Không tạo được liên kết thanh toán"));
        Order cancelledWithCoin = orderService.getOrderById(ordWithCoin);
        assertEquals(OrderStatus.CANCELLED.name(), cancelledWithCoin.getStatus());
        assertEquals("SYSTEM", cancelledWithCoin.getCancelledBy());
        assertEquals("Không tạo được liên kết thanh toán", cancelledWithCoin.getCancelReason());
        assertEquals(50_000L, bookCoinService.getBalance(buyer));
        assertEquals(1, helper.countLedgerRows(CoinTransactionType.ORDER_REFUND.name(), ordWithCoin));

        long codeNoCoin = 781_000_000_000L + ThreadLocalRandom.current().nextInt(1_000_000);
        String ordNoCoin = orderService.createOrderWithCode(
                buyer, Collections.singletonList(new Cart(book, 1)), 100_000.0,
                null, "T_Addr system cancel no coin", "PAYOS", codeNoCoin, 0L);
        helper.trackOrderId(ordNoCoin);

        assertTrue(orderService.cancelOrderBySystem(ordNoCoin, "Không tạo được liên kết thanh toán"));
        Order cancelledNoCoin = orderService.getOrderById(ordNoCoin);
        assertEquals(OrderStatus.CANCELLED.name(), cancelledNoCoin.getStatus());
        assertEquals("SYSTEM", cancelledNoCoin.getCancelledBy());
        assertEquals(0, helper.countLedgerRows(CoinTransactionType.ORDER_REFUND.name(), ordNoCoin));
    }

    private String runConcurrentOrder(String buyer, Book book, CountDownLatch ready, CountDownLatch start)
            throws Exception {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            return null;
        }
        try {
            return orderService.createOrder(
                    buyer,
                    Collections.singletonList(new Cart(book, 1)),
                    book.getPrice(),
                    null,
                    "T_Concurrent Addr",
                    "COD",
                    50_000L
            );
        } catch (StoreException se) {
            return null;
        }
    }

    private String createRegularBook(String tag, int price, int qty) throws Exception {
        String barcode = ConsignmentTestHelper.uniqueName(tag);
        helper.trackBarcode(barcode);
        String sql = "INSERT INTO books (barcode, name, author, price, quantity, status)"
                + " VALUES (?, 'T_Book Checkout Coin', 'T_Author', ?, ?, 'ACTIVE')";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, barcode);
            ps.setInt(2, price);
            ps.setInt(3, qty);
            ps.executeUpdate();
        }
        return barcode;
    }

    private int countOrdersForUser(String username) throws Exception {
        String sql = "SELECT COUNT(*) FROM orders WHERE username = ?";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private int countCoinTxForUser(String username) throws Exception {
        String sql = "SELECT COUNT(*) FROM coin_transactions WHERE username = ?";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }
}
