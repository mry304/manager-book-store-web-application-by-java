package servlets;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.model.UserRole;
import com.bittercode.util.StoreUtil;

/**
 * Servlet trang giao diện Tủ sách ảo & Thử thách đọc (UC10) cho Khách hàng đã đăng nhập.
 * URL: GET /my-bookshelf
 */
public class MyBookshelfServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        res.setContentType("text/html; charset=UTF-8");

        HttpSession session = req.getSession(false);
        if (!StoreUtil.isLoggedIn(UserRole.CUSTOMER, session) || StoreUtil.isLoggedIn(UserRole.SELLER, session)) {
            res.sendRedirect(req.getContextPath() + "/userlog");
            return;
        }
        String username = StoreUtil.getCustomerUsername(session);
        if (username == null || username.trim().isEmpty()) {
            res.sendRedirect(req.getContextPath() + "/userlog");
            return;
        }

        req.getRequestDispatcher("/my-bookshelf.jsp").forward(req, res);
    }
}
