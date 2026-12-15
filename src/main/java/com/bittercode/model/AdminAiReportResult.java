package com.bittercode.model;

/**
 * Kết quả tạo báo cáo thông minh AI cho Seller/Admin.
 */
public final class AdminAiReportResult {

    private final String filterType;
    private final String filterValue;
    private final String periodLabel;
    private final String reportText;
    private final boolean cached;
    private final boolean mockMode;
    private final boolean truncated;
    private final String generatedAtIso;
    private final Integer totalTokens;
    private final String requestId;
    private final AdminAnalyticsSnapshot snapshot;

    public AdminAiReportResult(String filterType, String filterValue, String periodLabel,
                               String reportText, boolean cached, boolean mockMode,
                               String generatedAtIso, Integer totalTokens, String requestId,
                               AdminAnalyticsSnapshot snapshot) {
        this(filterType, filterValue, periodLabel, reportText, cached, mockMode, false,
                generatedAtIso, totalTokens, requestId, snapshot);
    }

    public AdminAiReportResult(String filterType, String filterValue, String periodLabel,
                               String reportText, boolean cached, boolean mockMode, boolean truncated,
                               String generatedAtIso, Integer totalTokens, String requestId,
                               AdminAnalyticsSnapshot snapshot) {
        this.filterType = filterType != null ? filterType : "all";
        this.filterValue = filterValue != null ? filterValue : "";
        this.periodLabel = periodLabel != null ? periodLabel : "";
        this.reportText = reportText != null ? reportText : "";
        this.cached = cached;
        this.mockMode = mockMode;
        this.truncated = truncated;
        this.generatedAtIso = generatedAtIso != null ? generatedAtIso : "";
        this.totalTokens = totalTokens;
        this.requestId = requestId;
        this.snapshot = snapshot;
    }

    public AdminAiReportResult withCached(boolean cachedFlag) {
        return new AdminAiReportResult(filterType, filterValue, periodLabel, reportText,
                cachedFlag, mockMode, truncated, generatedAtIso, totalTokens, requestId, snapshot);
    }

    public String getFilterType() { return filterType; }
    public String getFilterValue() { return filterValue; }
    public String getPeriodLabel() { return periodLabel; }
    public String getReportText() { return reportText; }
    public boolean isCached() { return cached; }
    public boolean isMockMode() { return mockMode; }
    public boolean isTruncated() { return truncated; }
    public String getGeneratedAtIso() { return generatedAtIso; }
    public Integer getTotalTokens() { return totalTokens; }
    public String getRequestId() { return requestId; }
    public AdminAnalyticsSnapshot getSnapshot() { return snapshot; }
}
