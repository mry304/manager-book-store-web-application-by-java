package com.bittercode.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.bittercode.model.AdminAiAnswerResult;
import com.bittercode.model.AdminAiReportResult;
import com.bittercode.model.AdminAnalyticsSnapshot;
import com.bittercode.model.AdvisorTurn;
import com.bittercode.model.AiException;
import com.bittercode.model.AiInputValidationException;
import com.bittercode.service.AssistantApiHandler.ApiResponse;
import com.bittercode.service.impl.AdminAiReportServiceImpl;
import com.bittercode.service.impl.BookAdvisorServiceImpl;
import com.bittercode.util.AiConfig;
import com.bittercode.util.AiRateLimiter;
import com.bittercode.util.AiRateLimiter.AcquireResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Lớp xử lý nghiệp vụ các endpoint JSON /api/admin/ai-report/* (chỉ dành cho SELLER),
 * tách khỏi HttpServletRequest/Response để kiểm thử thuần bằng JUnit 5.
 *
 * Dùng chung AiRateLimiter.getDefault() (trần AI_RATE_GLOBAL_PER_DAY=80 toàn hệ thống)
 * với khóa có tiền tố "seller:" và KHÔNG trừ lượt khi trả báo cáo từ cache 10 phút.
 */
public class AdminAiReportApiHandler {

    private static final Logger LOGGER = Logger.getLogger(AdminAiReportApiHandler.class.getName());
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static final String SELLER_RATE_KEY_PREFIX = "seller:";
    public static final int MAX_QA_HISTORY_TURNS = 6;

    private final AdminAiReportService reportService;
    private final AiRateLimiter rateLimiter;
    private final BooleanSupplier aiReadySupplier;
    private final BooleanSupplier mockModeSupplier;
    private final Set<String> inFlightSellers = ConcurrentHashMap.newKeySet();

    public AdminAiReportApiHandler() {
        this(new AdminAiReportServiceImpl(),
                AiRateLimiter.getDefault(),
                AiConfig::isReady,
                AiConfig::isMockProvider);
    }

    public AdminAiReportApiHandler(AdminAiReportService reportService,
                                   AiRateLimiter rateLimiter,
                                   BooleanSupplier aiReadySupplier,
                                   BooleanSupplier mockModeSupplier) {
        if (reportService == null || rateLimiter == null || aiReadySupplier == null || mockModeSupplier == null) {
            throw new IllegalArgumentException("Dependencies must not be null");
        }
        this.reportService = reportService;
        this.rateLimiter = rateLimiter;
        this.aiReadySupplier = aiReadySupplier;
        this.mockModeSupplier = mockModeSupplier;
    }

    /**
     * GET /api/admin/ai-report/init
     */
    public ApiResponse handleInit(String csrfToken) {
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("maxQuestionLength", BookAdvisorServiceImpl.MAX_USER_MESSAGE_CHARS);
        limits.put("maxHistoryTurns", MAX_QA_HISTORY_TURNS);
        limits.put("cacheTtlMinutes", AdminAiReportServiceImpl.DEFAULT_CACHE_TTL_MILLIS / 60_000L);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("csrfToken", csrfToken != null ? csrfToken : "");
        body.put("aiReady", aiReadySupplier.getAsBoolean());
        body.put("mockMode", mockModeSupplier.getAsBoolean());
        body.put("limits", limits);
        return ApiResponse.ok(body);
    }

