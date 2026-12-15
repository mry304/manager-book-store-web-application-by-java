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
 * API JSON khởi tạo Trợ lý AI cho khách hàng đã đăng nhập (CUSTOMER).
 * URL: GET /api/assistant/init
 */
public class AssistantInitServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        AssistantServletSupport.prepareJsonHeaders(res);

        String username = AssistantServletSupport.requireCustomerUsername(req, res);
        if (username == null) {
            return;
        }

        HttpSession session = req.getSession(false);
        String csrfToken = StoreUtil.getOrCreateCsrfToken(session);
        ApiResponse response = AssistantServletSupport.getHandler().handleInit(username, csrfToken);
        AssistantServletSupport.writeResponse(res, response);
    }
}
