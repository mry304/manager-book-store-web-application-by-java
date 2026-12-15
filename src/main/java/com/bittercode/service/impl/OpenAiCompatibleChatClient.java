package com.bittercode.service.impl;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.bittercode.model.AiChatResult;
import com.bittercode.model.AiConfigException;
import com.bittercode.model.AiException;
import com.bittercode.model.AiMessage;
import com.bittercode.model.AiRateLimitException;
import com.bittercode.model.AiUnavailableException;
import com.bittercode.service.AiChatClient;
import com.bittercode.util.AiConfig;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Cài đặt AiChatClient gọi API OpenAI-compatible (mặc định Groq):
 * POST {AI_BASE_URL}/chat/completions.
 *
 * Dùng tham số max_completion_tokens (ưu tiên theo tài liệu Groq API, thay thế max_tokens)
 * và chỉ gửi reasoning_effort khi được cấu hình.
 * Tuyệt đối không trả hay ghi log trường reasoning nội bộ hoặc khóa API.
 */
public class OpenAiCompatibleChatClient implements AiChatClient {

    private static final Logger LOGGER = Logger.getLogger(OpenAiCompatibleChatClient.class.getName());
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final boolean useDynamicConfig;
    private final boolean useAdminProfile;
    private final String fixedBaseUrl;
    private final String fixedApiKey;
    private final String fixedModel;
    private final int fixedMaxOutputTokens;
    private final Duration fixedTimeout;
    private final String fixedReasoningEffort;
    private final HttpClient fixedHttpClient;

    private volatile HttpClient cachedDynamicClient;
    private volatile int cachedDynamicTimeoutSeconds = -1;

    /**
     * Constructor mặc định đọc cấu hình động từ AiConfig.
     */
    public OpenAiCompatibleChatClient() {
        this(false);
    }

    private OpenAiCompatibleChatClient(boolean useAdminProfile) {
        this.useDynamicConfig = true;
        this.useAdminProfile = useAdminProfile;
        this.fixedBaseUrl = null;
        this.fixedApiKey = null;
        this.fixedModel = null;
        this.fixedMaxOutputTokens = 0;
        this.fixedTimeout = null;
        this.fixedReasoningEffort = null;
        this.fixedHttpClient = null;
    }

    /**
     * Client dùng cấu hình động tối ưu cho báo cáo thống kê Admin (max_completion_tokens=2048, reasoning_effort=low).
     */
    public static OpenAiCompatibleChatClient forAdminReports() {
        return new OpenAiCompatibleChatClient(true);
    }

    /**
     * Constructor nhận cấu hình tường minh (tiện cho kiểm thử với HttpServer cục bộ).
     */
    public OpenAiCompatibleChatClient(String baseUrl, String apiKey, String model,
                                      int maxOutputTokens, Duration timeout, String reasoningEffort) {
        this.useDynamicConfig = false;
        this.useAdminProfile = false;
        this.fixedBaseUrl = normalizeBaseUrl(baseUrl);
        this.fixedApiKey = apiKey != null ? apiKey.trim() : "";
        this.fixedModel = model != null ? model.trim() : "";
        this.fixedMaxOutputTokens = maxOutputTokens > 0 ? maxOutputTokens : AiConfig.DEFAULT_MAX_OUTPUT_TOKENS;
        this.fixedTimeout = (timeout != null && !timeout.isNegative() && !timeout.isZero())
                ? timeout
                : Duration.ofSeconds(AiConfig.DEFAULT_TIMEOUT_SECONDS);
        this.fixedReasoningEffort = reasoningEffort != null ? reasoningEffort.trim() : "";
        this.fixedHttpClient = HttpClient.newBuilder()
                .connectTimeout(this.fixedTimeout)
                .build();
    }

