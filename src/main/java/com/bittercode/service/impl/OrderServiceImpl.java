package com.bittercode.service.impl;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.bittercode.constant.BookCoinPolicy;
import com.bittercode.constant.ResponseCode;
import com.bittercode.constant.db.BooksDBConstants;
import com.bittercode.constant.db.ConsignmentDBConstants;
import com.bittercode.constant.db.UsersDBConstants;
import com.bittercode.model.Cart;
import com.bittercode.model.ConsignmentStatus;
import com.bittercode.model.Order;
import com.bittercode.model.OrderDetail;
import com.bittercode.model.OrderStatus;
import com.bittercode.model.StoreException;
import com.bittercode.service.AdminNotificationService;
import com.bittercode.service.BookCoinService;
import com.bittercode.service.ConsignmentService;
import com.bittercode.service.OrderService;
import com.bittercode.service.impl.AdminNotificationServiceImpl;
import com.bittercode.util.DBUtil;
import com.bittercode.util.GHNClient;
import com.bittercode.util.OrderEmailService;
import com.bittercode.util.PayOSConfig;

import java.util.logging.Level;
import java.util.logging.Logger;
public class OrderServiceImpl implements OrderService {
    private static final Logger LOGGER = Logger.getLogger(OrderServiceImpl.class.getName());
    private static final AtomicInteger ORDER_SEQ = new AtomicInteger(0);

    private static volatile boolean orderCodeChecked = false;
    private static volatile boolean ghnSchemaChecked = false;
    private final ConsignmentService consignmentService = new ConsignmentServiceImpl();
    private final BookCoinService bookCoinService = new BookCoinServiceImpl();
    private final AdminNotificationService adminNotificationService = new AdminNotificationServiceImpl();

    private void ensureGhnSchema(Connection con) {
        if (ghnSchemaChecked) return;
        synchronized (OrderServiceImpl.class) {
            if (ghnSchemaChecked) return;
            String[] alterStatements = {
                "ALTER TABLE orders ADD COLUMN receiver_name VARCHAR(150) NULL",
                "ALTER TABLE orders ADD COLUMN receiver_phone VARCHAR(20) NULL",
                "ALTER TABLE orders ADD COLUMN to_province_id INT NULL",
                "ALTER TABLE orders ADD COLUMN to_district_id INT NULL",
                "ALTER TABLE orders ADD COLUMN to_ward_code VARCHAR(30) NULL",
                "ALTER TABLE orders ADD COLUMN shipping_fee DECIMAL(12,2) DEFAULT 0",
                "ALTER TABLE orders ADD COLUMN ghn_order_code VARCHAR(50) UNIQUE NULL",
                "ALTER TABLE orders ADD COLUMN ghn_status VARCHAR(50) NULL",
                "ALTER TABLE orders ADD COLUMN ghn_updated_at TIMESTAMP NULL"
            };
            for (String sql : alterStatements) {
                try (PreparedStatement ps = con.prepareStatement(sql)) {
                    ps.executeUpdate();
                } catch (SQLException ignored) {
                    // Column already exists
                }
            }
            try (PreparedStatement ps = con.prepareStatement(
                    "CREATE TABLE IF NOT EXISTS ghn_webhook_logs (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                    "ghn_order_code VARCHAR(50) NOT NULL, " +
                    "ghn_status VARCHAR(50) NOT NULL, " +
                    "event_time VARCHAR(64) NULL, " +
                    "raw_payload TEXT NULL, " +
                    "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)")) {
                ps.executeUpdate();
            } catch (SQLException ignored) {
            }
            ghnSchemaChecked = true;
        }
    }

    private void ensureOrderCodeColumn(Connection con) {
        if (orderCodeChecked) return;
        synchronized (OrderServiceImpl.class) {
            if (orderCodeChecked) return;
            try (PreparedStatement ps = con.prepareStatement(
                    "ALTER TABLE orders ADD COLUMN order_code BIGINT UNIQUE NULL")) {
                ps.executeUpdate();
            } catch (SQLException ignored) {
                // Column already exists or another thread created it
            }
            orderCodeChecked = true;
        }
    }

    @Override
    public String createOrderWithCode(String username, List<Cart> cartItems, double totalAmount,
                                      String shippingEmail, String shippingAddress, String paymentMethod,
                                      long orderCode) throws StoreException {
        return createOrderWithCode(username, cartItems, totalAmount, shippingEmail, shippingAddress, paymentMethod, orderCode, 0L);
    }

