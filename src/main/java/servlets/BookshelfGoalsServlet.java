package servlets;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.bittercode.service.AssistantApiHandler.ApiResponse;

/**
 * API JSON quản lý mục tiêu đọc năm hiện tại (set / delete).
 * URL: POST /api/bookshelf/goals
 */
public class BookshelfGoalsServlet extends HttpServlet {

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
                .handleGoals(username, req.getContentType(), rawBody);
        BookshelfServletSupport.writeResponse(res, response);
    }
}
