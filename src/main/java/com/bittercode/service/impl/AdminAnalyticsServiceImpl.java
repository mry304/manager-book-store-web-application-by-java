package com.bittercode.service.impl;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.bittercode.model.AdminAnalyticsSnapshot;
import com.bittercode.model.AdminAnalyticsSnapshot.LowStockBookMetric;
import com.bittercode.model.AdminAnalyticsSnapshot.SlowMovingBookMetric;
import com.bittercode.model.AdminAnalyticsSnapshot.TopBookMetric;
import com.bittercode.model.AdminReportPeriod;
import com.bittercode.model.StoreException;
import com.bittercode.service.AdminAnalyticsService;
import com.bittercode.util.DBUtil;

/**
 * Triển khai JDBC thuần tổng hợp 4 nhóm chỉ số kinh doanh/vận hành cho báo cáo AI của Seller/Admin.
 * Không truy vấn dữ liệu cá nhân (username, email, SĐT, địa chỉ, nội dung bình luận).
 */
public class AdminAnalyticsServiceImpl implements AdminAnalyticsService {

    private static final Logger LOGGER = Logger.getLogger(AdminAnalyticsServiceImpl.class.getName());
    private static final int TOP_LIMIT = 5;

    @Override
    public AdminAnalyticsSnapshot collectSnapshot(AdminReportPeriod period) throws StoreException {
        AdminReportPeriod safePeriod = period != null ? period : AdminReportPeriod.resolve("all", "");
        AdminAnalyticsSnapshot.Builder builder = AdminAnalyticsSnapshot.builder(safePeriod);

        try (Connection con = DBUtil.getConnection()) {
            // 1. Doanh thu & Đơn hàng kỳ hiện tại
            PeriodOrderMetrics current = queryPeriodOrderMetrics(con,
                    safePeriod.getStartInclusive(), safePeriod.getEndExclusive());
            double aov = current.validOrders > 0 ? current.revenue / current.validOrders : 0.0;
            double cancelRate = current.totalOrders > 0
                    ? ((current.cancelledOrders + current.expiredOrders) * 100.0) / current.totalOrders
                    : 0.0;

            builder.periodRevenue(current.revenue)
                    .validOrders(current.validOrders)
                    .totalOrders(current.totalOrders)
                    .booksSold(current.booksSold)
                    .averageOrderValue(aov)
                    .pendingOrders(current.pendingOrders)
                    .confirmedOrders(current.confirmedOrders)
                    .shippingOrders(current.shippingOrders)
                    .completedOrders(current.completedOrders)
                    .cancelledOrders(current.cancelledOrders)
                    .expiredOrders(current.expiredOrders)
                    .cancelOrExpireRatePercent(cancelRate)
                    .payOsOrders(current.payOsOrders)
                    .codOrCardOrders(Math.max(0, current.validOrders - current.payOsOrders))
                    .coinsRedeemedVnd(queryCoinsRedeemedInPeriod(con,
                            safePeriod.getStartInclusive(), safePeriod.getEndExclusive()));

            // 2. So sánh kỳ liền trước (nếu không phải all)
            if (safePeriod.hasPreviousPeriod()) {
                PeriodOrderMetrics prev = queryPeriodOrderMetrics(con,
                        safePeriod.getPreviousStartInclusive(), safePeriod.getPreviousEndExclusive());
                builder.previousRevenue(prev.revenue)
                        .previousValidOrders(prev.validOrders)
                        .previousBooksSold(prev.booksSold)
                        .revenueGrowthPercent(computeGrowthPercent(current.revenue, prev.revenue))
                        .orderGrowthPercent(computeGrowthPercent(current.validOrders, prev.validOrders));
            }

            // 3. Tồn kho & Sản phẩm
            populateInventoryMetrics(con, builder, safePeriod.getStartInclusive(), safePeriod.getEndExclusive());

            // 4. Tổng số khách hàng
            builder.totalCustomers(queryTotalCustomers(con));

            // 5. Ký gửi & Book Coins (phòng thủ nếu bảng chưa tồn tại)
            populateConsignmentAndCoinsMetrics(con, builder, safePeriod.getStartInclusive(), safePeriod.getEndExclusive());

            // 6. Tín hiệu đánh giá tổng hợp (không đọc nội dung comment)
            populateReviewAggregates(con, builder);

            return builder.build();
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[AdminAnalyticsService] Error collecting analytics snapshot", e);
            throw new StoreException(500, "DB_ERROR", "Không thể tổng hợp số liệu thống kê lúc này.");
        }
    }

