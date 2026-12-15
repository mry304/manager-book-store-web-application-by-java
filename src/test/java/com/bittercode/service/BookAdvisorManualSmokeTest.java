package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.bittercode.model.AdvisorReply;
import com.bittercode.model.BookCard;
import com.bittercode.service.impl.BookAdvisorServiceImpl;
import com.bittercode.util.AiConfig;
import com.bittercode.util.EmailConfig;

/**
 * Bài thử tay (Manual Smoke Test) gửi ĐÚNG 1 câu hỏi mẫu qua BookAdvisorService với CSDL thật và API thật.
 *
 * BỊ TẮT MẶC ĐỊNH trong mvn test để bảo vệ hạn mức miễn phí.
 * Chỉ chạy khi người dùng chủ động đặt biến môi trường AI_SMOKE_TEST=1.
 *
 * Cách chạy (PowerShell):
 *   $env:AI_SMOKE_TEST="1"; mvn test -Dtest=BookAdvisorManualSmokeTest
 */
class BookAdvisorManualSmokeTest {

    private static final String SAMPLE_QUESTION = "Gợi ý giúp mình một cuốn sách lập trình hay cho người mới học.";

    @Test
    @EnabledIfEnvironmentVariable(named = "AI_SMOKE_TEST", matches = "1")
    @DisplayName("Bài thử tay 1 lượt gọi thật qua BookAdvisorService (chỉ chạy khi AI_SMOKE_TEST=1)")
    void runSingleLiveSmokeTest() throws Exception {
        EmailConfig.initialize(System.getProperty("user.dir"));
        assertTrue(AiConfig.isConfigured(), "Thiếu cấu hình AI_API_KEY trong biến môi trường hoặc file .env");

        BookAdvisorService advisor = new BookAdvisorServiceImpl();
        AdvisorReply reply = advisor.advise(SAMPLE_QUESTION, Collections.emptyList());

        assertNotNull(reply);
        assertFalse(reply.getText().isEmpty(), "Câu trả lời AI không được rỗng");

        printReply(reply);
    }

    public static void main(String[] args) throws Exception {
        if (!"1".equals(System.getenv("AI_SMOKE_TEST"))) {
            System.out.println("Bỏ qua bài thử tay: cần đặt biến môi trường AI_SMOKE_TEST=1 để tránh gọi API ngoài ý muốn.");
            return;
        }
        EmailConfig.initialize(System.getProperty("user.dir"));
        if (!AiConfig.isConfigured()) {
            System.err.println("Chưa cấu hình AI_API_KEY trong biến môi trường hoặc .env.");
            return;
        }
        BookAdvisorService advisor = new BookAdvisorServiceImpl();
        AdvisorReply reply = advisor.advise(SAMPLE_QUESTION, Collections.emptyList());
        printReply(reply);
    }

    private static void printReply(AdvisorReply reply) {
        System.out.println("=== AI BOOK ADVISOR SMOKE TEST ===");
        System.out.println("Question     : " + SAMPLE_QUESTION);
        System.out.println("Request ID   : " + reply.getRequestId());
        System.out.println("Total Tokens : " + reply.getTotalTokens());
        System.out.println("Used Fallback: " + reply.isUsedFallback());
        System.out.println("--- Reply Text ---");
        System.out.println(reply.getText());
        System.out.println("--- Book Cards (" + reply.getBooks().size() + ") ---");
        for (BookCard card : reply.getBooks()) {
            System.out.println("  * [" + card.getBarcode() + "] " + card.getName()
                    + " - " + card.getAuthor()
                    + " | price=" + card.getPrice()
                    + " | url=" + card.getDetailUrl());
        }
    }
}
