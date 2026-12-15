package com.bittercode.model;

/**
 * Lỗi vượt hạn mức gọi API AI (HTTP 429 Too Many Requests).
 */
public class AiRateLimitException extends AiException {

    private static final long serialVersionUID = 1L;

    private final Long retryAfterSeconds;

    public AiRateLimitException(String userMessage, String technicalDetail, Long retryAfterSeconds) {
        super(userMessage, technicalDetail, 429, null);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
