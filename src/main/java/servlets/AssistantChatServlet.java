package servlets;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.bittercode.service.AssistantApiHandler.ApiResponse;

/**
 * API JSON gửi câu hỏi tư vấn sách tới Trợ lý AI (CUSTOMER + CSRF header X-CSRF-Token).
 * URL: POST /api/assistant/chat
 */
public class AssistantChatServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        AssistantServletSupport.prepareJsonHeaders(res);

        // (a) Kiểm tra phiên CUSTOMER (khách vãng lai và SELLER đều 403)
        String username = AssistantServletSupport.requireCustomerUsername(req, res);
        if (username == null) {
            return;
        }

        // (b) Kiểm tra CSRF qua header X-CSRF-Token
        if (!AssistantServletSupport.requireValidCsrf(req, res)) {
            return;
        }

        // (c) Đọc body UTF-8 giới hạn 4 KB
        String rawBody = AssistantServletSupport.readJsonBodyOrWriteError(req, res);
        if (rawBody == null) {
            return;
        }

        ApiResponse response = AssistantServletSupport.getHandler()
                .handleChat(username, req.getContentType(), rawBody);
        AssistantServletSupport.writeResponse(res, response);
    }
}
