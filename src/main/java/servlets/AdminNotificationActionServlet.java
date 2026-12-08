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
 * Servlet xử lý các hành động đánh dấu đã đọc thông báo quản trị (PRG + CSRF).
 * URL: POST /admin-notifications-action
 */
public class AdminNotificationActionServlet extends HttpServlet {
    private static final Logger LOGGER = Logger.getLogger(AdminNotificationActionServlet.class.getName());
    private static final long serialVersionUID = 1L;

    private final AdminNotificationService notificationService = new AdminNotificationServiceImpl();

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        res.setContentType("text/html; charset=UTF-8");

        HttpSession session = req.getSession(false);
        if (!StoreUtil.isLoggedIn(UserRole.SELLER, session)) {
            res.sendRedirect(req.getContextPath() + "/SellerLogin.html");
            return;
        }

        String csrfToken = req.getParameter("csrfToken");
        if (!StoreUtil.isValidCsrfToken(session, csrfToken)) {
            res.sendError(HttpServletResponse.SC_FORBIDDEN, "Invalid CSRF token");
            return;
        }

        String action = req.getParameter("action") != null ? req.getParameter("action").trim() : "";
        String filter = "unread".equalsIgnoreCase(req.getParameter("filter")) ? "unread" : "all";
        int page = parsePositiveInt(req.getParameter("page"), 1);

        if ("mark_read".equals(action)) {
            long id = parsePositiveLong(req.getParameter("id"));
            if (id <= 0L) {
                res.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid notification id");
                return;
            }
            try {
                boolean found = notificationService.markRead(id);
                if (found) {
                    setFlash(session, "success", "Đã đánh dấu thông báo là đã đọc.");
                } else {
                    setFlash(session, "error", "Không tìm thấy thông báo cần đánh dấu.");
                }
            } catch (Exception e) {
                LOGGER.log(Level.SEVERE, "Error marking notification as read: id=" + id, e);
                setFlash(session, "error", "Không thể cập nhật trạng thái thông báo. Vui lòng thử lại.");
            }
        } else if ("mark_all_read".equals(action)) {
            try {
                int updated = notificationService.markAllRead();
                if (updated > 0) {
                    setFlash(session, "success", "Đã đánh dấu " + updated + " thông báo là đã đọc.");
                } else {
                    setFlash(session, "info", "Không có thông báo chưa đọc nào.");
                }
                page = 1;
            } catch (Exception e) {
                LOGGER.log(Level.SEVERE, "Error marking all notifications as read", e);
                setFlash(session, "error", "Không thể đánh dấu tất cả thông báo là đã đọc. Vui lòng thử lại.");
            }
        } else {
            res.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid notification action");
            return;
        }

        res.sendRedirect(req.getContextPath() + "/admin-notifications?filter=" + filter + "&page=" + page);
    }

    private void setFlash(HttpSession session, String type, String message) {
        session.setAttribute("adminNotifFlashType", type);
        session.setAttribute("adminNotifFlash", message);
    }

    private long parsePositiveLong(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return -1L;
        }
        try {
            long val = Long.parseLong(raw.trim());
            return val > 0L ? val : -1L;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    private int parsePositiveInt(String raw, int fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            int val = Integer.parseInt(raw.trim());
            return val >= 1 ? val : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
