package com.bittercode.model;

/**
 * Lỗi cấu hình hoặc xác thực khóa API AI (thiếu AI_API_KEY hoặc HTTP 401/403).
 */
public class AiConfigException extends AiException {

    private static final long serialVersionUID = 1L;

    public AiConfigException(String userMessage, String technicalDetail) {
        super(userMessage, technicalDetail, 0, null);
    }

    public AiConfigException(String userMessage, String technicalDetail, int httpStatus) {
        super(userMessage, technicalDetail, httpStatus, null);
    }
}
