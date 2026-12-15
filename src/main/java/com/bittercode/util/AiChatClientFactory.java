package com.bittercode.util;

import java.util.logging.Logger;

import com.bittercode.service.AiChatClient;
import com.bittercode.service.impl.MockAiChatClient;
import com.bittercode.service.impl.OpenAiCompatibleChatClient;

/**
 * Factory chọn AiChatClient theo biến cấu hình AI_PROVIDER.
 * Chế độ mock KHÔNG BAO GIỜ là mặc định; chỉ bật khi AI_PROVIDER=mock.
 */
public final class AiChatClientFactory {

    private static final Logger LOGGER = Logger.getLogger(AiChatClientFactory.class.getName());

    private AiChatClientFactory() {
    }

    public static AiChatClient create() {
        return create(AiConfig.getProvider());
    }

    public static AiChatClient create(String provider) {
        if (provider != null && "mock".equalsIgnoreCase(provider.trim())) {
            return new MockAiChatClient();
        }
        return new OpenAiCompatibleChatClient();
    }

    /**
     * Ghi log cảnh báo khi khởi động ứng dụng nếu đang ở chế độ mock hoặc thiếu cấu hình AI.
     * Tuyệt đối không ghi log AI_API_KEY.
     */
    public static void logStartupMode() {
        if (AiConfig.isMockProvider()) {
            LOGGER.warning("[AiChatClientFactory] AI Book Advisor is running in MOCK mode (AI_PROVIDER=mock); no external AI API requests will be sent.");
        } else {
            AiConfig.warnIfNotConfigured();
        }
    }
}
