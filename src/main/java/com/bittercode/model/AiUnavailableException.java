package com.bittercode.model;

/**
 * Lỗi dịch vụ AI tạm thời không sẵn sàng (HTTP 5xx, timeout, lỗi kết nối mạng, phản hồi rỗng).
 */
public class AiUnavailableException extends AiException {

    private static final long serialVersionUID = 1L;

    public AiUnavailableException(String userMessage, String technicalDetail, int httpStatus) {
        super(userMessage, technicalDetail, httpStatus, null);
    }

    public AiUnavailableException(String userMessage, String technicalDetail, Throwable cause) {
        super(userMessage, technicalDetail, 0, cause);
    }
}