    /**
     * POST /api/admin/ai-report/generate
     * Body JSON: {filterType?, filterValue?, forceRefresh?}
     */
    public ApiResponse handleGenerate(String sellerUsername, String contentType, String rawBody) {
        String normalizedUser = normalizeSellerKey(sellerUsername);
        if (!AssistantApiHandler.isJsonContentType(contentType)) {
            return ApiResponse.error(415, "Content-Type phải là application/json.");
        }

        JsonNode root = parseJsonObject(rawBody);
        if (root == null) {
            return ApiResponse.error(400, "Dữ liệu JSON không hợp lệ.");
        }

        String filterType = extractOptionalString(root, "filterType", "all");
        if (!isValidFilterType(filterType)) {
            return ApiResponse.error(400, "Loại kỳ lọc không hợp lệ (chỉ hỗ trợ all, day, month, quarter, year).");
        }
        String filterValue = extractOptionalString(root, "filterValue", "");
        boolean forceRefresh = root.has("forceRefresh") && root.get("forceRefresh").isBoolean()
                && root.get("forceRefresh").asBoolean();

        if (!aiReadySupplier.getAsBoolean()) {
            AiConfig.warnIfNotConfigured();
            return ApiResponse.error(503, "Trợ lý AI hiện chưa được cấu hình. Vui lòng liên hệ quản trị viên.");
        }

        // Hit cache 10 phút -> trả ngay KHÔNG trừ lượt AiRateLimiter
        if (!forceRefresh) {
            Optional<AdminAiReportResult> cached = reportService.getCachedReport(filterType, filterValue);
            if (cached.isPresent()) {
                return ApiResponse.ok(serializeReportResult(cached.get()));
            }
        }

        // Chặn gọi đồng thời theo tài khoản quản trị
        if (!inFlightSellers.add(normalizedUser)) {
            return ApiResponse.error(429, "Yêu cầu phân tích trước đó vẫn đang được xử lý. Vui lòng chờ hoàn tất rồi thử lại.");
        }

        try {
            // Dùng chung trần AI_RATE_GLOBAL_PER_DAY với Trợ lý AI khách hàng
            AcquireResult acquire = rateLimiter.tryAcquire(SELLER_RATE_KEY_PREFIX + normalizedUser);
            if (!acquire.isAllowed()) {
                Map<String, String> headers = Collections.singletonMap(
                        "Retry-After", String.valueOf(acquire.getRetryAfterSeconds()));
                return ApiResponse.error(429, acquire.getUserMessage(), headers);
            }

            AdminAiReportResult result = reportService.generateReport(filterType, filterValue, forceRefresh);
            return ApiResponse.ok(serializeReportResult(result));
        } catch (AiException e) {
            LOGGER.warning("[AdminAiReportApiHandler] AI error in generate (" + e.getClass().getSimpleName()
                    + ", httpStatus=" + e.getHttpStatus() + "): " + e.getTechnicalDetail());
            return AssistantApiHandler.mapAiExceptionToResponse(e);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[AdminAiReportApiHandler] Unexpected error in handleGenerate", e);
            return ApiResponse.error(500, "Không thể tạo báo cáo AI lúc này. Vui lòng thử lại sau.");
        } finally {
            inFlightSellers.remove(normalizedUser);
        }
    }

    /**
     * POST /api/admin/ai-report/ask
     * Body JSON: {filterType?, filterValue?, question, history?: [{role, content}]}
     */
    public ApiResponse handleAsk(String sellerUsername, String contentType, String rawBody) {
        String normalizedUser = normalizeSellerKey(sellerUsername);
        if (!AssistantApiHandler.isJsonContentType(contentType)) {
            return ApiResponse.error(415, "Content-Type phải là application/json.");
        }

        JsonNode root = parseJsonObject(rawBody);
        if (root == null) {
            return ApiResponse.error(400, "Dữ liệu JSON không hợp lệ.");
        }

        String filterType = extractOptionalString(root, "filterType", "all");
        if (!isValidFilterType(filterType)) {
            return ApiResponse.error(400, "Loại kỳ lọc không hợp lệ (chỉ hỗ trợ all, day, month, quarter, year).");
        }
        String filterValue = extractOptionalString(root, "filterValue", "");

        if (!root.has("question") || !root.get("question").isTextual()) {
            return ApiResponse.error(400, "Vui lòng nhập câu hỏi phân tích số liệu.");
        }

        String cleanQuestion;
        try {
            cleanQuestion = BookAdvisorServiceImpl.validateAndNormalizeUserMessage(root.get("question").asText());
        } catch (AiInputValidationException e) {
            return AssistantApiHandler.mapAiExceptionToResponse(e);
        }

        List<AdvisorTurn> history = parseHistoryArray(root.get("history"));

        if (!aiReadySupplier.getAsBoolean()) {
            AiConfig.warnIfNotConfigured();
            return ApiResponse.error(503, "Trợ lý AI hiện chưa được cấu hình. Vui lòng liên hệ quản trị viên.");
        }

        if (!inFlightSellers.add(normalizedUser)) {
            return ApiResponse.error(429, "Yêu cầu phân tích trước đó vẫn đang được xử lý. Vui lòng chờ hoàn tất rồi thử lại.");
        }

        try {
            AcquireResult acquire = rateLimiter.tryAcquire(SELLER_RATE_KEY_PREFIX + normalizedUser);
            if (!acquire.isAllowed()) {
                Map<String, String> headers = Collections.singletonMap(
                        "Retry-After", String.valueOf(acquire.getRetryAfterSeconds()));
                return ApiResponse.error(429, acquire.getUserMessage(), headers);
            }

            AdminAiAnswerResult result = reportService.askFollowUp(filterType, filterValue, cleanQuestion, history);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("periodLabel", result.getPeriodLabel());
            body.put("answer", result.getAnswerText());
            body.put("mockMode", result.isMockMode());
            body.put("generatedAt", result.getGeneratedAtIso());
            body.put("totalTokens", result.getTotalTokens());
            return ApiResponse.ok(body);
        } catch (AiException e) {
            LOGGER.warning("[AdminAiReportApiHandler] AI error in ask (" + e.getClass().getSimpleName()
                    + ", httpStatus=" + e.getHttpStatus() + "): " + e.getTechnicalDetail());
            return AssistantApiHandler.mapAiExceptionToResponse(e);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[AdminAiReportApiHandler] Unexpected error in handleAsk", e);
            return ApiResponse.error(500, "Không thể xử lý câu hỏi phân tích lúc này. Vui lòng thử lại sau.");
        } finally {
            inFlightSellers.remove(normalizedUser);
        }
    }

