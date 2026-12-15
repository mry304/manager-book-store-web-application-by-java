package com.bittercode.model;

/**
 * Kết quả trả lời câu hỏi phân tích số liệu (Q&A) cho Seller/Admin.
 */
public final class AdminAiAnswerResult {

    private final String periodLabel;
    private final String answerText;
    private final boolean mockMode;
    private final String generatedAtIso;
    private final Integer totalTokens;
    private final String requestId;

    public AdminAiAnswerResult(String periodLabel, String answerText, boolean mockMode,
                               String generatedAtIso, Integer totalTokens, String requestId) {
        this.periodLabel = periodLabel != null ? periodLabel : "";
        this.answerText = answerText != null ? answerText : "";
        this.mockMode = mockMode;
        this.generatedAtIso = generatedAtIso != null ? generatedAtIso : "";
        this.totalTokens = totalTokens;
        this.requestId = requestId;
    }

    public String getPeriodLabel() { return periodLabel; }
    public String getAnswerText() { return answerText; }
    public boolean isMockMode() { return mockMode; }
    public String getGeneratedAtIso() { return generatedAtIso; }
    public Integer getTotalTokens() { return totalTokens; }
    public String getRequestId() { return requestId; }
}
