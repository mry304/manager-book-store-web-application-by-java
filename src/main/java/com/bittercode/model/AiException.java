package com.bittercode.model;

/**
 * Exception nền cho tính năng Trợ lý AI tư vấn sách.
 * Tách riêng thông báo tiếng Việt thân thiện cho khách (userMessage)
 * và mô tả kỹ thuật dùng cho log (technicalDetail).
 */
public class AiException extends Exception {

    private static final long serialVersionUID = 1L;

    private final String userMessage;
    private final String technicalDetail;
    private final int httpStatus;

    public AiException(String userMessage, String technicalDetail) {
        this(userMessage, technicalDetail, 0, null);
    }

    public AiException(String userMessage, String technicalDetail, int httpStatus) {
        this(userMessage, technicalDetail, httpStatus, null);
    }

    public AiException(String userMessage, String technicalDetail, int httpStatus, Throwable cause) {
        super(userMessage, cause);
        this.userMessage = userMessage;
        this.technicalDetail = technicalDetail != null ? technicalDetail : "";
        this.httpStatus = httpStatus;
    }

    public String getUserMessage() {
        return userMessage;
    }

    public String getTechnicalDetail() {
        return technicalDetail;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