    @Override
    public AiChatResult chat(List<AiMessage> messages) throws AiException {
        if (messages == null || messages.isEmpty()) {
            throw new AiException("Danh sách tin nhắn gửi AI không hợp lệ.", "messages is null or empty", 400);
        }

        String baseUrl = useDynamicConfig ? AiConfig.getBaseUrl() : fixedBaseUrl;
        String apiKey = useDynamicConfig ? AiConfig.getApiKey() : fixedApiKey;
        String model = useDynamicConfig ? AiConfig.getModel() : fixedModel;
        int maxOutputTokens = useDynamicConfig
                ? (useAdminProfile ? AiConfig.getAdminMaxOutputTokens() : AiConfig.getMaxOutputTokens())
                : fixedMaxOutputTokens;
        Duration timeout = useDynamicConfig ? Duration.ofSeconds(AiConfig.getTimeoutSeconds()) : fixedTimeout;
        String reasoningEffort = useDynamicConfig
                ? (useAdminProfile ? AiConfig.getAdminReasoningEffort() : AiConfig.getReasoningEffort())
                : fixedReasoningEffort;

        if (apiKey == null || apiKey.isEmpty() || baseUrl == null || baseUrl.isEmpty() || model == null || model.isEmpty()) {
            if (useDynamicConfig) {
                AiConfig.warnIfNotConfigured();
            } else {
                LOGGER.warning("[OpenAiCompatibleChatClient] AI client is not configured (missing API key/baseUrl/model).");
            }
            throw new AiConfigException(
                    "Trợ lý AI hiện chưa được cấu hình. Vui lòng liên hệ quản trị viên.",
                    "AI configuration incomplete (missing apiKey, baseUrl, or model)");
        }

        int promptChars = calculatePromptChars(messages);
        String requestJson = buildRequestBodyJson(model, messages, maxOutputTokens, reasoningEffort);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/chat/completions"))
                .timeout(timeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestJson, StandardCharsets.UTF_8))
                .build();

