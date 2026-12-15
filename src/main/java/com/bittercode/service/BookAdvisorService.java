package com.bittercode.service;

import java.util.List;

import com.bittercode.model.AdvisorReply;
import com.bittercode.model.AdvisorTurn;
import com.bittercode.model.AiException;

/**
 * Dịch vụ nghiệp vụ Trợ lý AI tư vấn sách:
 * kiểm tra đầu vào, tìm sách, dựng prompt an toàn, gọi AI và kiểm tra kết quả.
 */
public interface BookAdvisorService {

    AdvisorReply advise(String userMessage, List<AdvisorTurn> history) throws AiException;
}
