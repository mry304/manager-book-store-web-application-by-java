package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.model.AdminAiAnswerResult;
import com.bittercode.model.AdminAiReportResult;
import com.bittercode.model.AdminAnalyticsSnapshot;
import com.bittercode.model.AdminReportPeriod;
import com.bittercode.model.AdvisorTurn;
import com.bittercode.model.AiException;
import com.bittercode.model.AiRateLimitException;
import com.bittercode.model.AiUnavailableException;
import com.bittercode.service.AssistantApiHandler.ApiResponse;
import com.bittercode.util.AiRateLimiter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Kiểm thử thuần (KHÔNG DB, KHÔNG mạng) cho AdminAiReportApiHandler (Bước 2).
 */
class AdminAiReportEndpointPureTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String JSON_CT = "application/json; charset=UTF-8";

    @Test
    @DisplayName("handleInit trả csrfToken, trạng thái aiReady/mockMode và limits chuẩn")
    void testHandleInit() throws Exception {
        StubAdminAiReportService stub = new StubAdminAiReportService();
        AdminAiReportApiHandler handler = new AdminAiReportApiHandler(
                stub, new AiRateLimiter(3, 15, 80), () -> true, () -> true);

        ApiResponse res = handler.handleInit("csrf-abc-123");
        assertEquals(200, res.getStatusCode());

        JsonNode json = MAPPER.readTree(AssistantApiHandler.toJson(res.getBody()));
        assertEquals("csrf-abc-123", json.get("csrfToken").asText());
        assertTrue(json.get("aiReady").asBoolean());
        assertTrue(json.get("mockMode").asBoolean());
        assertEquals(500, json.get("limits").get("maxQuestionLength").asInt());
        assertEquals(6, json.get("limits").get("maxHistoryTurns").asInt());
        assertEquals(10, json.get("limits").get("cacheTtlMinutes").asInt());
    }

    @Test
    @DisplayName("handleGenerate & handleAsk kiểm tra Content-Type (415), JSON lỗi / filterType lỗi / câu hỏi rỗng (400)")
    void testValidationErrors() {
        StubAdminAiReportService stub = new StubAdminAiReportService();
        AdminAiReportApiHandler handler = new AdminAiReportApiHandler(
                stub, new AiRateLimiter(3, 15, 80), () -> true, () -> false);

        assertEquals(415, handler.handleGenerate("admin", "text/plain", "{}").getStatusCode());
        assertEquals(400, handler.handleGenerate("admin", JSON_CT, "{bad").getStatusCode());
        assertEquals(400, handler.handleGenerate("admin", JSON_CT, "{\"filterType\":\"weekly\"}").getStatusCode());

        assertEquals(415, handler.handleAsk("admin", "text/plain", "{\"question\":\"hi\"}").getStatusCode());
        assertEquals(400, handler.handleAsk("admin", JSON_CT, "[]").getStatusCode());
        assertEquals(400, handler.handleAsk("admin", JSON_CT, "{\"filterType\":\"invalid\",\"question\":\"hi\"}").getStatusCode());
        assertEquals(400, handler.handleAsk("admin", JSON_CT, "{\"question\":\"   \"}").getStatusCode());
        assertEquals(400, handler.handleAsk("admin", JSON_CT, "{\"question\":\"" + "x".repeat(501) + "\"}").getStatusCode());
    }

    @Test
    @DisplayName("Hit cache 10 phút trả 200 ngay và KHÔNG trừ lượt AiRateLimiter")
    void testCacheHitDoesNotConsumeRateLimit() throws Exception {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-15T03:00:00Z"), ZoneOffset.UTC);
        // Cho phép tối đa 1 lượt toàn cục để chứng minh cache hit không tiêu thụ lượt nào
        AiRateLimiter tightLimiter = new AiRateLimiter(1, 1, 1, fixedClock);
        StubAdminAiReportService stub = new StubAdminAiReportService();
        stub.cachedResult = sampleReportResult(true);

        AdminAiReportApiHandler handler = new AdminAiReportApiHandler(
                stub, tightLimiter, () -> true, () -> false);

        // Gọi 3 lần liên tiếp với forceRefresh=false -> cả 3 đều hit cache, không bị 429
        for (int i = 0; i < 3; i++) {
            ApiResponse res = handler.handleGenerate("admin", JSON_CT,
                    "{\"filterType\":\"month\",\"filterValue\":\"2026-12\"}");
            assertEquals(200, res.getStatusCode());
            assertEquals(Boolean.TRUE, res.getBody().get("cached"));
        }
        assertEquals(0, stub.generateCalls.get());

        // Lượt forceRefresh=true tiêu thụ 1 lượt duy nhất thành công
        ApiResponse fresh = handler.handleGenerate("admin", JSON_CT,
                "{\"filterType\":\"month\",\"filterValue\":\"2026-12\",\"forceRefresh\":true}");
        assertEquals(200, fresh.getStatusCode());
        assertEquals(1, stub.generateCalls.get());

        // Lượt forceRefresh=true thứ 2 bị chặn 429 + Retry-After
        ApiResponse blocked = handler.handleGenerate("admin", JSON_CT,
                "{\"filterType\":\"month\",\"filterValue\":\"2026-12\",\"forceRefresh\":true}");
        assertEquals(429, blocked.getStatusCode());
        assertNotNull(blocked.getHeaders().get("Retry-After"));
    }

    @Test
    @DisplayName("Dùng chung trần AI_RATE_GLOBAL_PER_DAY giữa khách hàng và Seller/Admin")
    void testSharedGlobalRateLimitWithCustomer() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-15T04:00:00Z"), ZoneOffset.UTC);
        // Trần toàn hệ thống = 2 lượt/ngày
        AiRateLimiter sharedLimiter = new AiRateLimiter(5, 10, 2, fixedClock);
        assertTrue(sharedLimiter.tryAcquire("customer_a").isAllowed());
        assertTrue(sharedLimiter.tryAcquire("customer_b").isAllowed());

        // Đã hết trần toàn hệ thống -> Seller gọi generate (chưa cache) cũng bị chặn 429
        StubAdminAiReportService stub = new StubAdminAiReportService();
        AdminAiReportApiHandler handler = new AdminAiReportApiHandler(
                stub, sharedLimiter, () -> true, () -> false);

        ApiResponse res = handler.handleGenerate("admin", JSON_CT, "{\"filterType\":\"all\"}");
        assertEquals(429, res.getStatusCode());
        assertNotNull(res.getHeaders().get("Retry-After"));
        assertEquals(0, stub.generateCalls.get());
    }

    @Test
    @DisplayName("Chặn gọi đồng thời theo tài khoản admin (429) và luôn giải phóng khóa trong finally")
    void testConcurrentGenerateBlockedAndReleased() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        StubAdminAiReportService slowStub = new StubAdminAiReportService() {
            @Override
            public AdminAiReportResult generateReport(String filterType, String filterValue, boolean forceRefresh)
                    throws AiException {
                entered.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new AiUnavailableException("AI tạm gián đoạn", "simulated timeout", 503);
            }
        };

        AdminAiReportApiHandler handler = new AdminAiReportApiHandler(
                slowStub, new AiRateLimiter(10, 20, 100), () -> true, () -> false);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<ApiResponse> f1 = pool.submit(() ->
                    handler.handleGenerate("admin", JSON_CT, "{\"filterType\":\"all\"}"));
            assertTrue(entered.await(3, TimeUnit.SECONDS));

            ApiResponse concurrent = handler.handleGenerate("admin", JSON_CT, "{\"filterType\":\"all\"}");
            assertEquals(429, concurrent.getStatusCode());
            assertTrue(concurrent.getBody().get("message").toString().contains("đang được xử lý"));

            release.countDown();
            ApiResponse r1 = f1.get(3, TimeUnit.SECONDS);
            assertEquals(503, r1.getStatusCode());
        } finally {
            pool.shutdownNow();
        }

        // Khóa đã được giải phóng sau finally
        ApiResponse after = handler.handleGenerate("admin", JSON_CT, "{\"filterType\":\"all\"}");
        assertEquals(503, after.getStatusCode());
    }

    @Test
    @DisplayName("handleAsk truyền history đã cắt, trả JSON chuẩn và ánh xạ AiRateLimitException -> 429 + Retry-After")
    void testHandleAskSuccessAndAiErrorMapping() throws Exception {
        AtomicReference<List<AdvisorTurn>> capturedHistory = new AtomicReference<>();
        StubAdminAiReportService stub = new StubAdminAiReportService() {
            @Override
            public AdminAiAnswerResult askFollowUp(String filterType, String filterValue, String question,
                                                   List<AdvisorTurn> history) throws AiException {
                capturedHistory.set(history);
                if (question.contains("429")) {
                    throw new AiRateLimitException("Quá tải Groq", "provider 429", 25L);
                }
                return new AdminAiAnswerResult("Tháng 12/2026", "Cần nhập thêm Effective Java.", false,
                        "2026-12-15T05:00:00Z", 180, "req-qa");
            }
        };

        AdminAiReportApiHandler handler = new AdminAiReportApiHandler(
                stub, new AiRateLimiter(10, 20, 100), () -> true, () -> false);

        String body = "{\"filterType\":\"month\",\"filterValue\":\"2026-12\","
                + "\"question\":\"Sách nào cần nhập?\","
                + "\"history\":[{\"role\":\"user\",\"content\":\"Doanh thu sao?\"},"
                + "{\"role\":\"assistant\",\"content\":\"Tăng 30%.\"}]}";

        ApiResponse ok = handler.handleAsk("admin", JSON_CT, body);
        assertEquals(200, ok.getStatusCode());
        assertEquals(2, capturedHistory.get().size());

        JsonNode parsed = MAPPER.readTree(AssistantApiHandler.toJson(ok.getBody()));
        assertEquals("Tháng 12/2026", parsed.get("periodLabel").asText());
        assertEquals("Cần nhập thêm Effective Java.", parsed.get("answer").asText());
        assertEquals(180, parsed.get("totalTokens").asInt());

        ApiResponse r429 = handler.handleAsk("admin", JSON_CT, "{\"question\":\"test 429\"}");
        assertEquals(429, r429.getStatusCode());
        assertEquals("25", r429.getHeaders().get("Retry-After"));
        assertFalse(r429.getBody().toString().contains("provider 429"));
    }

    @Test
    @DisplayName("Chưa cấu hình AI (không phải mock) -> trả 503 ở cả generate và ask")
    void testUnconfiguredAiReturns503() {
        StubAdminAiReportService stub = new StubAdminAiReportService();
        AdminAiReportApiHandler handler = new AdminAiReportApiHandler(
                stub, new AiRateLimiter(5, 15, 80), () -> false, () -> false);

        assertEquals(503, handler.handleGenerate("admin", JSON_CT, "{\"filterType\":\"all\"}").getStatusCode());
        assertEquals(503, handler.handleAsk("admin", JSON_CT, "{\"question\":\"Tình hình bán hàng?\"}").getStatusCode());
        assertEquals(0, stub.generateCalls.get());
    }

    private static AdminAiReportResult sampleReportResult(boolean cached) {
        AdminReportPeriod period = AdminReportPeriod.resolve("month", "2026-12", LocalDate.of(2026, 12, 15));
        AdminAnalyticsSnapshot snap = AdminAnalyticsSnapshot.builder(period)
                .periodRevenue(10_000_000)
                .validOrders(20)
                .totalOrders(22)
                .booksSold(35)
                .averageOrderValue(500_000)
                .pendingOrders(2)
                .confirmedOrders(1)
                .cancelOrExpireRatePercent(9.1)
                .previousRevenue(8_000_000.0)
                .revenueGrowthPercent(25.0)
                .orderGrowthPercent(20.0)
                .lowStockTitleCount(3)
                .slowMovingStockCount(5)
                .slowMovingStockValue(2_000_000)
                .consignmentPendingReview(1)
                .unrepliedReviews(2)
                .build();
        return new AdminAiReportResult("month", "2026-12", "Tháng 12/2026",
                "1. Tóm tắt điều hành\nDoanh thu tăng 25%.", cached, false,
                "2026-12-15T03:00:00Z", 350, "req-1", snap);
    }

    private static class StubAdminAiReportService implements AdminAiReportService {
        AdminAiReportResult cachedResult = null;
        final AtomicInteger generateCalls = new AtomicInteger(0);

        @Override
        public Optional<AdminAiReportResult> getCachedReport(String filterType, String filterValue) {
            return Optional.ofNullable(cachedResult);
        }

        @Override
        public AdminAiReportResult generateReport(String filterType, String filterValue, boolean forceRefresh)
                throws AiException {
            generateCalls.incrementAndGet();
            return sampleReportResult(false);
        }

        @Override
        public AdminAiAnswerResult askFollowUp(String filterType, String filterValue, String question,
                                               List<AdvisorTurn> history) throws AiException {
            return new AdminAiAnswerResult("Toàn bộ thời gian", "OK", false, "2026-12-15T03:00:00Z", 100, "req-qa");
        }

        @Override
        public void clearCache() {
            cachedResult = null;
        }
    }
}
