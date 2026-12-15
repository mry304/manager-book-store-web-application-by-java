package servlets;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.bittercode.service.AssistantApiHandler.ApiResponse;

/**
 * API JSON lấy danh sách tin nhắn của một cuộc trò chuyện thuộc khách hàng đang đăng nhập.
 * URL: GET /api/assistant/messages?conversationId=...
 */
public class AssistantMessagesServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        AssistantServletSupport.prepareJsonHeaders(res);

        String username = AssistantServletSupport.requireCustomerUsername(req, res);
        if (username == null) {
            return;
        }

        String conversationIdParam = req.getParameter("conversationId");
        ApiResponse response = AssistantServletSupport.getHandler()
                .handleGetMessages(username, conversationIdParam);
        AssistantServletSupport.writeResponse(res, response);
    }
}
