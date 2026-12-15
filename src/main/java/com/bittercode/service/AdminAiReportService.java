package com.bittercode.service;

import java.util.List;
import java.util.Optional;

import com.bittercode.model.AdminAiAnswerResult;
import com.bittercode.model.AdminAiReportResult;
import com.bittercode.model.AdvisorTurn;
import com.bittercode.model.AiException;

/**
 * Dịch vụ tạo báo cáo thông minh AI 1-click và hỏi-đáp phân tích số liệu (Q&A) cho Seller/Admin.
 */
public interface AdminAiReportService {

    /**
     * Lấy báo cáo đang còn hạn trong cache in-memory (nếu có) mà không gọi AI hay trừ rate limit.
     */
    Optional<AdminAiReportResult> getCachedReport(String filterType, String filterValue);

    /**
     * Tạo báo cáo thông minh theo kỳ (có hỗ trợ cache 10 phút khi forceRefresh=false).
     */
    AdminAiReportResult generateReport(String filterType, String filterValue, boolean forceRefresh) throws AiException;

    /**
     * Trả lời câu hỏi phân tích số liệu theo ngữ cảnh kỳ báo cáo đang chọn.
     */
    AdminAiAnswerResult askFollowUp(String filterType, String filterValue, String question,
                                    List<AdvisorTurn> history) throws AiException;

    void clearCache();
}