    @Override
    public String createOrderWithCode(String username, List<Cart> cartItems, double totalAmount,
                                      String shippingEmail, String shippingAddress, String paymentMethod,
                                      long orderCode, long coinsToUse) throws StoreException {
        if (coinsToUse < 0) {
            throw new StoreException(400, BookCoinPolicy.ERR_VALIDATION, "Số Book Coins sử dụng không được âm.");
        }
        String insertOrderQuery = "INSERT INTO orders (order_id, order_code, username, total_amount, coins_used, status, shipping_email, shipping_address, payment_method) " +
                                  "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String insertDetailQuery = "INSERT INTO order_details (order_id, book_barcode, quantity, amount) VALUES (?, ?, ?, ?)";

        try (Connection con = DBUtil.getConnection()) {
            ensureOrderCodeColumn(con);
            String orderId = "ORD" + orderCode;
            String validUsername = resolveUsername(con, username);
            try {
                con.setAutoCommit(false);

                consignmentService.assertUsedBooksPurchasable(con, validUsername, toPurchaseLines(cartItems));
                CoinOrderCalculation coinCalc = prepareCoinRedemption(con, validUsername, cartItems, totalAmount, coinsToUse);

                try (PreparedStatement psOrder = con.prepareStatement(insertOrderQuery)) {
                    psOrder.setString(1, orderId);
                    psOrder.setLong(2, orderCode);
                    psOrder.setString(3, validUsername);
                    psOrder.setDouble(4, coinCalc.finalTotalAmount);
                    psOrder.setInt(5, (int) coinCalc.coinsUsed);
                    psOrder.setString(6, OrderStatus.PENDING.name());
                    psOrder.setString(7, normalizeOptionalValue(shippingEmail));
                    psOrder.setString(8, normalizeOptionalValue(shippingAddress));
                    psOrder.setString(9, normalizeOptionalValue(paymentMethod));
                    psOrder.executeUpdate();
                }

                try (PreparedStatement psDetail = con.prepareStatement(insertDetailQuery)) {
                    for (Cart cart : cartItems) {
                        psDetail.setString(1, orderId);
                        psDetail.setString(2, cart.getBook().getBarcode());
                        psDetail.setInt(3, cart.getQuantity());
                        psDetail.setDouble(4, cart.getBook().getPrice() * cart.getQuantity());
                        psDetail.addBatch();
                    }
                    psDetail.executeBatch();
                }

                applyCoinRedemptionOrThrow(con, validUsername, orderId, coinCalc.coinsUsed);

                con.commit();
                return orderId;
            } catch (StoreException se) {
                rollbackQuietly(con);
                throw se;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, e.getMessage(), e);
                throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
            } finally {
                restoreAutoCommitQuietly(con);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public Order getOrderByOrderCode(long orderCode) throws StoreException {
        String query = "SELECT * FROM orders WHERE order_code = ?";
        try (Connection con = DBUtil.getConnection()) {
            ensureOrderCodeColumn(con);
            try (PreparedStatement ps = con.prepareStatement(query)) {
                ps.setLong(1, orderCode);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        Order order = mapOrder(rs);
                        order.setItems(getOrderDetailsByOrderId(order.getOrderId(), con));
                        return order;
                    }
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
        return null;
    }

    @Override
    public boolean confirmPaymentAndDeductStock(long orderCode) throws StoreException {
        String lockOrderSql = "SELECT order_id, status, total_amount FROM orders WHERE order_code = ? FOR UPDATE";
        String updateOrderSql = "UPDATE orders SET status = 'CONFIRMED', stock_deducted = 1 WHERE order_id = ? AND status = 'PENDING'";
        String updateStockSql = "UPDATE books SET quantity = GREATEST(0, quantity - ?) WHERE barcode = ?";

        String confirmedOrderId = null;
        try (Connection con = DBUtil.getConnection()) {
            ensureOrderCodeColumn(con);
            try {
                con.setAutoCommit(false);

                String orderId;
                String lockedStatus;
                double totalAmount;
                try (PreparedStatement psLock = con.prepareStatement(lockOrderSql)) {
                    psLock.setLong(1, orderCode);
                    try (ResultSet rs = psLock.executeQuery()) {
                        if (!rs.next()) {
                            con.rollback();
                            return false;
                        }
                        orderId = rs.getString("order_id");
                        lockedStatus = rs.getString("status");
                        totalAmount = rs.getDouble("total_amount");
                    }
                }

                // Idempotent: đơn đã được xác nhận hoặc tiến xa hơn
                if (OrderStatus.CONFIRMED.name().equalsIgnoreCase(lockedStatus)
                        || OrderStatus.SHIPPING.name().equalsIgnoreCase(lockedStatus)
                        || OrderStatus.COMPLETED.name().equalsIgnoreCase(lockedStatus)) {
                    con.rollback();
                    return true;
                }

                // Nhánh 3a: Thanh toán đến muộn khi đơn đã EXPIRED hoặc CANCELLED -> tạo thông báo đối soát (chống trùng)
                if (OrderStatus.EXPIRED.name().equalsIgnoreCase(lockedStatus)
                        || OrderStatus.CANCELLED.name().equalsIgnoreCase(lockedStatus)) {
                    String statusDesc = OrderStatus.EXPIRED.name().equalsIgnoreCase(lockedStatus)
                            ? "đơn đã hết hạn" : "đơn đã hủy";
                    String notifMsg = "Đơn hàng " + orderId + " (" + formatVndNumber(Math.round(totalAmount))
                            + " đ) đã thanh toán qua PayOS nhưng " + statusDesc + ", cần hoàn tiền thủ công.";
                    adminNotificationService.createIfNotExists(
                            con, BookCoinPolicy.NOTIF_PAYMENT_RECONCILIATION, orderId, notifMsg);
                    con.commit();
                    return false;
                }

                if (!OrderStatus.PENDING.name().equalsIgnoreCase(lockedStatus)) {
                    con.rollback();
                    return false;
                }

                List<OrderDetail> items = getOrderDetailsByOrderId(orderId, con);

                // Nhánh 3b: Kiểm tra dưới khóa dòng nếu đơn có sách ký gửi nhưng không còn LISTED hoặc hết hàng
                String unavailableConsignmentTitle = findUnavailableConsignedBookTitle(con, items);
                if (unavailableConsignmentTitle != null) {
                    String notifMsg = "Đơn hàng " + orderId + " (" + formatVndNumber(Math.round(totalAmount))
                            + " đ) đã thanh toán qua PayOS nhưng sách ký gửi đã hết (" + unavailableConsignmentTitle
                            + "), cần xử lý/hoàn tiền thủ công.";
                    adminNotificationService.createIfNotExists(
                            con, BookCoinPolicy.NOTIF_PAYMENT_RECONCILIATION, orderId, notifMsg);
                    con.commit();
                    return false;
                }

                int updatedRows;
                try (PreparedStatement psOrder = con.prepareStatement(updateOrderSql)) {
                    psOrder.setString(1, orderId);
                    updatedRows = psOrder.executeUpdate();
                }

                if (updatedRows > 0) {
                    if (items != null && !items.isEmpty()) {
                        try (PreparedStatement psStock = con.prepareStatement(updateStockSql)) {
                            for (OrderDetail item : items) {
                                psStock.setInt(1, item.getQuantity());
                                psStock.setString(2, item.getBookBarcode());
                                psStock.addBatch();
                            }
                            psStock.executeBatch();
                        }
                    }

                    consignmentService.markSoldForOrder(con, orderId);
                    con.commit();
                    confirmedOrderId = orderId;
                } else {
                    con.rollback();
                    return false;
                }
            } catch (StoreException se) {
                rollbackQuietly(con);
                throw se;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, e.getMessage(), e);
                throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
            } finally {
                restoreAutoCommitQuietly(con);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }

        if (confirmedOrderId != null) {
            try {
                Order confirmedOrder = getOrderByOrderCode(orderCode);
                if (confirmedOrder != null) {
                    OrderEmailService.getInstance().sendOrderConfirmationEmail(confirmedOrder);
                }
            } catch (Exception ex) {
                LOGGER.warning("[OrderService] Email notification error: " + ex.getMessage());
            }
            return true;
        }
        return false;
    }

    private String findUnavailableConsignedBookTitle(Connection con, List<OrderDetail> items) throws SQLException {
        if (items == null || items.isEmpty()) {
            return null;
        }
        Map<String, Integer> qtyByBarcode = new TreeMap<>();
        for (OrderDetail item : items) {
            if (item != null && item.getBookBarcode() != null && !item.getBookBarcode().trim().isEmpty()) {
                qtyByBarcode.merge(item.getBookBarcode().trim(), Math.max(1, item.getQuantity()), Integer::sum);
            }
        }
        String lockUsedSql = "SELECT status, title FROM " + ConsignmentDBConstants.TABLE_USED_BOOKS
                + " WHERE book_barcode = ? FOR UPDATE";
        String lockBookSql = "SELECT " + BooksDBConstants.COLUMN_QUANTITY + ", " + BooksDBConstants.COLUMN_NAME
                + " FROM " + BooksDBConstants.TABLE_BOOK
                + " WHERE " + BooksDBConstants.COLUMN_BARCODE + " = ? FOR UPDATE";

        for (Map.Entry<String, Integer> entry : qtyByBarcode.entrySet()) {
            String barcode = entry.getKey();
            int requestedQty = entry.getValue();
            String usedStatus;
            String usedTitle;
            try (PreparedStatement psUsed = con.prepareStatement(lockUsedSql)) {
                psUsed.setString(1, barcode);
                try (ResultSet rs = psUsed.executeQuery()) {
                    if (!rs.next()) {
                        // Không có trong used_books -> sách thường (giữ nguyên hành vi cũ)
                        continue;
                    }
                    usedStatus = rs.getString("status");
                    usedTitle = rs.getString("title");
                }
            }

            boolean bookExists = false;
            int availableQty = 0;
            String bookName = null;
            try (PreparedStatement psBook = con.prepareStatement(lockBookSql)) {
                psBook.setString(1, barcode);
                try (ResultSet rs = psBook.executeQuery()) {
                    if (rs.next()) {
                        bookExists = true;
                        availableQty = rs.getInt(BooksDBConstants.COLUMN_QUANTITY);
                        bookName = rs.getString(BooksDBConstants.COLUMN_NAME);
                    }
                }
            }

            if (!ConsignmentStatus.LISTED.name().equalsIgnoreCase(usedStatus)
                    || !bookExists || availableQty < requestedQty) {
                if (usedTitle != null && !usedTitle.trim().isEmpty()) {
                    return usedTitle.trim();
                }
                if (bookName != null && !bookName.trim().isEmpty()) {
                    return bookName.trim();
                }
                return barcode;
            }
        }
        return null;
    }


    @Override
    public String createOrder(String username, List<Cart> cartItems, double totalAmount) throws StoreException {
        return createOrder(username, cartItems, totalAmount, null, null, null);
    }

    @Override
    public String createOrder(String username, List<Cart> cartItems, double totalAmount,
                              String shippingEmail, String shippingAddress, String paymentMethod) throws StoreException {
        return createOrder(username, cartItems, totalAmount, shippingEmail, shippingAddress, paymentMethod, 0L);
    }

    @Override
    public String createOrder(String username, List<Cart> cartItems, double totalAmount,
                              String shippingEmail, String shippingAddress, String paymentMethod,
                              long coinsToUse) throws StoreException {
        if (cartItems == null || cartItems.isEmpty()) {
            throw new StoreException(400, "EMPTY_CART", "Giỏ hàng trống, không thể tạo đơn hàng.");
        }
        if (coinsToUse < 0) {
            throw new StoreException(400, BookCoinPolicy.ERR_VALIDATION, "Số Book Coins sử dụng không được âm.");
        }
        String orderId = "ORD" + System.currentTimeMillis() + String.format("%03d", ORDER_SEQ.getAndUpdate(n -> (n + 1) % 1000));
        String deductStockSql = "UPDATE books SET quantity = quantity - ? WHERE barcode = ? AND quantity >= ?";
        String insertOrderQuery = "INSERT INTO orders (order_id, username, total_amount, coins_used, status, shipping_email, shipping_address, payment_method, stock_deducted) " +
                                  "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1)";
        String insertDetailQuery = "INSERT INTO order_details (order_id, book_barcode, quantity, amount) VALUES (?, ?, ?, ?)";

        try (Connection con = DBUtil.getConnection()) {
            String validUsername = resolveUsername(con, username);
            try {
                con.setAutoCommit(false);

                consignmentService.assertUsedBooksPurchasable(con, validUsername, toPurchaseLines(cartItems));
                CoinOrderCalculation coinCalc = prepareCoinRedemption(con, validUsername, cartItems, totalAmount, coinsToUse);

                try (PreparedStatement psStock = con.prepareStatement(deductStockSql)) {
                    for (Cart cart : cartItems) {
                        if (cart == null || cart.getBook() == null || cart.getBook().getBarcode() == null
                                || cart.getQuantity() <= 0) {
                            throw new StoreException(400, "BAD_REQUEST", "Thông tin sách trong giỏ hàng không hợp lệ.");
                        }
                        psStock.setInt(1, cart.getQuantity());
                        psStock.setString(2, cart.getBook().getBarcode());
                        psStock.setInt(3, cart.getQuantity());
                        if (psStock.executeUpdate() != 1) {
                            String bookName = cart.getBook().getName() != null
                                    ? cart.getBook().getName()
                                    : cart.getBook().getBarcode();
                            throw new StoreException(409, "OUT_OF_STOCK",
                                    "Sách \"" + bookName + "\" đã hết hàng hoặc không đủ số lượng trong kho.");
                        }
                    }
                }

                try (PreparedStatement psOrder = con.prepareStatement(insertOrderQuery)) {
                    psOrder.setString(1, orderId);
                    psOrder.setString(2, validUsername);
                    psOrder.setDouble(3, coinCalc.finalTotalAmount);
                    psOrder.setInt(4, (int) coinCalc.coinsUsed);
                    psOrder.setString(5, OrderStatus.PENDING.name());
                    psOrder.setString(6, normalizeOptionalValue(shippingEmail));
                    psOrder.setString(7, normalizeOptionalValue(shippingAddress));
                    psOrder.setString(8, normalizeOptionalValue(paymentMethod));
                    psOrder.executeUpdate();
                }

                try (PreparedStatement psDetail = con.prepareStatement(insertDetailQuery)) {
                    for (Cart cart : cartItems) {
                        psDetail.setString(1, orderId);
                        psDetail.setString(2, cart.getBook().getBarcode());
                        psDetail.setInt(3, cart.getQuantity());
                        psDetail.setDouble(4, cart.getBook().getPrice() * cart.getQuantity());
                        psDetail.addBatch();
                    }
                    psDetail.executeBatch();
                }

                applyCoinRedemptionOrThrow(con, validUsername, orderId, coinCalc.coinsUsed);

                consignmentService.markSoldForOrder(con, orderId);

                con.commit();
                return orderId;
            } catch (StoreException se) {
                rollbackQuietly(con);
                throw se;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, e.getMessage(), e);
                throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
            } finally {
                restoreAutoCommitQuietly(con);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public Order getOrderById(String orderId) throws StoreException {
        String query = "SELECT * FROM orders WHERE order_id = ?";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(query)) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    Order order = mapOrder(rs);
                    order.setItems(getOrderDetailsByOrderId(orderId, con));
                    return order;
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
        return null;
    }

    @Override
    public List<Order> getOrdersByUsername(String username) throws StoreException {
        return getOrdersByUsername(username, null);
    }

    @Override
    public List<Order> getOrdersByUsername(String username, String statusFilter) throws StoreException {
        checkAndAutoCompleteOrders();

        List<Order> orders = new ArrayList<>();
        StringBuilder query = new StringBuilder("SELECT * FROM orders WHERE username = ? ");
        if (statusFilter != null && !statusFilter.trim().isEmpty() && !"ALL".equalsIgnoreCase(statusFilter)) {
            query.append("AND status = ? ");
        }
        query.append("ORDER BY order_date DESC");

        try (Connection con = DBUtil.getConnection()) {
            String validUsername = resolveUsername(con, username);
            try (PreparedStatement ps = con.prepareStatement(query.toString())) {
                ps.setString(1, validUsername);
                if (statusFilter != null && !statusFilter.trim().isEmpty() && !"ALL".equalsIgnoreCase(statusFilter)) {
                    ps.setString(2, statusFilter.trim().toUpperCase());
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Order order = mapOrder(rs);
                        order.setItems(getOrderDetailsByOrderId(order.getOrderId(), con));
                        orders.add(order);
                    }
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
        return orders;
    }

    @Override
    public List<Order> getOrdersByUsername(String username, String statusFilter, int page, int pageSize) throws StoreException {
        return getOrdersPage(username, statusFilter, page, pageSize, true);
    }

    @Override
    public int getOrderCountByUsername(String username, String statusFilter) throws StoreException {
        try (Connection con = DBUtil.getConnection()) {
            String validUsername = resolveUsername(con, username);
            return getOrderCountInternal(con, validUsername, statusFilter, true);
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public List<Order> getAllOrders() throws StoreException {
        return getAllOrders(null);
    }

    @Override
    public List<Order> getAllOrders(String statusFilter) throws StoreException {
        checkAndAutoCompleteOrders();

        List<Order> orders = new ArrayList<>();
        StringBuilder query = new StringBuilder("SELECT * FROM orders ");
        if (statusFilter != null && !statusFilter.trim().isEmpty() && !"ALL".equalsIgnoreCase(statusFilter)) {
            query.append("WHERE status = ? ");
        }
        query.append("ORDER BY order_date DESC");

        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(query.toString())) {
            if (statusFilter != null && !statusFilter.trim().isEmpty() && !"ALL".equalsIgnoreCase(statusFilter)) {
                ps.setString(1, statusFilter.trim().toUpperCase());
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Order order = mapOrder(rs);
                    order.setItems(getOrderDetailsByOrderId(order.getOrderId(), con));
                    orders.add(order);
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
        return orders;
    }

    @Override
    public List<Order> getAllOrders(String statusFilter, int page, int pageSize) throws StoreException {
        return getOrdersPage(null, statusFilter, page, pageSize, false);
    }

    @Override
    public int getOrderCount(String statusFilter) throws StoreException {
        try (Connection con = DBUtil.getConnection()) {
            return getOrderCountInternal(con, null, statusFilter, false);
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public List<Order> searchAllOrders(String statusFilter, String keyword, String dateFrom, String dateTo,
                                       int page, int pageSize) throws StoreException {
        checkAndAutoCompleteOrders();
        List<Order> orders = new ArrayList<>();
        StringBuilder query = new StringBuilder("SELECT DISTINCT o.* FROM orders o LEFT JOIN order_details od ON od.order_id = o.order_id LEFT JOIN books b ON b.barcode = od.book_barcode WHERE 1=1 ");
        List<String> values = appendSearchConditions(query, statusFilter, keyword, dateFrom, dateTo);
        query.append(" ORDER BY o.order_date DESC LIMIT ? OFFSET ?");
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(query.toString())) {
            int index = bindSearchValues(ps, values);
            ps.setInt(index++, Math.max(1, pageSize));
            ps.setInt(index, (Math.max(1, page) - 1) * Math.max(1, pageSize));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Order order = mapOrder(rs);
                    order.setItems(getOrderDetailsByOrderId(order.getOrderId(), con));
                    orders.add(order);
                }
            }
            return orders;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public int getSearchOrderCount(String statusFilter, String keyword, String dateFrom, String dateTo) throws StoreException {
        StringBuilder query = new StringBuilder("SELECT COUNT(DISTINCT o.order_id) FROM orders o LEFT JOIN order_details od ON od.order_id = o.order_id LEFT JOIN books b ON b.barcode = od.book_barcode WHERE 1=1 ");
        List<String> values = appendSearchConditions(query, statusFilter, keyword, dateFrom, dateTo);
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(query.toString())) {
            bindSearchValues(ps, values);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    private List<String> appendSearchConditions(StringBuilder query, String statusFilter, String keyword, String dateFrom, String dateTo) {
        List<String> values = new ArrayList<>();
        if (statusFilter != null && !statusFilter.trim().isEmpty() && !"ALL".equalsIgnoreCase(statusFilter)) {
            query.append("AND o.status = ? ");
            values.add(statusFilter.trim().toUpperCase());
        }
        if (keyword != null && !keyword.trim().isEmpty()) {
            query.append("AND (o.order_id LIKE ? OR o.username LIKE ? OR b.name LIKE ?) ");
            String term = "%" + keyword.trim() + "%";
            values.add(term); values.add(term); values.add(term);
        }
        if (dateFrom != null && dateFrom.matches("\\d{4}-\\d{2}-\\d{2}")) { query.append("AND DATE(o.order_date) >= ? "); values.add(dateFrom); }
        if (dateTo != null && dateTo.matches("\\d{4}-\\d{2}-\\d{2}")) { query.append("AND DATE(o.order_date) <= ? "); values.add(dateTo); }
        return values;
    }

    private int bindSearchValues(PreparedStatement ps, List<String> values) throws SQLException {
        int index = 1;
        for (String value : values) ps.setString(index++, value);
        return index;
    }

    private List<Order> getOrdersPage(String username, String statusFilter, int page, int pageSize, boolean byUsername) throws StoreException {
        checkAndAutoCompleteOrders();
        List<Order> orders = new ArrayList<>();
        boolean hasStatus = statusFilter != null && !statusFilter.trim().isEmpty() && !"ALL".equalsIgnoreCase(statusFilter);
        StringBuilder query = new StringBuilder("SELECT * FROM orders ");
        if (byUsername) query.append("WHERE username = ? ");
        if (hasStatus) query.append(byUsername ? "AND status = ? " : "WHERE status = ? ");
        query.append("ORDER BY order_date DESC LIMIT ? OFFSET ?");

        try (Connection con = DBUtil.getConnection()) {
            String validUsername = byUsername ? resolveUsername(con, username) : null;
            try (PreparedStatement ps = con.prepareStatement(query.toString())) {
                int index = 1;
                if (byUsername) ps.setString(index++, validUsername);
                if (hasStatus) ps.setString(index++, statusFilter.trim().toUpperCase());
                ps.setInt(index++, Math.max(1, pageSize));
                ps.setInt(index, (Math.max(1, page) - 1) * Math.max(1, pageSize));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Order order = mapOrder(rs);
                        order.setItems(getOrderDetailsByOrderId(order.getOrderId(), con));
                        orders.add(order);
                    }
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
        return orders;
    }

    private int getOrderCountInternal(Connection con, String username, String statusFilter, boolean byUsername) throws StoreException {
        boolean hasStatus = statusFilter != null && !statusFilter.trim().isEmpty() && !"ALL".equalsIgnoreCase(statusFilter);
        StringBuilder query = new StringBuilder("SELECT COUNT(*) FROM orders ");
        if (byUsername) query.append("WHERE username = ? ");
        if (hasStatus) query.append(byUsername ? "AND status = ?" : "WHERE status = ?");
        try (PreparedStatement ps = con.prepareStatement(query.toString())) {
            int index = 1;
            if (byUsername) ps.setString(index++, username);
            if (hasStatus) ps.setString(index, statusFilter.trim().toUpperCase());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public boolean cancelOrderByCustomer(String orderId, String username, String cancelReason) throws StoreException {
        Order order = getOrderById(orderId);
        if (order == null) {
            throw new StoreException("Đơn hàng không tồn tại");
        }

        try (Connection con = DBUtil.getConnection()) {
            String validUsername = resolveUsername(con, username);
            if (!order.getUsername().equalsIgnoreCase(validUsername)) {
                throw new StoreException("Bạn không có quyền thao tác trên đơn hàng này");
            }
            if (!OrderStatus.PENDING.name().equalsIgnoreCase(order.getStatus())) {
                throw new StoreException("Chỉ có thể hủy đơn hàng khi đang ở trạng thái 'Chờ xác nhận'");
            }
            cancelGhnOrderIfPresent(order);
            String finalReason = cancelReason != null && !cancelReason.trim().isEmpty()
                    ? cancelReason.trim() : "Khách hàng hủy đơn";
            return cancelOrderTransaction(con, order, "CUSTOMER", finalReason, false, true);
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public boolean cancelOrderBySystem(String orderId, String cancelReason) throws StoreException {
        Order order = getOrderById(orderId);
        if (order == null) {
            return false;
        }
        if (!OrderStatus.PENDING.name().equalsIgnoreCase(order.getStatus())) {
            return false;
        }

        try (Connection con = DBUtil.getConnection()) {
            String finalReason = cancelReason != null && !cancelReason.trim().isEmpty()
                    ? cancelReason.trim() : "Hệ thống hủy đơn";
            return cancelOrderTransaction(con, order, "SYSTEM", finalReason, false, false);
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public boolean completeOrderByCustomer(String orderId, String username) throws StoreException {
        Order order = getOrderById(orderId);
        if (order == null) {
            throw new StoreException("Đơn hàng không tồn tại");
        }
        if (!OrderStatus.SHIPPING.name().equalsIgnoreCase(order.getStatus())) {
            throw new StoreException("Chỉ có thể xác nhận nhận hàng khi đơn hàng đang ở trạng thái 'Đang giao hàng'");
        }

        try (Connection con = DBUtil.getConnection()) {
            String validUsername = resolveUsername(con, username);
            if (!order.getUsername().equalsIgnoreCase(validUsername)) {
                throw new StoreException("Bạn không có quyền thao tác trên đơn hàng này");
            }
            return transitionOrderToCompletedAndReward(con, orderId);
        } catch (StoreException se) {
            throw se;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public boolean updateOrderStatusBySeller(String orderId, String newStatus, String cancelReason) throws StoreException {
        if (newStatus == null) return false;
        newStatus = newStatus.trim().toUpperCase();

        Order order = getOrderById(orderId);
        if (order == null) {
            throw new StoreException("Đơn hàng không tồn tại");
        }

        try (Connection con = DBUtil.getConnection()) {
            if (OrderStatus.CONFIRMED.name().equals(newStatus)) {
                if (!OrderStatus.PENDING.name().equalsIgnoreCase(order.getStatus())) {
                    throw new StoreException("Chỉ có thể duyệt đơn khi đơn đang ở trạng thái 'Chờ xác nhận'");
                }
                // Chặn nâng CONFIRMED cho đơn PayOS chưa thanh toán (order_code != NULL và còn PENDING)
                if (order.getOrderCode() != null) {
                    throw new StoreException("Đơn chưa thanh toán, chưa thể xác nhận");
                }
                String sql = "UPDATE orders SET status = 'CONFIRMED' WHERE order_id = ? AND status = 'PENDING'";
                try (PreparedStatement ps = con.prepareStatement(sql)) {
                    ps.setString(1, orderId);
                    return ps.executeUpdate() > 0;
                }
            } else if (OrderStatus.SHIPPING.name().equals(newStatus)) {
                if (!OrderStatus.CONFIRMED.name().equalsIgnoreCase(order.getStatus())) {
                    throw new StoreException("Chỉ có thể giao hàng cho đơn đã xác nhận");
                }
                String sql = "UPDATE orders SET status = 'SHIPPING', shipped_at = CURRENT_TIMESTAMP WHERE order_id = ? AND status = 'CONFIRMED'";
                try (PreparedStatement ps = con.prepareStatement(sql)) {
                    ps.setString(1, orderId);
                    return ps.executeUpdate() > 0;
                }
            } else if (OrderStatus.COMPLETED.name().equals(newStatus)) {
                if (!OrderStatus.SHIPPING.name().equalsIgnoreCase(order.getStatus())) {
                    throw new StoreException("Chỉ có thể hoàn thành khi đơn hàng đang giao");
                }
                return transitionOrderToCompletedAndReward(con, orderId);
            } else if (OrderStatus.CANCELLED.name().equals(newStatus)) {
                if (!OrderStatus.PENDING.name().equalsIgnoreCase(order.getStatus()) && !OrderStatus.CONFIRMED.name().equalsIgnoreCase(order.getStatus())) {
                    throw new StoreException("Người bán chỉ có thể hủy đơn khi đơn ở trạng thái 'Chờ xác nhận' hoặc 'Đã xác nhận'");
                }
                cancelGhnOrderIfPresent(order);
                String finalReason = cancelReason != null && !cancelReason.trim().isEmpty()
                        ? cancelReason.trim() : "Người bán hủy đơn";
                return cancelOrderTransaction(con, order, "SELLER", finalReason, true, true);
            } else {
                throw new StoreException("Trạng thái không hợp lệ: " + newStatus);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public int checkAndAutoCompleteOrders() throws StoreException {
        String selectSql = "SELECT order_id FROM orders " +
                           "WHERE status = 'SHIPPING' AND shipped_at IS NOT NULL " +
                           "AND shipped_at <= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL 3 DAY) " +
                           "ORDER BY shipped_at ASC, order_id ASC";
        List<String> candidateOrderIds = new ArrayList<>();
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(selectSql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                candidateOrderIds.add(rs.getString("order_id"));
            }
        } catch (SQLException e) {
            // Log and do not break caller flow
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            return 0;
        }

        int completedCount = 0;
        for (String orderId : candidateOrderIds) {
            if (autoCompleteSingleOrder(orderId)) {
                completedCount++;
            }
        }
        return completedCount;
    }

    /**
     * Exposed for testability: completes a single order if its shipped_at is overdue.
     * Do NOT call this directly in production; use {@link #checkAndAutoCompleteOrders()} instead.
     */
    public boolean autoCompleteSingleOrder(String orderId) {
        String updateSql = "UPDATE orders SET status = 'COMPLETED' " +
                           "WHERE order_id = ? AND status = 'SHIPPING' AND shipped_at IS NOT NULL " +
                           "AND shipped_at <= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL 3 DAY)";
        try (Connection con = DBUtil.getConnection()) {
            try {
                con.setAutoCommit(false);
                int updatedRows;
                try (PreparedStatement ps = con.prepareStatement(updateSql)) {
                    ps.setString(1, orderId);
                    updatedRows = ps.executeUpdate();
                }
                if (updatedRows == 1) {
                    bookCoinService.rewardForCompletedOrder(con, orderId);
                }
                con.commit();
                return updatedRows == 1;
            } catch (Exception e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "Error auto-completing order " + orderId, e);
                return false;
            } finally {
                restoreAutoCommitQuietly(con);
            }
        } catch (StoreException | SQLException e) {
            LOGGER.log(Level.SEVERE, "Database error auto-completing order " + orderId, e);
            return false;
        }
    }

    private boolean transitionOrderToCompletedAndReward(Connection con, String orderId)
            throws SQLException, StoreException {
        String sql = "UPDATE orders SET status = 'COMPLETED' WHERE order_id = ? AND status = 'SHIPPING'";
        try {
            con.setAutoCommit(false);
            int updatedRows;
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setString(1, orderId);
                updatedRows = ps.executeUpdate();
            }
            if (updatedRows == 1) {
                bookCoinService.rewardForCompletedOrder(con, orderId);
            }
            con.commit();
            return updatedRows == 1;
        } catch (StoreException se) {
            rollbackQuietly(con);
            throw se;
        } catch (SQLException e) {
            rollbackQuietly(con);
            throw e;
        } finally {
            restoreAutoCommitQuietly(con);
        }
    }

    private void rollbackQuietly(Connection con) {
        if (con == null) return;
        try {
            con.rollback();
        } catch (SQLException ex) {
            LOGGER.log(Level.SEVERE, "Rollback failed", ex);
        }
    }

    private void restoreAutoCommitQuietly(Connection con) {
        if (con == null) return;
        try {
            con.setAutoCommit(true);
        } catch (SQLException ex) {
            LOGGER.log(Level.WARNING, "Failed to restore autoCommit=true", ex);
        }
    }

    private Order mapOrder(ResultSet rs) throws SQLException {
        Order order = new Order();
        order.setOrderId(rs.getString("order_id"));
        order.setUsername(rs.getString("username"));
        order.setOrderDate(rs.getTimestamp("order_date"));
        order.setTotalAmount(rs.getDouble("total_amount"));
        order.setStatus(rs.getString("status"));

        try {
            order.setCancelReason(rs.getString("cancel_reason"));
        } catch (SQLException ignored) {}

        try {
            order.setCancelledBy(rs.getString("cancelled_by"));
        } catch (SQLException ignored) {}

        try {
            order.setCancelledAt(rs.getTimestamp("cancelled_at"));
        } catch (SQLException ignored) {}

        try {
            order.setShippedAt(rs.getTimestamp("shipped_at"));
        } catch (SQLException ignored) {}

        try {
            order.setShippingEmail(rs.getString("shipping_email"));
        } catch (SQLException ignored) {}

        try {
            order.setShippingAddress(rs.getString("shipping_address"));
        } catch (SQLException ignored) {}

        try {
            order.setPaymentMethod(rs.getString("payment_method"));
        } catch (SQLException ignored) {}
        try {
            long code = rs.getLong("order_code");
            if (!rs.wasNull()) {
                order.setOrderCode(code);
            }
        } catch (SQLException ignored) {}
        try {
            order.setReceiverName(rs.getString("receiver_name"));
        } catch (SQLException ignored) {}
        try {
            order.setReceiverPhone(rs.getString("receiver_phone"));
        } catch (SQLException ignored) {}
        try {
            int pId = rs.getInt("to_province_id");
            if (!rs.wasNull()) order.setToProvinceId(pId);
        } catch (SQLException ignored) {}
        try {
            int dId = rs.getInt("to_district_id");
            if (!rs.wasNull()) order.setToDistrictId(dId);
        } catch (SQLException ignored) {}
        try {
            order.setToWardCode(rs.getString("to_ward_code"));
        } catch (SQLException ignored) {}
        try {
            order.setShippingFee(rs.getDouble("shipping_fee"));
        } catch (SQLException ignored) {}
        try {
            order.setGhnOrderCode(rs.getString("ghn_order_code"));
        } catch (SQLException ignored) {}
        try {
            order.setGhnStatus(rs.getString("ghn_status"));
        } catch (SQLException ignored) {}
        try {
            order.setGhnUpdatedAt(rs.getTimestamp("ghn_updated_at"));
        } catch (SQLException ignored) {}
        try {
            order.setStockDeducted(rs.getBoolean("stock_deducted"));
        } catch (SQLException ignored) {}
        try {
            order.setCoinsUsed(rs.getLong(ConsignmentDBConstants.COL_ORDER_COINS_USED));
        } catch (SQLException ignored) {}

        return order;
    }

    private static final class CoinOrderCalculation {
        final double finalTotalAmount;
        final long coinsUsed;

        CoinOrderCalculation(double finalTotalAmount, long coinsUsed) {
            this.finalTotalAmount = finalTotalAmount;
            this.coinsUsed = coinsUsed;
        }
    }

    private CoinOrderCalculation prepareCoinRedemption(Connection con, String username, List<Cart> cartItems,
                                                       double fallbackTotalAmount, long coinsToUse)
            throws SQLException, StoreException {
        if (coinsToUse == 0L) {
            return new CoinOrderCalculation(fallbackTotalAmount, 0L);
        }
        long goodsTotal = calculateGoodsTotalVnd(cartItems);
        long balance = readUserCoinBalance(con, username);
        long maxAllowed = bookCoinService.calculateMaxRedeemable(balance, goodsTotal);
        if (coinsToUse > maxAllowed || coinsToUse > Integer.MAX_VALUE) {
            throw new StoreException(400, BookCoinPolicy.ERR_COIN_LIMIT_EXCEEDED,
                    "Số Book Coins sử dụng (" + formatVndNumber(coinsToUse)
                            + ") vượt quá mức tối đa cho phép (" + formatVndNumber(maxAllowed) + " Book Coins).");
        }
        return new CoinOrderCalculation((double) (goodsTotal - coinsToUse), coinsToUse);
    }

    private void applyCoinRedemptionOrThrow(Connection con, String username, String orderId, long coinsUsed)
            throws StoreException {
        if (coinsUsed <= 0L) {
            return;
        }
        if (!bookCoinService.redeemForOrder(con, username, orderId, coinsUsed)) {
            throw new StoreException(409, BookCoinPolicy.ERR_INSUFFICIENT_COINS,
                    "Số dư Book Coins không đủ để hoàn tất đơn hàng. Vui lòng kiểm tra lại.");
        }
    }

    /**
     * Tính tổng tiền hàng (VNĐ, làm tròn nguyên) từ danh sách giỏ hàng.
     * Công khai dạng static để servlet API checkout dùng chung cùng một công thức với service.
     */
    public static long calculateGoodsTotalVnd(List<Cart> cartItems) throws StoreException {
        if (cartItems == null || cartItems.isEmpty()) {
            throw new StoreException(400, "EMPTY_CART", "Giỏ hàng trống, không thể tạo đơn hàng.");
        }
        double sum = 0.0;
        for (Cart cart : cartItems) {
            if (cart == null || cart.getBook() == null || cart.getQuantity() <= 0) {
                throw new StoreException(400, "BAD_REQUEST", "Thông tin sách trong giỏ hàng không hợp lệ.");
            }
            sum += cart.getBook().getPrice() * cart.getQuantity();
        }
        return Math.round(sum);
    }

    private long readUserCoinBalance(Connection con, String username) throws SQLException {
        String sql = "SELECT " + ConsignmentDBConstants.COL_USER_BOOK_COINS
                + " FROM " + UsersDBConstants.TABLE_USERS
                + " WHERE " + UsersDBConstants.COLUMN_USERNAME + " = ?";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(ConsignmentDBConstants.COL_USER_BOOK_COINS) : 0L;
            }
        }
    }

    private String formatVndNumber(long value) {
        return String.format(Locale.GERMANY, "%,d", value);
    }

    private boolean cancelOrderTransaction(Connection con, Order order, String cancelledBy, String finalReason,
                                           boolean allowConfirmed, boolean sendEmail)
            throws StoreException {
        String orderId = order.getOrderId();
        String statusCondition = allowConfirmed ? "status IN ('PENDING', 'CONFIRMED')" : "status = 'PENDING'";
        String lockOrderSql = "SELECT status, stock_deducted FROM orders WHERE order_id = ? FOR UPDATE";
        String updateOrderSql = "UPDATE orders SET status = 'CANCELLED', cancelled_by = ?, " +
                                "cancel_reason = ?, cancelled_at = CURRENT_TIMESTAMP, stock_deducted = 0 " +
                                "WHERE order_id = ? AND " + statusCondition;

        try {
            con.setAutoCommit(false);

            boolean shouldRestoreStock = false;
            try (PreparedStatement psLock = con.prepareStatement(lockOrderSql)) {
                psLock.setString(1, orderId);
                try (ResultSet rs = psLock.executeQuery()) {
                    if (!rs.next()) {
                        con.rollback();
                        return false;
                    }
                    String lockedStatus = rs.getString("status");
                    boolean statusOk = OrderStatus.PENDING.name().equalsIgnoreCase(lockedStatus)
                            || (allowConfirmed && OrderStatus.CONFIRMED.name().equalsIgnoreCase(lockedStatus));
                    if (!statusOk) {
                        con.rollback();
                        return false;
                    }
                    shouldRestoreStock = rs.getBoolean("stock_deducted");
                }
            }

            int rows;
            try (PreparedStatement ps = con.prepareStatement(updateOrderSql)) {
                ps.setString(1, cancelledBy);
                ps.setString(2, finalReason);
                ps.setString(3, orderId);
                rows = ps.executeUpdate();
                if (rows == 0) {
                    con.rollback();
                    return false;
                }
            }

            if (rows == 1) {
                bookCoinService.refundForOrder(con, orderId);
            }

            if (shouldRestoreStock) {
                restoreOrderStockIfNeeded(con, orderId, order.getItems());
            }

            con.commit();
            if (sendEmail) {
                OrderEmailService.getInstance().sendOrderCancelledEmail(order, finalReason, cancelledBy);
            }
            return true;
        } catch (StoreException se) {
            rollbackQuietly(con);
            throw se;
        } catch (SQLException e) {
            rollbackQuietly(con);
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        } finally {
            restoreAutoCommitQuietly(con);
        }
    }

    /**
     * Tính giá trị khai báo / bảo hiểm GHN (= tổng tiền hàng thực trước khi trừ Book Coins).
     */
    public static int calculateGhnInsuranceValue(Order order) {
        if (order == null) {
            return 0;
        }
        return calculateGhnInsuranceValue(order.getTotalAmount(), order.getCoinsUsed());
    }

    /**
     * Tính giá trị khai báo / bảo hiểm GHN từ số tiền thanh toán và số Book Coins đã trừ.
     */
    public static int calculateGhnInsuranceValue(double totalAmount, long coinsUsed) {
        double actualGoodsValue = Math.max(0.0, totalAmount) + Math.max(0L, coinsUsed);
        return (int) Math.round(actualGoodsValue);
    }

    @Override
    public boolean expireSinglePayOsOrder(String orderId) throws StoreException {
        if (orderId == null || orderId.trim().isEmpty()) {
            return false;
        }
        String normalizedOrderId = orderId.trim();
        String lockSql = "SELECT order_code, status, stock_deducted, "
                + "(order_date <= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL ? MINUTE)) AS is_overdue "
                + "FROM orders WHERE order_id = ? FOR UPDATE";
        String expireSql = "UPDATE orders SET status = 'EXPIRED', cancelled_by = 'SYSTEM', "
                + "cancel_reason = 'Quá hạn thanh toán', cancelled_at = CURRENT_TIMESTAMP, stock_deducted = 0 "
                + "WHERE order_id = ? AND status = 'PENDING'";

        long orderCodeToCancel = 0L;
        boolean expired = false;

        try (Connection con = DBUtil.getConnection()) {
            try {
                con.setAutoCommit(false);

                boolean shouldRestoreStock = false;
                try (PreparedStatement psLock = con.prepareStatement(lockSql)) {
                    psLock.setInt(1, BookCoinPolicy.PAYMENT_EXPIRY_MINUTES);
                    psLock.setString(2, normalizedOrderId);
                    try (ResultSet rs = psLock.executeQuery()) {
                        if (!rs.next()) {
                            con.rollback();
                            return false;
                        }
                        long code = rs.getLong("order_code");
                        if (rs.wasNull() || code <= 0) {
                            con.rollback();
                            return false;
                        }
                        String lockedStatus = rs.getString("status");
                        if (!OrderStatus.PENDING.name().equalsIgnoreCase(lockedStatus)) {
                            con.rollback();
                            return false;
                        }
                        if (!rs.getBoolean("is_overdue")) {
                            con.rollback();
                            return false;
                        }
                        orderCodeToCancel = code;
                        shouldRestoreStock = rs.getBoolean("stock_deducted");
                    }
                }

                int updatedRows;
                try (PreparedStatement psExp = con.prepareStatement(expireSql)) {
                    psExp.setString(1, normalizedOrderId);
                    updatedRows = psExp.executeUpdate();
                }

                if (updatedRows == 1) {
                    bookCoinService.refundForOrder(con, normalizedOrderId);
                    restoreOrderStockIfNeeded(con, normalizedOrderId, null, shouldRestoreStock);
                    con.commit();
                    expired = true;
                } else {
                    con.rollback();
                    return false;
                }
            } catch (StoreException se) {
                rollbackQuietly(con);
                throw se;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "Error expiring PayOS order " + normalizedOrderId, e);
                throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
            } finally {
                restoreAutoCommitQuietly(con);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Database error expiring PayOS order " + normalizedOrderId, e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }

        if (expired && orderCodeToCancel > 0 && PayOSConfig.isConfigured() && PayOSConfig.getPayOS() != null) {
            try {
                PayOSConfig.getPayOS().cancelPaymentLink(orderCodeToCancel, "Quá hạn thanh toán");
            } catch (Exception payEx) {
                LOGGER.log(Level.WARNING, "[OrderExpiry] Could not cancel PayOS payment link orderCode="
                        + orderCodeToCancel + ": " + payEx.getMessage());
            }
        }
        return expired;
    }

    @Override
    public int expireOverduePayOsOrders() throws StoreException {
        String selectSql = "SELECT order_id FROM orders "
                + "WHERE status = 'PENDING' AND order_code IS NOT NULL "
                + "AND order_date <= DATE_SUB(CURRENT_TIMESTAMP, INTERVAL ? MINUTE) "
                + "ORDER BY order_date ASC";
        List<String> candidateOrderIds = new ArrayList<>();
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(selectSql)) {
            ps.setInt(1, BookCoinPolicy.PAYMENT_EXPIRY_MINUTES);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    candidateOrderIds.add(rs.getString("order_id"));
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error querying overdue PayOS orders", e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }

        int expiredCount = 0;
        for (String orderId : candidateOrderIds) {
            try {
                if (expireSinglePayOsOrder(orderId)) {
                    expiredCount++;
                }
            } catch (Exception ex) {
                LOGGER.log(Level.SEVERE, "[OrderExpiry] Failed expiring PayOS order " + orderId, ex);
            }
        }
        return expiredCount;
    }

    private void restoreOrderStockIfNeeded(Connection con, String orderId, List<OrderDetail> preloadedItems)
            throws SQLException, StoreException {
        restoreOrderStockIfNeeded(con, orderId, preloadedItems, true);
    }

    private void restoreOrderStockIfNeeded(Connection con, String orderId, List<OrderDetail> preloadedItems,
                                           boolean stockWasDeducted)
            throws SQLException, StoreException {
        if (!stockWasDeducted) {
            return;
        }
        List<OrderDetail> items = preloadedItems;
        if (items == null || items.isEmpty()) {
            items = getOrderDetailsByOrderId(orderId, con);
        }
        if (items != null && !items.isEmpty()) {
            try (PreparedStatement psStock = con.prepareStatement(
                    "UPDATE books SET quantity = quantity + ? WHERE barcode = ?")) {
                for (OrderDetail item : items) {
                    psStock.setInt(1, item.getQuantity());
                    psStock.setString(2, item.getBookBarcode());
                    psStock.addBatch();
                }
                psStock.executeBatch();
            }
        }
        consignmentService.relistForOrder(con, orderId);
    }

    private List<OrderDetail> getOrderDetailsByOrderId(String orderId, Connection con) throws SQLException {
        List<OrderDetail> details = new ArrayList<>();
        String query = "SELECT od.*, b.name AS book_name FROM order_details od " +
                       "LEFT JOIN books b ON od.book_barcode = b.barcode " +
                       "WHERE od.order_id = ?";

        try (PreparedStatement ps = con.prepareStatement(query)) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    OrderDetail detail = new OrderDetail();
                    detail.setId(rs.getInt("id"));
                    detail.setOrderId(rs.getString("order_id"));
                    detail.setBookBarcode(rs.getString("book_barcode"));
                    detail.setBookName(rs.getString("book_name"));
                    detail.setQuantity(rs.getInt("quantity"));
                    detail.setAmount(rs.getDouble("amount"));
                    details.add(detail);
                }
            }
        }
        return details;
    }

    private String resolveUsername(Connection con, String username) {
        if (username == null || username.trim().isEmpty()) {
            return username;
        }
        String query = "SELECT username FROM users WHERE username = ? OR mailid = ? LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(query)) {
            ps.setString(1, username);
            ps.setString(2, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("username");
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
        return username;
    }

    private List<ConsignmentService.PurchaseLine> toPurchaseLines(List<Cart> cartItems) {
        List<ConsignmentService.PurchaseLine> lines = new ArrayList<>();
        if (cartItems == null) {
            return lines;
        }
        for (Cart cart : cartItems) {
            if (cart != null && cart.getBook() != null) {
                lines.add(new ConsignmentService.PurchaseLine(cart.getBook().getBarcode(), cart.getQuantity()));
            } else {
                lines.add(null);
            }
        }
        return lines;
    }

    private String normalizeOptionalValue(String value) {
        return value != null && !value.trim().isEmpty() ? value.trim() : null;
    }

    private void cancelGhnOrderIfPresent(Order order) throws StoreException {
        if (order.getGhnOrderCode() == null || order.getGhnOrderCode().trim().isEmpty()) {
            return;
        }
        try {
            GHNClient.cancelShippingOrder(order.getGhnOrderCode().trim());
        } catch (Exception e) {
            throw new StoreException("Không thể hủy vận đơn GHN (" + order.getGhnOrderCode() + "): " + e.getMessage());
        }
    }

    @Override
    public void saveGHNShippingInfo(String orderId, String receiverName, String receiverPhone,
                                    Integer toProvinceId, Integer toDistrictId, String toWardCode,
                                    double shippingFee) throws StoreException {
        String sql = "UPDATE orders SET receiver_name = ?, receiver_phone = ?, to_province_id = ?, " +
                     "to_district_id = ?, to_ward_code = ?, shipping_fee = ? WHERE order_id = ?";
        try (Connection con = DBUtil.getConnection()) {
            ensureGhnSchema(con);
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setString(1, normalizeOptionalValue(receiverName));
                ps.setString(2, normalizeOptionalValue(receiverPhone));
                if (toProvinceId != null && toProvinceId > 0) ps.setInt(3, toProvinceId);
                else ps.setNull(3, java.sql.Types.INTEGER);
                if (toDistrictId != null && toDistrictId > 0) ps.setInt(4, toDistrictId);
                else ps.setNull(4, java.sql.Types.INTEGER);
                ps.setString(5, normalizeOptionalValue(toWardCode));
                ps.setDouble(6, Math.max(0, shippingFee));
                ps.setString(7, orderId);
                ps.executeUpdate();
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public Order getOrderByGhnOrderCode(String ghnOrderCode) throws StoreException {
        if (ghnOrderCode == null || ghnOrderCode.trim().isEmpty()) return null;
        String query = "SELECT * FROM orders WHERE ghn_order_code = ? LIMIT 1";
        try (Connection con = DBUtil.getConnection()) {
            ensureGhnSchema(con);
            try (PreparedStatement ps = con.prepareStatement(query)) {
                ps.setString(1, ghnOrderCode.trim());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        Order order = mapOrder(rs);
                        order.setItems(getOrderDetailsByOrderId(order.getOrderId(), con));
                        return order;
                    }
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
        return null;
    }

    @Override
    public String createGHNOrderForSeller(String orderId) throws StoreException {
        try (Connection con = DBUtil.getConnection()) {
            ensureGhnSchema(con);
            Order order = getOrderById(orderId);
            if (order == null) {
                throw new StoreException("Đơn hàng không tồn tại");
            }
            if (order.getGhnOrderCode() != null && !order.getGhnOrderCode().trim().isEmpty()) {
                return order.getGhnOrderCode();
            }
            if (!OrderStatus.PENDING.name().equalsIgnoreCase(order.getStatus())
                    && !OrderStatus.CONFIRMED.name().equalsIgnoreCase(order.getStatus())) {
                throw new StoreException("Chỉ có thể tạo đơn GHN cho đơn ở trạng thái 'Chờ xác nhận' hoặc 'Đã xác nhận'");
            }
            // Chặn tạo vận đơn GHN cho đơn PayOS chưa thanh toán (order_code != NULL và còn PENDING)
            if (order.getOrderCode() != null
                    && OrderStatus.PENDING.name().equalsIgnoreCase(order.getStatus())) {
                throw new StoreException("Đơn chưa thanh toán, chưa thể tạo vận đơn");
            }
            if (order.getToDistrictId() == null || order.getToDistrictId() <= 0
                    || order.getToWardCode() == null || order.getToWardCode().trim().isEmpty()) {
                throw new StoreException("Đơn hàng thiếu mã Quận/Huyện hoặc Phường/Xã GHN");
            }

            GHNClient.CreateOrderRequest req = new GHNClient.CreateOrderRequest();
            req.clientOrderCode = order.getOrderId();
            req.toName = order.getReceiverName() != null && !order.getReceiverName().isEmpty()
                    ? order.getReceiverName() : order.getUsername();
            req.toPhone = order.getReceiverPhone() != null && !order.getReceiverPhone().isEmpty()
                    ? order.getReceiverPhone() : "0900000000";
            req.toAddress = order.getShippingAddress() != null ? order.getShippingAddress() : "Địa chỉ nhận hàng";
            req.toDistrictId = order.getToDistrictId();
            req.toWardCode = order.getToWardCode().trim();

            boolean isCod = order.getPaymentMethod() != null && order.getPaymentMethod().toUpperCase().contains("COD");
            req.codAmount = isCod ? (int) Math.round(order.getTotalAmount()) : 0;
            req.insuranceValue = calculateGhnInsuranceValue(order);
            req.paymentTypeId = 1; // Shop miễn ship -> shop trả phí vận chuyển

            int totalQty = 0;
            List<GHNClient.OrderItemPayload> payloadItems = new ArrayList<>();
            if (order.getItems() != null) {
                for (OrderDetail item : order.getItems()) {
                    int qty = Math.max(1, item.getQuantity());
                    totalQty += qty;
                    String name = item.getBookName() != null ? item.getBookName() : item.getBookBarcode();
                    int unitPrice = qty > 0 ? (int) Math.round(item.getAmount() / qty) : 0;
                    payloadItems.add(new GHNClient.OrderItemPayload(name, qty, 500, unitPrice));
                }
            }
            req.weight = Math.max(500, totalQty * 500);
            req.items = payloadItems;

            GHNClient.CreateOrderResult result;
            try {
                result = GHNClient.createShippingOrder(req);
            } catch (Exception e) {
                throw new StoreException("Không thể tạo vận đơn GHN: " + e.getMessage());
            }

            String sql = "UPDATE orders SET ghn_order_code = ?, ghn_status = 'ready_to_pick', " +
                         "shipping_fee = CASE WHEN ? > 0 THEN ? ELSE shipping_fee END, " +
                         "ghn_updated_at = CURRENT_TIMESTAMP, " +
                         "status = CASE WHEN status = 'PENDING' THEN 'CONFIRMED' ELSE status END " +
                         "WHERE order_id = ?";
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setString(1, result.orderCode);
                ps.setDouble(2, result.totalFee);
                ps.setDouble(3, result.totalFee);
                ps.setString(4, orderId);
                ps.executeUpdate();
                return result.orderCode;
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public boolean updateOrderFromGHNWebhook(String ghnOrderCode, String ghnStatus,
                                             String eventTimeIso, String rawPayload) throws StoreException {
        if (ghnOrderCode == null || ghnOrderCode.trim().isEmpty() || ghnStatus == null || ghnStatus.trim().isEmpty()) {
            return false;
        }
        String normalizedGhnCode = ghnOrderCode.trim();
        String normalizedGhnStatus = ghnStatus.trim().toLowerCase();

        try (Connection con = DBUtil.getConnection()) {
            ensureGhnSchema(con);

            try (PreparedStatement logPs = con.prepareStatement(
                    "INSERT INTO ghn_webhook_logs (ghn_order_code, ghn_status, event_time, raw_payload) VALUES (?, ?, ?, ?)")) {
                logPs.setString(1, normalizedGhnCode);
                logPs.setString(2, normalizedGhnStatus);
                logPs.setString(3, normalizeOptionalValue(eventTimeIso));
                logPs.setString(4, rawPayload);
                logPs.executeUpdate();
            } catch (SQLException ignored) {
            }

            Order order = getOrderByGhnOrderCode(normalizedGhnCode);
            if (order == null) {
                return false;
            }

            OrderStatus currentStatus = OrderStatus.fromString(order.getStatus());
            // Terminal states are immutable
            if (currentStatus == OrderStatus.COMPLETED || currentStatus == OrderStatus.CANCELLED || currentStatus == OrderStatus.EXPIRED) {
                return true;
            }

            // Prevent backward progression in normal forward flow
            int currentRank = getGhnProgressRank(order.getGhnStatus());
            int incomingRank = getGhnProgressRank(normalizedGhnStatus);
            if (currentRank >= 0 && incomingRank >= 0 && incomingRank < currentRank) {
                return true;
            }

            OrderStatus mappedStatus = mapGhnStatusToOrderStatus(normalizedGhnStatus, currentStatus);
            boolean shouldRestoreStock = ("returned".equals(normalizedGhnStatus) || "cancel".equals(normalizedGhnStatus))
                    && mappedStatus == OrderStatus.CANCELLED;

            try {
                con.setAutoCommit(false);
                if (shouldRestoreStock) {
                    boolean stockWasDeducted = false;
                    try (PreparedStatement psLock = con.prepareStatement(
                            "SELECT status, stock_deducted FROM orders WHERE ghn_order_code = ? FOR UPDATE")) {
                        psLock.setString(1, normalizedGhnCode);
                        try (ResultSet rs = psLock.executeQuery()) {
                            if (!rs.next()) {
                                con.rollback();
                                return false;
                            }
                            OrderStatus lockedStatus = OrderStatus.fromString(rs.getString("status"));
                            if (lockedStatus == OrderStatus.COMPLETED || lockedStatus == OrderStatus.CANCELLED || lockedStatus == OrderStatus.EXPIRED) {
                                con.rollback();
                                return true;
                            }
                            stockWasDeducted = rs.getBoolean("stock_deducted");
                        }
                    }

                    String cancelReason = "returned".equals(normalizedGhnStatus)
                            ? "GHN hoàn hàng về shop"
                            : "Vận đơn GHN đã bị hủy";
                    String sql = "UPDATE orders SET status = 'CANCELLED', cancelled_by = 'SYSTEM', " +
                                 "cancel_reason = ?, cancelled_at = CURRENT_TIMESTAMP, " +
                                 "ghn_status = ?, ghn_updated_at = CURRENT_TIMESTAMP, stock_deducted = 0 " +
                                 "WHERE ghn_order_code = ? AND status NOT IN ('COMPLETED', 'CANCELLED', 'EXPIRED')";
                    int rows;
                    try (PreparedStatement ps = con.prepareStatement(sql)) {
                        ps.setString(1, cancelReason);
                        ps.setString(2, normalizedGhnStatus);
                        ps.setString(3, normalizedGhnCode);
                        rows = ps.executeUpdate();
                    }
                    if (rows == 1) {
                        bookCoinService.refundForOrder(con, order.getOrderId());
                    }
                    if (rows > 0 && stockWasDeducted) {
                        restoreOrderStockIfNeeded(con, order.getOrderId(), order.getItems());
                    }
                } else {
                    String sql = "UPDATE orders SET status = ?, ghn_status = ?, ghn_updated_at = CURRENT_TIMESTAMP" +
                                 (mappedStatus == OrderStatus.SHIPPING ? ", shipped_at = COALESCE(shipped_at, CURRENT_TIMESTAMP)" : "") +
                                 " WHERE ghn_order_code = ? AND status NOT IN ('COMPLETED', 'CANCELLED', 'EXPIRED')";
                    int updatedRows;
                    try (PreparedStatement ps = con.prepareStatement(sql)) {
                        ps.setString(1, mappedStatus.name());
                        ps.setString(2, normalizedGhnStatus);
                        ps.setString(3, normalizedGhnCode);
                        updatedRows = ps.executeUpdate();
                    }
                    if (updatedRows == 1 && mappedStatus == OrderStatus.COMPLETED) {
                        bookCoinService.rewardForCompletedOrder(con, order.getOrderId());
                    }
                }
                con.commit();
                return true;
            } catch (StoreException se) {
                rollbackQuietly(con);
                throw se;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, e.getMessage(), e);
                throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
            } finally {
                restoreAutoCommitQuietly(con);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    private int getGhnProgressRank(String ghnStatus) {
        if (ghnStatus == null) return -1;
        switch (ghnStatus.toLowerCase()) {
            case "ready_to_pick": return 1;
            case "picking":
            case "money_collect_picking": return 2;
            case "picked": return 3;
            case "storing":
            case "transporting":
            case "sorting": return 4;
            case "delivering":
            case "money_collect_delivering": return 5;
            case "delivered": return 6;
            default: return -1; // Branching statuses: delivery_fail, return, returned, cancel, exception
        }
    }

    private OrderStatus mapGhnStatusToOrderStatus(String ghnStatus, OrderStatus fallback) {
        switch (ghnStatus) {
            case "ready_to_pick":
            case "picking":
            case "money_collect_picking":
                return OrderStatus.CONFIRMED;
            case "picked":
            case "storing":
            case "transporting":
            case "sorting":
            case "delivering":
            case "money_collect_delivering":
                return OrderStatus.SHIPPING;
            case "delivered":
                return OrderStatus.COMPLETED;
            case "returned":
            case "cancel":
                return OrderStatus.CANCELLED;
            default:
                return fallback;
        }
    }
}
