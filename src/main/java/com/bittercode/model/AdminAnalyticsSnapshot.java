package com.bittercode.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Ảnh chụp số liệu thống kê tổng hợp cho Seller/Admin theo kỳ.
 * TUYỆT ĐỐI KHÔNG chứa thông tin cá nhân khách hàng (username, email, SĐT, địa chỉ, nội dung bình luận).
 */
public final class AdminAnalyticsSnapshot {

    private final AdminReportPeriod period;

    // 1. Doanh thu & Đơn hàng kỳ hiện tại
    private final double periodRevenue;
    private final int validOrders;
    private final int totalOrders;
    private final int booksSold;
    private final double averageOrderValue;
    private final int pendingOrders;
    private final int confirmedOrders;
    private final int shippingOrders;
    private final int completedOrders;
    private final int cancelledOrders;
    private final int expiredOrders;
    private final double cancelOrExpireRatePercent;
    private final int payOsOrders;
    private final int codOrCardOrders;
    private final long coinsRedeemedVnd;

    // 2. So sánh kỳ liền trước (null nếu filterType = all)
    private final Double previousRevenue;
    private final Integer previousValidOrders;
    private final Integer previousBooksSold;
    private final Double revenueGrowthPercent;
    private final Double orderGrowthPercent;

    // 3. Tồn kho & Sản phẩm
    private final int totalTitles;
    private final int totalStock;
    private final int lowStockTitleCount;
    private final int slowMovingStockCount;
    private final double slowMovingStockValue;
    private final List<TopBookMetric> topSellingBooks;
    private final List<LowStockBookMetric> lowStockBooks;
    private final List<SlowMovingBookMetric> slowMovingBooks;

    // 4. Ký gửi & Book Coins
    private final int consignmentPendingReview;
    private final int consignmentNeedMoreInfo;
    private final int consignmentListed;
    private final int consignmentSoldInPeriod;
    private final long totalCoinsRewarded;
    private final long totalCoinsSpent;

    // 5. Khách hàng & Đánh giá (chỉ số liệu tổng hợp, không nội dung comment)
    private final int totalCustomers;
    private final double averageRating;
    private final int totalVisibleReviews;
    private final int lowRatingReviews;
    private final int unrepliedReviews;

    private AdminAnalyticsSnapshot(Builder b) {
        this.period = b.period;
        this.periodRevenue = b.periodRevenue;
        this.validOrders = b.validOrders;
        this.totalOrders = b.totalOrders;
        this.booksSold = b.booksSold;
        this.averageOrderValue = b.averageOrderValue;
        this.pendingOrders = b.pendingOrders;
        this.confirmedOrders = b.confirmedOrders;
        this.shippingOrders = b.shippingOrders;
        this.completedOrders = b.completedOrders;
        this.cancelledOrders = b.cancelledOrders;
        this.expiredOrders = b.expiredOrders;
        this.cancelOrExpireRatePercent = b.cancelOrExpireRatePercent;
        this.payOsOrders = b.payOsOrders;
        this.codOrCardOrders = b.codOrCardOrders;
        this.coinsRedeemedVnd = b.coinsRedeemedVnd;
        this.previousRevenue = b.previousRevenue;
        this.previousValidOrders = b.previousValidOrders;
        this.previousBooksSold = b.previousBooksSold;
        this.revenueGrowthPercent = b.revenueGrowthPercent;
        this.orderGrowthPercent = b.orderGrowthPercent;
        this.totalTitles = b.totalTitles;
        this.totalStock = b.totalStock;
        this.lowStockTitleCount = b.lowStockTitleCount;
        this.slowMovingStockCount = b.slowMovingStockCount;
        this.slowMovingStockValue = b.slowMovingStockValue;
        this.topSellingBooks = Collections.unmodifiableList(new ArrayList<>(b.topSellingBooks));
        this.lowStockBooks = Collections.unmodifiableList(new ArrayList<>(b.lowStockBooks));
        this.slowMovingBooks = Collections.unmodifiableList(new ArrayList<>(b.slowMovingBooks));
        this.consignmentPendingReview = b.consignmentPendingReview;
        this.consignmentNeedMoreInfo = b.consignmentNeedMoreInfo;
        this.consignmentListed = b.consignmentListed;
        this.consignmentSoldInPeriod = b.consignmentSoldInPeriod;
        this.totalCoinsRewarded = b.totalCoinsRewarded;
        this.totalCoinsSpent = b.totalCoinsSpent;
        this.totalCustomers = b.totalCustomers;
        this.averageRating = b.averageRating;
        this.totalVisibleReviews = b.totalVisibleReviews;
        this.lowRatingReviews = b.lowRatingReviews;
        this.unrepliedReviews = b.unrepliedReviews;
    }

    public static Builder builder(AdminReportPeriod period) {
        return new Builder(period);
    }

