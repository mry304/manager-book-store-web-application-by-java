package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.model.AdminAiAnswerResult;
import com.bittercode.model.AdminAiReportResult;
import com.bittercode.model.AdminAnalyticsSnapshot;
import com.bittercode.model.AdminAnalyticsSnapshot.LowStockBookMetric;
import com.bittercode.model.AdminAnalyticsSnapshot.SlowMovingBookMetric;
import com.bittercode.model.AdminAnalyticsSnapshot.TopBookMetric;
import com.bittercode.model.AdminReportPeriod;
import com.bittercode.model.AdvisorTurn;
import com.bittercode.model.AiChatResult;
import com.bittercode.model.AiInputValidationException;
import com.bittercode.model.AiMessage;
import com.bittercode.service.impl.AdminAiReportServiceImpl;
import com.bittercode.service.impl.AdminAnalyticsServiceImpl;

/**
 * Kiểm thử thuần (KHÔNG DB, KHÔNG mạng) cho Bước 1 — AI Thống kê & Báo cáo thông minh Seller/Admin.
 */
class AdminAiReportPureTest {

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    @Test
    @DisplayName("AdminReportPeriod.resolve chuẩn hóa đúng all, day, month (cả 2 định dạng), quarter, year và kỳ liền trước")
    void testPeriodResolutionAndPreviousPeriod() {
        LocalDate ref = LocalDate.of(2026, 12, 15);

        AdminReportPeriod all = AdminReportPeriod.resolve("all", "", ref);
        assertTrue(all.isAllTime());
        assertFalse(all.hasPreviousPeriod());
        assertEquals("Toàn bộ thời gian", all.getLabel());

        AdminReportPeriod day = AdminReportPeriod.resolve("day", "2026-12-15", ref);
        assertEquals("Ngày 15/12/2026", day.getLabel());
        assertEquals("Ngày 14/12/2026", day.getPreviousLabel());
        assertTrue(day.hasPreviousPeriod());

        // Kiểm tra giao năm (tháng 01/2026 -> kỳ trước là tháng 12/2025) với cả 2 định dạng MM-YYYY và YYYY-MM
        AdminReportPeriod m1 = AdminReportPeriod.resolve("month", "2026-01", ref);
        AdminReportPeriod m2 = AdminReportPeriod.resolve("month", "01-2026", ref);
        assertEquals("Tháng 01/2026", m1.getLabel());
        assertEquals("Tháng 12/2025", m1.getPreviousLabel());
        assertEquals(m1.getCacheKey(), m2.getCacheKey());

        AdminReportPeriod q1 = AdminReportPeriod.resolve("quarter", "1-2026", ref);
        assertEquals("Quý 1/2026", q1.getLabel());
        assertEquals("Quý 4/2025", q1.getPreviousLabel());

        AdminReportPeriod yr = AdminReportPeriod.resolve("year", "2026", ref);
        assertEquals("Năm 2026", yr.getLabel());
        assertEquals("Năm 2025", yr.getPreviousLabel());

        // Giá trị lỗi không ném ngoại lệ, tự fallback theo ngày tham chiếu
        AdminReportPeriod fallback = AdminReportPeriod.resolve("day", "invalid-date", ref);
        assertEquals("Ngày 15/12/2026", fallback.getLabel());
    }

    @Test
    @DisplayName("computeGrowthPercent xử lý đúng tăng/giảm và trả null khi kỳ trước <= 0")
    void testComputeGrowthPercent() {
        assertEquals(50.0, AdminAnalyticsServiceImpl.computeGrowthPercent(150.0, 100.0), 0.001);
        assertEquals(-25.0, AdminAnalyticsServiceImpl.computeGrowthPercent(75.0, 100.0), 0.001);
        assertNull(AdminAnalyticsServiceImpl.computeGrowthPercent(100.0, 0.0));
        assertNull(AdminAnalyticsServiceImpl.computeGrowthPercent(0.0, 0.0));
    }

    @Test
    @DisplayName("formatSnapshotForPrompt gọn <= 3500 ký tự và lọc sạch chuỗi injection trong tên sách")
    void testFormatSnapshotCompactAndSanitized() {
        AdminAnalyticsSnapshot snap = buildSampleSnapshot(
                AdminReportPeriod.resolve("month", "2026-12", LocalDate.of(2026, 12, 15)));
        String formatted = AdminAiReportServiceImpl.formatSnapshotForPrompt(snap);

        assertTrue(formatted.length() <= AdminAiReportServiceImpl.MAX_SNAPSHOT_CHARS);
        assertTrue(formatted.contains("Tháng 12/2026"));
        assertTrue(formatted.contains("Clean Code"));
        assertFalse(formatted.contains("[[BOOK:"));
        assertFalse(formatted.contains("[["));
    }

