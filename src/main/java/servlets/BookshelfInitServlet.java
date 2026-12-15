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
 * API JSON khởi tạo Tủ sách ảo (đồng bộ lazy sách từ đơn COMPLETED và trả toàn bộ snapshot).
 * URL: GET /api/bookshelf/init
 */
public class BookshelfInitServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        BookshelfServletSupport.prepareJsonHeaders(res);

        String username = BookshelfServletSupport.requireCustomerUsername(req, res);
        if (username == null) {
            return;
        }

        HttpSession session = req.getSession(false);
        String csrfToken = StoreUtil.getOrCreateCsrfToken(session);
        ApiResponse response = BookshelfServletSupport.getHandler()
                .handleInit(username, csrfToken, req.getContextPath());
        BookshelfServletSupport.writeResponse(res, response);
    }
}
