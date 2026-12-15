package servlets;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.bittercode.service.AssistantApiHandler.ApiResponse;

/**
 * API JSON hỏi-đáp phân tích số liệu kinh doanh cho quản trị viên (SELLER + CSRF).
 * URL: POST /api/admin/ai-report/ask
 */
public class AdminAiReportAskServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        AdminAiReportServletSupport.prepareJsonHeaders(res);

        String sellerUsername = AdminAiReportServletSupport.requireSellerUsername(req, res);
        if (sellerUsername == null) {
            return;
        }

        if (!AdminAiReportServletSupport.requireValidCsrf(req, res)) {
            return;
        }

        String rawBody = AdminAiReportServletSupport.readJsonBodyOrWriteError(req, res);
        if (rawBody == null) {
            return;
        }

        ApiResponse response = AdminAiReportServletSupport.getHandler()
                .handleAsk(sellerUsername, req.getContentType(), rawBody);
        AdminAiReportServletSupport.writeResponse(res, response);
    }
}