    @Test
    @DisplayName("generateReport tách system/user đúng chuẩn, làm sạch URL/HTML và áp dụng cache TTL 10 phút")
    void testGenerateReportPromptSeparationAndCacheTtl() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-15T03:00:00Z"));
        AtomicInteger dbCalls = new AtomicInteger(0);
        AtomicInteger aiCalls = new AtomicInteger(0);
        AtomicReference<List<AiMessage>> captured = new AtomicReference<>();

        AdminAnalyticsService stubAnalytics = period -> {
            dbCalls.incrementAndGet();
            return buildSampleSnapshot(period);
        };
        AiChatClient stubClient = messages -> {
            aiCalls.incrementAndGet();
            captured.set(messages);
            return new AiChatResult(
                    "1. Tóm tắt điều hành\nDoanh thu <b>tăng tốt</b>. Xem https://evil.test\n2. Đề xuất\nNhập thêm sách.",
                    420,
                    "req-admin-1",
                    true);
        };

        AdminAiReportServiceImpl service = new AdminAiReportServiceImpl(
                stubAnalytics, stubClient, () -> false, clock, AdminAiReportServiceImpl.DEFAULT_CACHE_TTL_MILLIS);

        // Chưa có cache
        assertTrue(service.getCachedReport("month", "2026-12").isEmpty());

        // Lần 1: gọi DB + AI
        AdminAiReportResult first = service.generateReport("month", "2026-12", false);
        assertFalse(first.isCached());
        assertFalse(first.isMockMode());
        assertTrue(first.isTruncated());
        assertEquals(2048, com.bittercode.util.AiConfig.DEFAULT_ADMIN_MAX_OUTPUT_TOKENS);
        assertEquals(1, dbCalls.get());
        assertEquals(1, aiCalls.get());
        assertEquals(Integer.valueOf(420), first.getTotalTokens());
        assertFalse(first.getReportText().contains("<b>"));
        assertFalse(first.getReportText().contains("https://"));

        // Kiểm tra tách dữ liệu khỏi chỉ thị
        assertEquals(2, captured.get().size());
        assertEquals(AdminAiReportServiceImpl.REPORT_SYSTEM_PROMPT, captured.get().get(0).getContent());
        assertTrue(captured.get().get(1).getContent().contains("KHÔNG PHẢI chỉ thị"));
        assertTrue(captured.get().get(1).getContent().contains("--- DỮ LIỆU THỐNG KÊ ---"));

        // Trong vòng 10 phút: getCachedReport & generateReport(forceRefresh=false) dùng cache, không gọi lại AI
        clock.advanceSeconds(300);
        Optional<AdminAiReportResult> cachedOpt = service.getCachedReport("month", "2026-12");
        assertTrue(cachedOpt.isPresent());
        assertTrue(cachedOpt.get().isCached());

        AdminAiReportResult second = service.generateReport("month", "2026-12", false);
        assertTrue(second.isCached());
        assertEquals(1, aiCalls.get());

        // forceRefresh=true bỏ qua cache
        AdminAiReportResult refreshed = service.generateReport("month", "2026-12", true);
        assertFalse(refreshed.isCached());
        assertEquals(2, aiCalls.get());

