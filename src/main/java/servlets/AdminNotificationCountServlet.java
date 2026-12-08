package servlets;

import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.model.UserRole;
import com.bittercode.service.AdminNotificationService;
import com.bittercode.service.impl.AdminNotificationServiceImpl;
import com.bittercode.util.StoreUtil;

/**
 * API JSON đếm số lượng thông báo chưa đọc dành cho quản trị viên (SELLER).
 * URL: GET /api/admin/notifications/count
 */
public class AdminNotificationCountServlet extends HttpServlet {
    private static final Logger LOGGER = Logger.getLogger(AdminNotificationCountServlet.class.getName());
    private static final long serialVersionUID = 1L;

    private final AdminNotificationService notificationService = new AdminNotificationServiceImpl();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        res.setContentType("application/json; charset=UTF-8");
        res.setHeader("Cache-Control", "no-cache, no-store, must-revalidate");
        res.setHeader("Pragma", "no-cache");
        res.setDateHeader("Expires", 0);

        HttpSession session = req.getSession(false);
        if (!StoreUtil.isLoggedIn(UserRole.SELLER, session)) {
            res.setStatus(HttpServletResponse.SC_FORBIDDEN);
            res.getWriter().write("{\"error\":1,\"message\":\"Access denied\"}");
            return;
        }

        try {
            long unread = notificationService.countUnread();
            long consignmentUnread = notificationService.countUnreadConsignment();
            res.getWriter().write("{\"unread\":" + unread + ",\"consignmentUnread\":" + consignmentUnread + "}");
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Error fetching admin notification count", e);
            res.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            res.getWriter().write("{\"unread\":0,\"error\":1}");
        }
    }
}