    public AdminReportPeriod getPeriod() { return period; }
    public double getPeriodRevenue() { return periodRevenue; }
    public int getValidOrders() { return validOrders; }
    public int getTotalOrders() { return totalOrders; }
    public int getBooksSold() { return booksSold; }
    public double getAverageOrderValue() { return averageOrderValue; }
    public int getPendingOrders() { return pendingOrders; }
    public int getConfirmedOrders() { return confirmedOrders; }
    public int getShippingOrders() { return shippingOrders; }
    public int getCompletedOrders() { return completedOrders; }
    public int getCancelledOrders() { return cancelledOrders; }
    public int getExpiredOrders() { return expiredOrders; }
    public double getCancelOrExpireRatePercent() { return cancelOrExpireRatePercent; }
    public int getPayOsOrders() { return payOsOrders; }
    public int getCodOrCardOrders() { return codOrCardOrders; }
    public long getCoinsRedeemedVnd() { return coinsRedeemedVnd; }
    public Double getPreviousRevenue() { return previousRevenue; }
    public Integer getPreviousValidOrders() { return previousValidOrders; }
    public Integer getPreviousBooksSold() { return previousBooksSold; }
    public Double getRevenueGrowthPercent() { return revenueGrowthPercent; }
    public Double getOrderGrowthPercent() { return orderGrowthPercent; }
    public int getTotalTitles() { return totalTitles; }
    public int getTotalStock() { return totalStock; }
    public int getLowStockTitleCount() { return lowStockTitleCount; }
    public int getSlowMovingStockCount() { return slowMovingStockCount; }
    public double getSlowMovingStockValue() { return slowMovingStockValue; }
    public List<TopBookMetric> getTopSellingBooks() { return topSellingBooks; }
    public List<LowStockBookMetric> getLowStockBooks() { return lowStockBooks; }
    public List<SlowMovingBookMetric> getSlowMovingBooks() { return slowMovingBooks; }
    public int getConsignmentPendingReview() { return consignmentPendingReview; }
    public int getConsignmentNeedMoreInfo() { return consignmentNeedMoreInfo; }
    public int getConsignmentListed() { return consignmentListed; }
    public int getConsignmentSoldInPeriod() { return consignmentSoldInPeriod; }
    public long getTotalCoinsRewarded() { return totalCoinsRewarded; }
    public long getTotalCoinsSpent() { return totalCoinsSpent; }
    public int getTotalCustomers() { return totalCustomers; }
    public double getAverageRating() { return averageRating; }
    public int getTotalVisibleReviews() { return totalVisibleReviews; }
    public int getLowRatingReviews() { return lowRatingReviews; }
    public int getUnrepliedReviews() { return unrepliedReviews; }

    public static final class TopBookMetric {
        private final String barcode;
        private final String name;
        private final String author;
        private final int soldQty;
        private final double revenue;

        public TopBookMetric(String barcode, String name, String author, int soldQty, double revenue) {
            this.barcode = barcode != null ? barcode : "";
            this.name = name != null ? name : "";
            this.author = author != null ? author : "";
            this.soldQty = soldQty;
            this.revenue = revenue;
        }

        public String getBarcode() { return barcode; }
        public String getName() { return name; }
        public String getAuthor() { return author; }
        public int getSoldQty() { return soldQty; }
        public double getRevenue() { return revenue; }
    }

    public static final class LowStockBookMetric {
        private final String barcode;
        private final String name;
        private final int quantity;
        private final double price;

        public LowStockBookMetric(String barcode, String name, int quantity, double price) {
            this.barcode = barcode != null ? barcode : "";
            this.name = name != null ? name : "";
            this.quantity = quantity;
            this.price = price;
        }

        public String getBarcode() { return barcode; }
        public String getName() { return name; }
        public int getQuantity() { return quantity; }
        public double getPrice() { return price; }
    }

    public static final class SlowMovingBookMetric {
        private final String barcode;
        private final String name;
        private final int quantity;
        private final double stockValue;
        private final String lastSoldDate;

        public SlowMovingBookMetric(String barcode, String name, int quantity, double stockValue, String lastSoldDate) {
            this.barcode = barcode != null ? barcode : "";
            this.name = name != null ? name : "";
            this.quantity = quantity;
            this.stockValue = stockValue;
            this.lastSoldDate = lastSoldDate != null ? lastSoldDate : "";
        }

        public String getBarcode() { return barcode; }
        public String getName() { return name; }
        public int getQuantity() { return quantity; }
        public double getStockValue() { return stockValue; }
        public String getLastSoldDate() { return lastSoldDate; }
    }

