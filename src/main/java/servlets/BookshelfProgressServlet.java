package servlets;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.bittercode.service.AssistantApiHandler.ApiResponse;

/**
 * API JSON cập nhật tiến độ đọc (0..100%) cho từng quyển sách trên tủ (action: update).
 * URL: POST /api/bookshelf/progress
 */
public class BookshelfProgressServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        BookshelfServletSupport.prepareJsonHeaders(res);

        String username = BookshelfServletSupport.requireCustomerUsername(req, res);
        if (username == null) {
            return;
        }
        if (!BookshelfServletSupport.requireValidCsrf(req, res)) {
            return;
        }
        String rawBody = BookshelfServletSupport.readJsonBodyOrWriteError(req, res);
        if (rawBody == null) {
            return;
        }

        ApiResponse response = BookshelfServletSupport.getHandler()
                .handleProgress(username, req.getContentType(), rawBody, req.getContextPath());
        BookshelfServletSupport.writeResponse(res, response);
    }
}
