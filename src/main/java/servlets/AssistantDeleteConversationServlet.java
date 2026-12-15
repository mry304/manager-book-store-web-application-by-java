package servlets;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.bittercode.service.AssistantApiHandler.ApiResponse;

/**
 * API JSON xóa một cuộc trò chuyện thuộc khách hàng đang đăng nhập (CUSTOMER + CSRF header X-CSRF-Token).
 * URL: POST /api/assistant/delete-conversation
 */
public class AssistantDeleteConversationServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        AssistantServletSupport.prepareJsonHeaders(res);

        String username = AssistantServletSupport.requireCustomerUsername(req, res);
        if (username == null) {
            return;
        }

        if (!AssistantServletSupport.requireValidCsrf(req, res)) {
            return;
        }

        String rawBody = AssistantServletSupport.readJsonBodyOrWriteError(req, res);
        if (rawBody == null) {
            return;
        }

        ApiResponse response = AssistantServletSupport.getHandler()
                .handleDeleteConversation(username, req.getContentType(), rawBody);
        AssistantServletSupport.writeResponse(res, response);
    }
}
