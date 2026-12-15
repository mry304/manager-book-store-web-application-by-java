package com.bittercode.util;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * Configuration loader for the AI Book Advisor (OpenAI-compatible / Groq API).
 * Reads from system environment variables first, then .env via EmailConfig.
 * Never logs AI_API_KEY.
 */
public final class AiConfig {

    private static final Logger LOGGER = Logger.getLogger(AiConfig.class.getName());
    private static final AtomicBoolean MISSING_CONFIG_WARNING_LOGGED = new AtomicBoolean(false);

    public static final String DEFAULT_PROVIDER = "groq";
    public static final String DEFAULT_BASE_URL = "https://api.groq.com/openai/v1";
    public static final String DEFAULT_MODEL = "openai/gpt-oss-120b";
    public static final int DEFAULT_MAX_OUTPUT_TOKENS = 900;
    public static final int DEFAULT_ADMIN_MAX_OUTPUT_TOKENS = 2048;
    public static final int DEFAULT_TIMEOUT_SECONDS = 20;
    public static final String DEFAULT_REASONING_EFFORT = "";
    public static final String DEFAULT_ADMIN_REASONING_EFFORT = "low";
    public static final int DEFAULT_RATE_USER_PER_MIN = 3;
    public static final int DEFAULT_RATE_USER_PER_DAY = 15;
    public static final int DEFAULT_RATE_GLOBAL_PER_DAY = 80;
    public static final int DEFAULT_CHAT_RETENTION_DAYS = 90;

    private AiConfig() {
    }

    public static String getProvider() {
        String value = EmailConfig.get("AI_PROVIDER", DEFAULT_PROVIDER);
        return isBlank(value) ? DEFAULT_PROVIDER : value.trim();
    }

    public static String getBaseUrl() {
        String value = EmailConfig.get("AI_BASE_URL", DEFAULT_BASE_URL);
        if (isBlank(value)) {
            return DEFAULT_BASE_URL;
        }
        String trimmed = value.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.isEmpty() ? DEFAULT_BASE_URL : trimmed;
    }

    public static String getApiKey() {
        String value = EmailConfig.get("AI_API_KEY", "");
        return value != null ? value.trim() : "";
    }

    public static String getModel() {
        String value = EmailConfig.get("AI_MODEL", DEFAULT_MODEL);
        return isBlank(value) ? DEFAULT_MODEL : value.trim();
    }

    public static int getMaxOutputTokens() {
        return getPositiveInt("AI_MAX_OUTPUT_TOKENS", DEFAULT_MAX_OUTPUT_TOKENS);
    }

    /**
     * Giới hạn token cho báo cáo thống kê Admin (mặc định 2048 để model reasoning không bị cắt giữa chừng).
     */
    public static int getAdminMaxOutputTokens() {
        int fallback = Math.max(getMaxOutputTokens(), DEFAULT_ADMIN_MAX_OUTPUT_TOKENS);
        return getPositiveInt("AI_ADMIN_MAX_OUTPUT_TOKENS", fallback);
    }

    public static int getTimeoutSeconds() {
        return getPositiveInt("AI_TIMEOUT_SECONDS", DEFAULT_TIMEOUT_SECONDS);
    }

    public static String getReasoningEffort() {
        String value = EmailConfig.get("AI_REASONING_EFFORT", DEFAULT_REASONING_EFFORT);
        return isBlank(value) ? "" : value.trim();
    }

    /**
     * Mức reasoning_effort cho báo cáo Admin: ưu tiên AI_ADMIN_REASONING_EFFORT -> AI_REASONING_EFFORT;
     * nếu đều để trống và model là dòng reasoning (gpt-oss / qwen3 / deepseek-r1) thì mặc định "low"
     * để tránh tiêu tốn quá nhiều token suy luận gây cắt ngắn báo cáo.
     */
    public static String getAdminReasoningEffort() {
        String explicit = EmailConfig.get("AI_ADMIN_REASONING_EFFORT", "");
        if (!isBlank(explicit)) {
            return explicit.trim();
        }
        String shared = getReasoningEffort();
        if (!isBlank(shared)) {
            return shared;
        }
        String modelLower = getModel().toLowerCase(java.util.Locale.ROOT);
        if (modelLower.contains("gpt-oss") || modelLower.contains("qwen3") || modelLower.contains("deepseek-r1")) {
            return DEFAULT_ADMIN_REASONING_EFFORT;
        }
        return "";
    }

    public static int getRateUserPerMin() {
        return getPositiveInt("AI_RATE_USER_PER_MIN", DEFAULT_RATE_USER_PER_MIN);
    }

    public static int getRateUserPerDay() {
        return getPositiveInt("AI_RATE_USER_PER_DAY", DEFAULT_RATE_USER_PER_DAY);
    }

    public static int getRateGlobalPerDay() {
        return getPositiveInt("AI_RATE_GLOBAL_PER_DAY", DEFAULT_RATE_GLOBAL_PER_DAY);
    }

    public static int getChatRetentionDays() {
        return getPositiveInt("AI_CHAT_RETENTION_DAYS", DEFAULT_CHAT_RETENTION_DAYS);
    }

    public static boolean isMockProvider() {
        return "mock".equalsIgnoreCase(getProvider());
    }

    public static boolean isConfigured() {
        return !getApiKey().isEmpty() && !getBaseUrl().isEmpty() && !getModel().isEmpty();
    }

    /**
     * Trả về true nếu Trợ lý AI sẵn sàng phục vụ (đã cấu hình đầy đủ hoặc đang chạy chế độ mock).
     */
    public static boolean isReady() {
        return isMockProvider() || isConfigured();
    }

    /**
     * Logs a warning once if AI configuration is incomplete (never logs AI_API_KEY).
     */
    public static void warnIfNotConfigured() {
        if (!isConfigured() && MISSING_CONFIG_WARNING_LOGGED.compareAndSet(false, true)) {
            LOGGER.warning("[AiConfig] AI Book Advisor is NOT configured (missing AI_API_KEY); provider="
                    + getProvider() + ", model=" + getModel() + ".");
        }
    }

    private static int getPositiveInt(String key, int defaultValue) {
        String raw = EmailConfig.get(key, String.valueOf(defaultValue));
        if (isBlank(raw)) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            return parsed > 0 ? parsed : defaultValue;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
