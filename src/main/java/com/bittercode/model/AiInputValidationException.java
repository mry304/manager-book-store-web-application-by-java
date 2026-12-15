package com.bittercode.model;

/**
 * Lỗi đầu vào người dùng không hợp lệ (rỗng hoặc vượt quá độ dài cho phép).
 */
public class AiInputValidationException extends AiException {

    private static final long serialVersionUID = 1L;

    public AiInputValidationException(String userMessage, String technicalDetail) {
        super(userMessage, technicalDetail, 400, null);
    }
}
