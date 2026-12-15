package servlets;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.bittercode.service.AssistantApiHandler.ApiResponse;

/**
 * API JSON tạo báo cáo thông minh AI theo kỳ lọc cho quản trị viên (SELLER + CSRF).
 * URL: POST /api/admin/ai-report/generate
 */
public class AdminAiReportGenerateServlet extends HttpServlet {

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
                .handleGenerate(sellerUsername, req.getContentType(), rawBody);
        AdminAiReportServletSupport.writeResponse(res, response);
    }
}