    public static final class Builder {
        private final AdminReportPeriod period;
        private double periodRevenue;
        private int validOrders;
        private int totalOrders;
        private int booksSold;
        private double averageOrderValue;
        private int pendingOrders;
        private int confirmedOrders;
        private int shippingOrders;
        private int completedOrders;
        private int cancelledOrders;
        private int expiredOrders;
        private double cancelOrExpireRatePercent;
        private int payOsOrders;
        private int codOrCardOrders;
        private long coinsRedeemedVnd;
        private Double previousRevenue;
        private Integer previousValidOrders;
        private Integer previousBooksSold;
        private Double revenueGrowthPercent;
        private Double orderGrowthPercent;
        private int totalTitles;
        private int totalStock;
        private int lowStockTitleCount;
        private int slowMovingStockCount;
        private double slowMovingStockValue;
        private List<TopBookMetric> topSellingBooks = Collections.emptyList();
        private List<LowStockBookMetric> lowStockBooks = Collections.emptyList();
        private List<SlowMovingBookMetric> slowMovingBooks = Collections.emptyList();
        private int consignmentPendingReview;
        private int consignmentNeedMoreInfo;
        private int consignmentListed;
        private int consignmentSoldInPeriod;
        private long totalCoinsRewarded;
        private long totalCoinsSpent;
        private int totalCustomers;
        private double averageRating;
        private int totalVisibleReviews;
        private int lowRatingReviews;
        private int unrepliedReviews;

        private Builder(AdminReportPeriod period) {
            if (period == null) {
                throw new IllegalArgumentException("period must not be null");
            }
            this.period = period;
        }

        public Builder periodRevenue(double v) { this.periodRevenue = v; return this; }
        public Builder validOrders(int v) { this.validOrders = v; return this; }
        public Builder totalOrders(int v) { this.totalOrders = v; return this; }
        public Builder booksSold(int v) { this.booksSold = v; return this; }
        public Builder averageOrderValue(double v) { this.averageOrderValue = v; return this; }
        public Builder pendingOrders(int v) { this.pendingOrders = v; return this; }
        public Builder confirmedOrders(int v) { this.confirmedOrders = v; return this; }
        public Builder shippingOrders(int v) { this.shippingOrders = v; return this; }
        public Builder completedOrders(int v) { this.completedOrders = v; return this; }
        public Builder cancelledOrders(int v) { this.cancelledOrders = v; return this; }
        public Builder expiredOrders(int v) { this.expiredOrders = v; return this; }
        public Builder cancelOrExpireRatePercent(double v) { this.cancelOrExpireRatePercent = v; return this; }
        public Builder payOsOrders(int v) { this.payOsOrders = v; return this; }
        public Builder codOrCardOrders(int v) { this.codOrCardOrders = v; return this; }
        public Builder coinsRedeemedVnd(long v) { this.coinsRedeemedVnd = v; return this; }
        public Builder previousRevenue(Double v) { this.previousRevenue = v; return this; }
        public Builder previousValidOrders(Integer v) { this.previousValidOrders = v; return this; }
        public Builder previousBooksSold(Integer v) { this.previousBooksSold = v; return this; }
        public Builder revenueGrowthPercent(Double v) { this.revenueGrowthPercent = v; return this; }
        public Builder orderGrowthPercent(Double v) { this.orderGrowthPercent = v; return this; }
        public Builder totalTitles(int v) { this.totalTitles = v; return this; }
        public Builder totalStock(int v) { this.totalStock = v; return this; }
        public Builder lowStockTitleCount(int v) { this.lowStockTitleCount = v; return this; }
        public Builder slowMovingStockCount(int v) { this.slowMovingStockCount = v; return this; }
        public Builder slowMovingStockValue(double v) { this.slowMovingStockValue = v; return this; }
        public Builder topSellingBooks(List<TopBookMetric> v) {
            this.topSellingBooks = v != null ? v : Collections.emptyList();
            return this;
        }
        public Builder lowStockBooks(List<LowStockBookMetric> v) {
            this.lowStockBooks = v != null ? v : Collections.emptyList();
            return this;
        }
        public Builder slowMovingBooks(List<SlowMovingBookMetric> v) {
            this.slowMovingBooks = v != null ? v : Collections.emptyList();
            return this;
        }
        public Builder consignmentPendingReview(int v) { this.consignmentPendingReview = v; return this; }
        public Builder consignmentNeedMoreInfo(int v) { this.consignmentNeedMoreInfo = v; return this; }
        public Builder consignmentListed(int v) { this.consignmentListed = v; return this; }
        public Builder consignmentSoldInPeriod(int v) { this.consignmentSoldInPeriod = v; return this; }
        public Builder totalCoinsRewarded(long v) { this.totalCoinsRewarded = v; return this; }
        public Builder totalCoinsSpent(long v) { this.totalCoinsSpent = v; return this; }
        public Builder totalCustomers(int v) { this.totalCustomers = v; return this; }
        public Builder averageRating(double v) { this.averageRating = v; return this; }
        public Builder totalVisibleReviews(int v) { this.totalVisibleReviews = v; return this; }
        public Builder lowRatingReviews(int v) { this.lowRatingReviews = v; return this; }
        public Builder unrepliedReviews(int v) { this.unrepliedReviews = v; return this; }

        public AdminAnalyticsSnapshot build() {
            return new AdminAnalyticsSnapshot(this);
        }
    }
}