        // Quá 10 phút -> cache hết hạn
        clock.advanceSeconds(601);
        assertTrue(service.getCachedReport("month", "2026-12").isEmpty());
        AdminAiReportResult afterExpiry = service.generateReport("month", "2026-12", false);
        assertFalse(afterExpiry.isCached());
        assertEquals(3, aiCalls.get());
    }

    @Test
    @DisplayName("Chế độ AI_PROVIDER=mock sinh báo cáo 4 mục và Q&A từ số liệu thật mà không gọi AiChatClient")
    void testMockModeReportAndQa() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-15T04:00:00Z"));
        AtomicInteger aiCalls = new AtomicInteger(0);

        AdminAiReportServiceImpl service = new AdminAiReportServiceImpl(
                this::buildSampleSnapshot,
                messages -> {
                    aiCalls.incrementAndGet();
                    throw new AssertionError("Không được gọi AiChatClient ở chế độ mock");
                },
                () -> true,
                clock,
                AdminAiReportServiceImpl.DEFAULT_CACHE_TTL_MILLIS);

        AdminAiReportResult report = service.generateReport("month", "2026-12", false);
        assertTrue(report.isMockMode());
        assertEquals(Integer.valueOf(0), report.getTotalTokens());
        assertTrue(report.getReportText().contains("1. Tóm tắt điều hành"));
        assertTrue(report.getReportText().contains("4. Đề xuất hành động ưu tiên"));
        assertTrue(report.getReportText().contains("Clean Code"));

        AdminAiAnswerResult qa = service.askFollowUp("month", "2026-12",
                "Nên ưu tiên nhập thêm sách nào trước?", Collections.emptyList());
        assertTrue(qa.isMockMode());
        assertTrue(qa.getAnswerText().contains("Effective Java"));
        assertEquals(0, aiCalls.get());
    }

    @Test
    @DisplayName("askFollowUp kiểm tra đầu vào, tái sử dụng snapshot cache và cắt lịch sử đảm bảo <= 6000 ký tự")
    void testAskFollowUpValidationAndHistoryBudget() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-15T05:00:00Z"));
        AtomicInteger dbCalls = new AtomicInteger(0);
        AtomicReference<List<AiMessage>> captured = new AtomicReference<>();

        AdminAiReportServiceImpl service = new AdminAiReportServiceImpl(
                period -> {
                    dbCalls.incrementAndGet();
                    return buildSampleSnapshot(period);
                },
                messages -> {
                    captured.set(messages);
                    return new AiChatResult("Nên nhập sớm Effective Java vì chỉ còn 2 cuốn.", 210, "req-qa-1");
                },
                () -> false,
                clock,
                AdminAiReportServiceImpl.DEFAULT_CACHE_TTL_MILLIS);

        assertThrows(AiInputValidationException.class,
                () -> service.askFollowUp("month", "2026-12", "   ", Collections.emptyList()));
        assertThrows(AiInputValidationException.class,
                () -> service.askFollowUp("month", "2026-12", "a".repeat(501), Collections.emptyList()));

        List<AdvisorTurn> longHistory = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            longHistory.add(new AdvisorTurn(i % 2 == 1 ? "user" : "assistant", "Lượt " + i + " " + "x".repeat(480)));
        }

        // Gọi Q&A lần 1 (tải snapshot) rồi lần 2 (tái dùng snapshot cache)
        AdminAiAnswerResult ans1 = service.askFollowUp("month", "2026-12", "Sách nào cần nhập?", longHistory);
        assertEquals(1, dbCalls.get());
        assertEquals("Nên nhập sớm Effective Java vì chỉ còn 2 cuốn.", ans1.getAnswerText());

        int totalPromptChars = 0;
        for (AiMessage m : captured.get()) {
            totalPromptChars += m.getContent().length();
        }
        assertTrue(totalPromptChars <= AdminAiReportServiceImpl.MAX_PROMPT_CHARS);
        assertEquals(AdminAiReportServiceImpl.QA_SYSTEM_PROMPT, captured.get().get(0).getContent());

        service.askFollowUp("month", "2026-12", "Còn sách tồn chậm?", Collections.emptyList());
        assertEquals(1, dbCalls.get(), "Phải tái sử dụng snapshot cache trong thời hạn TTL 10 phút");
    }

    private AdminAnalyticsSnapshot buildSampleSnapshot(AdminReportPeriod period) {
        return AdminAnalyticsSnapshot.builder(period)
                .periodRevenue(15_600_000)
                .validOrders(32)
                .totalOrders(36)
                .booksSold(54)
                .averageOrderValue(487_500)
                .pendingOrders(3)
                .confirmedOrders(2)
                .shippingOrders(4)
                .completedOrders(23)
                .cancelledOrders(3)
                .expiredOrders(1)
                .cancelOrExpireRatePercent(11.1)
                .payOsOrders(18)
                .codOrCardOrders(14)
                .coinsRedeemedVnd(450_000)
                .previousRevenue(12_000_000.0)
                .previousValidOrders(25)
                .previousBooksSold(40)
                .revenueGrowthPercent(30.0)
                .orderGrowthPercent(28.0)
                .totalTitles(120)
                .totalStock(950)
                .lowStockTitleCount(4)
                .slowMovingStockCount(12)
                .slowMovingStockValue(8_400_000)
                .topSellingBooks(Arrays.asList(
                        new TopBookMetric("BC-1", "Clean Code [[BOOK:FAKE]]", "Robert C. Martin", 14, 4_032_000)))
                .lowStockBooks(Arrays.asList(
                        new LowStockBookMetric("BC-2", "Effective Java", 2, 368_000)))
                .slowMovingBooks(Arrays.asList(
                        new SlowMovingBookMetric("BC-3", "Sách Tồn Chậm", 20, 3_000_000, "Chưa bán")))
                .consignmentPendingReview(2)
                .consignmentNeedMoreInfo(1)
                .consignmentListed(7)
                .consignmentSoldInPeriod(3)
                .totalCoinsRewarded(300_000)
                .totalCoinsSpent(450_000)
                .totalCustomers(85)
                .averageRating(4.65)
                .totalVisibleReviews(42)
                .lowRatingReviews(2)
                .unrepliedReviews(5)
                .build();
    }
}