    public static boolean isValidFilterType(String filterType) {
        if (filterType == null) {
            return false;
        }
        String f = filterType.trim().toLowerCase(Locale.ROOT);
        return "all".equals(f) || "day".equals(f) || "month".equals(f)
                || "quarter".equals(f) || "year".equals(f);
    }

    private static JsonNode parseJsonObject(String rawBody) {
        if (rawBody == null || rawBody.trim().isEmpty()) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(rawBody);
            return (node != null && node.isObject()) ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String extractOptionalString(JsonNode root, String field, String defaultValue) {
        if (!root.has(field) || root.get(field).isNull()) {
            return defaultValue;
        }
        JsonNode node = root.get(field);
        if (!node.isTextual()) {
            return defaultValue;
        }
        String val = node.asText().trim();
        return val.isEmpty() ? defaultValue : val;
    }

    private static List<AdvisorTurn> parseHistoryArray(JsonNode historyNode) {
        if (historyNode == null || !historyNode.isArray() || historyNode.isEmpty()) {
            return Collections.emptyList();
        }
        List<AdvisorTurn> turns = new ArrayList<>();
        for (JsonNode item : historyNode) {
            if (item != null && item.isObject()
                    && item.has("role") && item.get("role").isTextual()
                    && item.has("content") && item.get("content").isTextual()) {
                turns.add(new AdvisorTurn(item.get("role").asText(), item.get("content").asText()));
            }
        }
        return BookAdvisorServiceImpl.trimHistory(turns);
    }

    private static Map<String, Object> serializeReportResult(AdminAiReportResult result) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cached", result.isCached());
        body.put("mockMode", result.isMockMode());
        body.put("truncated", result.isTruncated());
        body.put("generatedAt", result.getGeneratedAtIso());
        body.put("filterType", result.getFilterType());
        body.put("filterValue", result.getFilterValue());
        body.put("periodLabel", result.getPeriodLabel());
        body.put("totalTokens", result.getTotalTokens());
        body.put("report", result.getReportText());
        body.put("snapshot", serializeSnapshotSummary(result.getSnapshot()));
        return body;
    }

    private static Map<String, Object> serializeSnapshotSummary(AdminAnalyticsSnapshot s) {
        if (s == null) {
            return Collections.emptyMap();
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("periodRevenue", s.getPeriodRevenue());
        m.put("validOrders", s.getValidOrders());
        m.put("totalOrders", s.getTotalOrders());
        m.put("booksSold", s.getBooksSold());
        m.put("averageOrderValue", s.getAverageOrderValue());
        m.put("pendingOrders", s.getPendingOrders());
        m.put("confirmedOrders", s.getConfirmedOrders());
        m.put("cancelOrExpireRatePercent", Math.round(s.getCancelOrExpireRatePercent() * 10.0) / 10.0);
        m.put("previousLabel", s.getPeriod().getPreviousLabel());
        m.put("previousRevenue", s.getPreviousRevenue());
        m.put("revenueGrowthPercent", roundNullableOneDecimal(s.getRevenueGrowthPercent()));
        m.put("orderGrowthPercent", roundNullableOneDecimal(s.getOrderGrowthPercent()));
        m.put("lowStockTitleCount", s.getLowStockTitleCount());
        m.put("slowMovingStockCount", s.getSlowMovingStockCount());
        m.put("slowMovingStockValue", s.getSlowMovingStockValue());
        m.put("consignmentPendingReview", s.getConsignmentPendingReview());
        m.put("consignmentNeedMoreInfo", s.getConsignmentNeedMoreInfo());
        m.put("unrepliedReviews", s.getUnrepliedReviews());
        m.put("lowRatingReviews", s.getLowRatingReviews());
        return m;
    }

    private static Double roundNullableOneDecimal(Double value) {
        if (value == null) {
            return null;
        }
        return Math.round(value * 10.0) / 10.0;
    }

    private static String normalizeSellerKey(String sellerUsername) {
        if (sellerUsername == null || sellerUsername.trim().isEmpty()) {
            return "seller";
        }
        return sellerUsername.trim().toLowerCase(Locale.ROOT);
    }
}