        HttpClient client = getHttpClient(timeout);
        HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            LOGGER.log(Level.WARNING, "[OpenAiCompatibleChatClient] Timeout calling AI API (promptChars=" + promptChars + ")", e);
            throw new AiUnavailableException(
                    "Trợ lý AI phản hồi quá chậm. Vui lòng thử lại sau ít giây.",
                    "HTTP timeout after " + timeout.toMillis() + "ms: " + e.getMessage(),
                    e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.log(Level.WARNING, "[OpenAiCompatibleChatClient] Interrupted while calling AI API", e);
            throw new AiUnavailableException(
                    "Yêu cầu tới Trợ lý AI bị gián đoạn. Vui lòng thử lại.",
                    "InterruptedException while calling AI API",
                    e);
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "[OpenAiCompatibleChatClient] Network error calling AI API (promptChars=" + promptChars + ")", e);
            throw new AiUnavailableException(
                    "Không thể kết nối tới Trợ lý AI lúc này. Vui lòng thử lại sau.",
                    "IOException calling AI API: " + e.getMessage(),
                    e);
        }

        int status = response.statusCode();
        String responseBody = response.body();

        if (status == 429) {
            // Không tự động thử lại khi bị 429 để tránh cạn hạn mức miễn phí
            Long retryAfterSeconds = parseRetryAfterSeconds(response.headers().firstValue("retry-after"));
            LOGGER.warning("[OpenAiCompatibleChatClient] HTTP 429 rate limited (promptChars=" + promptChars
                    + ", retryAfterSeconds=" + retryAfterSeconds + ")");
            String userMsg = (retryAfterSeconds != null && retryAfterSeconds > 0)
                    ? "Trợ lý AI đang quá tải. Vui lòng thử lại sau khoảng " + retryAfterSeconds + " giây."
                    : "Trợ lý AI đang quá tải. Vui lòng thử lại sau ít phút.";
            throw new AiRateLimitException(
                    userMsg,
                    "AI provider returned HTTP 429 Too Many Requests (retryAfterSeconds=" + retryAfterSeconds + ")",
                    retryAfterSeconds);
        }

        if (status == 401 || status == 403) {
            LOGGER.warning("[OpenAiCompatibleChatClient] HTTP " + status + " auth/config error (promptChars=" + promptChars + ")");
            throw new AiConfigException(
                    "Trợ lý AI hiện gặp lỗi xác thực cấu hình. Vui lòng liên hệ quản trị viên.",
                    "AI provider returned HTTP " + status,
                    status);
        }

        if (status >= 500) {
            LOGGER.warning("[OpenAiCompatibleChatClient] HTTP " + status + " server error (promptChars=" + promptChars + ")");
            throw new AiUnavailableException(
                    "Dịch vụ Trợ lý AI tạm thời gặp sự cố. Vui lòng thử lại sau ít phút.",
                    "AI provider returned HTTP " + status,
                    status);
        }

        if (status < 200 || status >= 300) {
            LOGGER.warning("[OpenAiCompatibleChatClient] HTTP " + status + " client error (promptChars=" + promptChars + ")");
            throw new AiException(
                    "Không thể xử lý yêu cầu tư vấn lúc này. Vui lòng thử lại.",
                    "AI provider returned HTTP " + status + " (" + extractErrorSnippet(responseBody) + ")",
                    status);
        }

        AiChatResult result = parseResponseBody(responseBody);
        LOGGER.info("[OpenAiCompatibleChatClient] HTTP " + status
                + ", requestId=" + result.getRequestId()
                + ", totalTokens=" + result.getTotalTokens()
                + ", promptChars=" + promptChars);
        return result;
    }

    /**
     * Phân tích JSON phản hồi từ OpenAI-compatible / Groq API.
     * Chỉ đọc choices[0].message.content, id, usage.total_tokens; bỏ qua hoàn toàn trường reasoning và các trường lạ.
     * - choices rỗng / content rỗng hoặc chỉ khoảng trắng / finish_reason=="length" mà không có content -> AiUnavailableException + log cảnh báo.
     * - finish_reason=="length" nhưng vẫn có content -> ghi log cảnh báo và vẫn trả về content.
     */
    public static AiChatResult parseResponseBody(String responseBody) throws AiException {
        if (responseBody == null || responseBody.trim().isEmpty()) {
            LOGGER.warning("[OpenAiCompatibleChatClient] Empty HTTP 200 response body (finish_reason=null, completion_tokens=null, requestId=null)");
            throw new AiUnavailableException(
                    "Trợ lý AI không trả về nội dung. Vui lòng thử lại.",
                    "Empty HTTP 200 response body from AI provider",
                    200);
        }
        try {
            ChatCompletionResponse parsed = MAPPER.readValue(responseBody, ChatCompletionResponse.class);
            String requestId = parsed != null ? parsed.id : null;
            Integer totalTokens = (parsed != null && parsed.usage != null) ? parsed.usage.totalTokens : null;
            Integer completionTokens = (parsed != null && parsed.usage != null) ? parsed.usage.completionTokens : null;

            if (parsed == null || parsed.choices == null || parsed.choices.isEmpty()
                    || parsed.choices.get(0) == null || parsed.choices.get(0).message == null) {
                LOGGER.warning("[OpenAiCompatibleChatClient] Empty choices in AI response (finish_reason=null, completion_tokens="
                        + completionTokens + ", requestId=" + requestId + ")");
                throw new AiUnavailableException(
                        "Trợ lý AI hiện không thể tạo câu trả lời. Vui lòng thử lại sau.",
                        "Empty choices or missing choices[0].message (completion_tokens="
                                + completionTokens + ", requestId=" + requestId + ")",
                        200);
            }

            Choice firstChoice = parsed.choices.get(0);
            String finishReason = firstChoice.finishReason;
            String content = firstChoice.message.content;

            if (content == null || content.trim().isEmpty()) {
                LOGGER.warning("[OpenAiCompatibleChatClient] Empty content in AI response (finish_reason="
                        + finishReason + ", completion_tokens=" + completionTokens + ", requestId=" + requestId + ")");
                String userMsg = "length".equalsIgnoreCase(finishReason)
                        ? "Trợ lý AI cần nhiều thời gian xử lý hơn giới hạn hiện tại nên chưa trả lời được. Vui lòng thử hỏi lại ngắn gọn hơn."
                        : "Trợ lý AI không thể tạo câu trả lời lúc này. Vui lòng thử lại sau.";
                throw new AiUnavailableException(
                        userMsg,
                        "Empty choices[0].message.content (finish_reason=" + finishReason
                                + ", completion_tokens=" + completionTokens + ", requestId=" + requestId + ")",
                        200);
            }

            boolean truncated = "length".equalsIgnoreCase(finishReason);
            if (truncated) {
                LOGGER.warning("[OpenAiCompatibleChatClient] AI response truncated with finish_reason=length (completion_tokens="
                        + completionTokens + ", requestId=" + requestId + ")");
            }

            return new AiChatResult(content, totalTokens, requestId, truncated);
        } catch (AiException e) {
            throw e;
        } catch (Exception e) {
            throw new AiUnavailableException(
                    "Không thể đọc phản hồi từ Trợ lý AI. Vui lòng thử lại.",
                    "Failed to parse AI JSON response: " + e.getMessage(),
                    e);
        }
    }

    static String buildRequestBodyJson(String model, List<AiMessage> messages,
                                       int maxOutputTokens, String reasoningEffort) throws AiException {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);

            List<Map<String, String>> wireMessages = new ArrayList<>(messages.size());
            for (AiMessage msg : messages) {
                Map<String, String> item = new LinkedHashMap<>();
                item.put("role", msg.getRole());
                item.put("content", msg.getContent());
                wireMessages.add(item);
            }
            payload.put("messages", wireMessages);
            payload.put("max_completion_tokens", maxOutputTokens);

            if (reasoningEffort != null && !reasoningEffort.trim().isEmpty()) {
                payload.put("reasoning_effort", reasoningEffort.trim());
            }

            return MAPPER.writeValueAsString(payload);
        } catch (Exception e) {
            throw new AiException(
                    "Không thể chuẩn bị yêu cầu gửi Trợ lý AI.",
                    "Failed to serialize AI request JSON: " + e.getMessage(),
                    0,
                    e);
        }
    }

    static Long parseRetryAfterSeconds(Optional<String> headerValue) {
        if (headerValue == null || headerValue.isEmpty()) {
            return null;
        }
        String raw = headerValue.get().trim();
        if (raw.isEmpty()) {
            return null;
        }
        try {
            long secs = Long.parseLong(raw);
            return Math.max(0L, secs);
        } catch (NumberFormatException ignored) {
            // Một số server trả HTTP-date theo RFC 7231
        }
        try {
            ZonedDateTime target = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME);
            long diff = Duration.between(ZonedDateTime.now(target.getZone()), target).getSeconds();
            return Math.max(0L, diff);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private HttpClient getHttpClient(Duration timeout) {
        if (!useDynamicConfig) {
            return fixedHttpClient;
        }
        int secs = (int) Math.max(1L, timeout.getSeconds());
        HttpClient current = cachedDynamicClient;
        if (current != null && cachedDynamicTimeoutSeconds == secs) {
            return current;
        }
        synchronized (this) {
            if (cachedDynamicClient == null || cachedDynamicTimeoutSeconds != secs) {
                cachedDynamicClient = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(secs))
                        .build();
                cachedDynamicTimeoutSeconds = secs;
            }
            return cachedDynamicClient;
        }
    }

    private static int calculatePromptChars(List<AiMessage> messages) {
        int total = 0;
        for (AiMessage m : messages) {
            if (m != null && m.getContent() != null) {
                total += m.getContent().length();
            }
        }
        return total;
    }

    private static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null) {
            return "";
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String extractErrorSnippet(String responseBody) {
        if (responseBody == null || responseBody.trim().isEmpty()) {
            return "empty body";
        }
        String compact = responseBody.replaceAll("[\\r\\n\\t]+", " ").trim();
        return compact.length() > 160 ? compact.substring(0, 160) + "..." : compact;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static final class ChatCompletionResponse {
        public String id;
        public List<Choice> choices;
        public Usage usage;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static final class Choice {
        public MessageBody message;
        @JsonProperty("finish_reason")
        public String finishReason;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static final class MessageBody {
        public String role;
        public String content;
        // Trường "reasoning" cố ý không khai báo để Jackson bỏ qua hoàn toàn
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static final class Usage {
        @JsonProperty("completion_tokens")
        public Integer completionTokens;
        @JsonProperty("total_tokens")
        public Integer totalTokens;
    }
}
