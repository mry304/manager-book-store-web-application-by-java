package servlets;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.service.AssistantApiHandler.ApiResponse;
import com.bittercode.util.StoreUtil;

/**
 * API JSON khởi tạo Báo cáo thông minh AI cho quản trị viên (SELLER).
 * URL: GET /api/admin/ai-report/init
 */
public class AdminAiReportInitServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        AdminAiReportServletSupport.prepareJsonHeaders(res);

        String sellerUsername = AdminAiReportServletSupport.requireSellerUsername(req, res);
        if (sellerUsername == null) {
            return;
        }

        HttpSession session = req.getSession(false);
        String csrfToken = StoreUtil.getOrCreateCsrfToken(session);
        ApiResponse response = AdminAiReportServletSupport.getHandler().handleInit(csrfToken);
        AdminAiReportServletSupport.writeResponse(res, response);
    }
}