    /**
     * Tính % tăng trưởng so với kỳ trước. Trả null nếu kỳ trước <= 0 để tránh chia 0 hoặc số vô nghĩa.
     */
    public static Double computeGrowthPercent(double current, double previous) {
        if (previous <= 0.0) {
            return null;
        }
        return ((current - previous) * 100.0) / previous;
    }

    private PeriodOrderMetrics queryPeriodOrderMetrics(Connection con, Timestamp start, Timestamp end)
            throws SQLException {
        PeriodOrderMetrics m = new PeriodOrderMetrics();
        boolean bounded = start != null && end != null;
        String dateFilter = bounded ? " WHERE order_date >= ? AND order_date < ?" : "";

        String sqlOrders = "SELECT "
                + "COALESCE(SUM(CASE WHEN status NOT IN ('CANCELLED', 'EXPIRED') THEN total_amount ELSE 0 END), 0) AS rev, "
                + "COALESCE(SUM(CASE WHEN status NOT IN ('CANCELLED', 'EXPIRED') THEN 1 ELSE 0 END), 0) AS valid_cnt, "
                + "COUNT(*) AS total_cnt, "
                + "COALESCE(SUM(CASE WHEN status = 'PENDING' THEN 1 ELSE 0 END), 0) AS pending_cnt, "
                + "COALESCE(SUM(CASE WHEN status = 'CONFIRMED' THEN 1 ELSE 0 END), 0) AS confirmed_cnt, "
                + "COALESCE(SUM(CASE WHEN status = 'SHIPPING' THEN 1 ELSE 0 END), 0) AS shipping_cnt, "
                + "COALESCE(SUM(CASE WHEN status = 'COMPLETED' THEN 1 ELSE 0 END), 0) AS completed_cnt, "
                + "COALESCE(SUM(CASE WHEN status = 'CANCELLED' THEN 1 ELSE 0 END), 0) AS cancelled_cnt, "
                + "COALESCE(SUM(CASE WHEN status = 'EXPIRED' THEN 1 ELSE 0 END), 0) AS expired_cnt, "
                + "COALESCE(SUM(CASE WHEN status NOT IN ('CANCELLED', 'EXPIRED') "
                + "  AND (UPPER(COALESCE(payment_method, '')) LIKE '%PAYOS%' "
                + "       OR UPPER(COALESCE(payment_method, '')) LIKE '%VIETQR%') THEN 1 ELSE 0 END), 0) AS payos_cnt "
                + "FROM orders" + dateFilter;

        try (PreparedStatement ps = con.prepareStatement(sqlOrders)) {
            if (bounded) {
                ps.setTimestamp(1, start);
                ps.setTimestamp(2, end);
            }
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    m.revenue = rs.getDouble("rev");
                    m.validOrders = rs.getInt("valid_cnt");
                    m.totalOrders = rs.getInt("total_cnt");
                    m.pendingOrders = rs.getInt("pending_cnt");
                    m.confirmedOrders = rs.getInt("confirmed_cnt");
                    m.shippingOrders = rs.getInt("shipping_cnt");
                    m.completedOrders = rs.getInt("completed_cnt");
                    m.cancelledOrders = rs.getInt("cancelled_cnt");
                    m.expiredOrders = rs.getInt("expired_cnt");
                    m.payOsOrders = rs.getInt("payos_cnt");
                }
            }
        }

        String sqlBooksSold = "SELECT COALESCE(SUM(od.quantity), 0) "
                + "FROM order_details od JOIN orders o ON o.order_id = od.order_id "
                + "WHERE o.status NOT IN ('CANCELLED', 'EXPIRED')"
                + (bounded ? " AND o.order_date >= ? AND o.order_date < ?" : "");
        try (PreparedStatement ps = con.prepareStatement(sqlBooksSold)) {
            if (bounded) {
                ps.setTimestamp(1, start);
                ps.setTimestamp(2, end);
            }
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    m.booksSold = rs.getInt(1);
                }
            }
        }

        return m;
    }

    private long queryCoinsRedeemedInPeriod(Connection con, Timestamp start, Timestamp end) {
        boolean bounded = start != null && end != null;
        String sql = "SELECT COALESCE(SUM(coins_used), 0) FROM orders "
                + "WHERE status NOT IN ('CANCELLED', 'EXPIRED')"
                + (bounded ? " AND order_date >= ? AND order_date < ?" : "");
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            if (bounded) {
                ps.setTimestamp(1, start);
                ps.setTimestamp(2, end);
            }
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getLong(1);
                }
            }
        } catch (SQLException ignored) {
            // Bỏ qua nếu CSDL chưa có cột coins_used
        }
        return 0L;
    }

    private void populateInventoryMetrics(Connection con, AdminAnalyticsSnapshot.Builder builder,
                                          Timestamp start, Timestamp end) throws SQLException {
        // Tổng đầu sách & tổng tồn kho
        try (PreparedStatement ps = con.prepareStatement("SELECT COUNT(*), COALESCE(SUM(quantity), 0) FROM books");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                builder.totalTitles(rs.getInt(1))
                        .totalStock(rs.getInt(2));
            }
        }

        // Số đầu sách sắp hết hàng (quantity <= 5)
        try (PreparedStatement ps = con.prepareStatement("SELECT COUNT(*) FROM books WHERE quantity <= 5");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                builder.lowStockTitleCount(rs.getInt(1));
            }
        }

        // Top 5 sách bán chạy trong kỳ (đơn COMPLETED, đồng nhất với biểu đồ AdminStatisticsServlet)
        boolean bounded = start != null && end != null;
        String topSql = "SELECT b.barcode, b.name, b.author, "
                + "COALESCE(SUM(od.quantity), 0) AS sold_qty, "
                + "COALESCE(SUM(od.amount), 0) AS total_amount "
                + "FROM books b "
                + "JOIN order_details od ON b.barcode = od.book_barcode "
                + "JOIN orders o ON o.order_id = od.order_id AND o.status = 'COMPLETED' "
                + (bounded ? "WHERE o.order_date >= ? AND o.order_date < ? " : "")
                + "GROUP BY b.barcode, b.name, b.author "
                + "ORDER BY sold_qty DESC, total_amount DESC LIMIT ?";
        List<TopBookMetric> topBooks = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(topSql)) {
            int idx = 1;
            if (bounded) {
                ps.setTimestamp(idx++, start);
                ps.setTimestamp(idx++, end);
            }
            ps.setInt(idx, TOP_LIMIT);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    topBooks.add(new TopBookMetric(
                            rs.getString("barcode"),
                            BookServiceImpl.sanitizeBookText(rs.getString("name"), 120),
                            BookServiceImpl.sanitizeBookText(rs.getString("author"), 80),
                            rs.getInt("sold_qty"),
                            rs.getDouble("total_amount")));
                }
            }
        }
        builder.topSellingBooks(topBooks);

        // Top 5 sách sắp hết hàng
        String lowSql = "SELECT barcode, name, quantity, price FROM books WHERE quantity <= 5 ORDER BY quantity ASC, price DESC LIMIT ?";
        List<LowStockBookMetric> lowBooks = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(lowSql)) {
            ps.setInt(1, TOP_LIMIT);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lowBooks.add(new LowStockBookMetric(
                            rs.getString("barcode"),
                            BookServiceImpl.sanitizeBookText(rs.getString("name"), 120),
                            rs.getInt("quantity"),
                            rs.getDouble("price")));
                }
            }
        }
        builder.lowStockBooks(lowBooks);

        // Tóm tắt hàng tồn chậm (còn hàng nhưng không có đơn COMPLETED trong 90 ngày gần nhất)
        String slowSummarySql = "SELECT COUNT(*), COALESCE(SUM(b.quantity * b.price), 0) "
                + "FROM books b WHERE b.quantity > 0 AND NOT EXISTS ("
                + "SELECT 1 FROM order_details od JOIN orders o ON o.order_id = od.order_id "
                + "WHERE od.book_barcode = b.barcode AND o.status = 'COMPLETED' "
                + "AND o.order_date >= DATE_SUB(CURDATE(), INTERVAL 90 DAY))";
        try (PreparedStatement ps = con.prepareStatement(slowSummarySql);
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                builder.slowMovingStockCount(rs.getInt(1))
                        .slowMovingStockValue(rs.getDouble(2));
            }
        }

        // Top 5 sách tồn chậm giam vốn nhiều nhất
        String slowTopSql = "SELECT b.barcode, b.name, b.price, b.quantity, "
                + "DATE_FORMAT(MAX(o.order_date), '%d/%m/%Y') AS last_sold "
                + "FROM books b LEFT JOIN order_details od ON od.book_barcode = b.barcode "
                + "LEFT JOIN orders o ON o.order_id = od.order_id AND o.status = 'COMPLETED' "
                + "WHERE b.quantity > 0 GROUP BY b.barcode, b.name, b.price, b.quantity "
                + "HAVING MAX(o.order_date) IS NULL OR MAX(o.order_date) < DATE_SUB(CURDATE(), INTERVAL 90 DAY) "
                + "ORDER BY (b.quantity * b.price) DESC LIMIT ?";
        List<SlowMovingBookMetric> slowBooks = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(slowTopSql)) {
            ps.setInt(1, TOP_LIMIT);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int qty = rs.getInt("quantity");
                    double price = rs.getDouble("price");
                    String lastSold = rs.getString("last_sold");
                    slowBooks.add(new SlowMovingBookMetric(
                            rs.getString("barcode"),
                            BookServiceImpl.sanitizeBookText(rs.getString("name"), 120),
                            qty,
                            price * qty,
                            lastSold != null ? lastSold : "Chưa bán"));
                }
            }
        }
        builder.slowMovingBooks(slowBooks);
    }

    private int queryTotalCustomers(Connection con) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("SELECT COUNT(*) FROM users WHERE usertype = 2");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private void populateConsignmentAndCoinsMetrics(Connection con, AdminAnalyticsSnapshot.Builder builder,
                                                    Timestamp start, Timestamp end) {
        boolean bounded = start != null && end != null;
        String usedSql = "SELECT "
                + "COALESCE(SUM(CASE WHEN status = 'PENDING_REVIEW' THEN 1 ELSE 0 END), 0) AS pending_rev, "
                + "COALESCE(SUM(CASE WHEN status = 'NEED_MORE_INFO' THEN 1 ELSE 0 END), 0) AS need_info, "
                + "COALESCE(SUM(CASE WHEN status = 'LISTED' THEN 1 ELSE 0 END), 0) AS listed_cnt "
                + "FROM used_books";
        try (PreparedStatement ps = con.prepareStatement(usedSql);
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                builder.consignmentPendingReview(rs.getInt("pending_rev"))
                        .consignmentNeedMoreInfo(rs.getInt("need_info"))
                        .consignmentListed(rs.getInt("listed_cnt"));
            }
        } catch (SQLException ignored) {
            // Bỏ qua nếu chưa chạy migration used_books
        }

        String soldUsedSql = "SELECT COUNT(*) FROM used_books WHERE status = 'SOLD'"
                + (bounded ? " AND sold_at >= ? AND sold_at < ?" : "");
        try (PreparedStatement ps = con.prepareStatement(soldUsedSql)) {
            if (bounded) {
                ps.setTimestamp(1, start);
                ps.setTimestamp(2, end);
            }
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    builder.consignmentSoldInPeriod(rs.getInt(1));
                }
            }
        } catch (SQLException ignored) {
        }

        String coinsSql = "SELECT "
                + "COALESCE(SUM(CASE WHEN amount > 0 THEN amount ELSE 0 END), 0) AS rewarded, "
                + "COALESCE(SUM(CASE WHEN amount < 0 THEN -amount ELSE 0 END), 0) AS spent "
                + "FROM coin_transactions"
                + (bounded ? " WHERE created_at >= ? AND created_at < ?" : "");
        try (PreparedStatement ps = con.prepareStatement(coinsSql)) {
            if (bounded) {
                ps.setTimestamp(1, start);
                ps.setTimestamp(2, end);
            }
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    builder.totalCoinsRewarded(rs.getLong("rewarded"))
                            .totalCoinsSpent(rs.getLong("spent"));
                }
            }
        } catch (SQLException ignored) {
        }
    }

    private void populateReviewAggregates(Connection con, AdminAnalyticsSnapshot.Builder builder) {
        String sql = "SELECT "
                + "COALESCE(AVG(rating), 0) AS avg_rating, "
                + "COUNT(*) AS total_cnt, "
                + "COALESCE(SUM(CASE WHEN rating <= 2 THEN 1 ELSE 0 END), 0) AS low_cnt, "
                + "COALESCE(SUM(CASE WHEN admin_reply IS NULL OR admin_reply = '' THEN 1 ELSE 0 END), 0) AS unreplied_cnt "
                + "FROM book_reviews "
                + "WHERE status = 'VISIBLE' OR status IS NULL";
        try (PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                builder.averageRating(rs.getDouble("avg_rating"))
                        .totalVisibleReviews(rs.getInt("total_cnt"))
                        .lowRatingReviews(rs.getInt("low_cnt"))
                        .unrepliedReviews(rs.getInt("unreplied_cnt"));
            }
        } catch (SQLException ignored) {
            // Bỏ qua nếu bảng book_reviews chưa có cột admin_reply/status
        }
    }

    private static final class PeriodOrderMetrics {
        double revenue;
        int validOrders;
        int totalOrders;
        int booksSold;
        int pendingOrders;
        int confirmedOrders;
        int shippingOrders;
        int completedOrders;
        int cancelledOrders;
        int expiredOrders;
        int payOsOrders;
    }
}
