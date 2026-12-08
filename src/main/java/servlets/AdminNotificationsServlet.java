package servlets;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.model.AdminNotification;
import com.bittercode.model.UserRole;
import com.bittercode.service.AdminNotificationService;
import com.bittercode.service.impl.AdminNotificationServiceImpl;
import com.bittercode.util.StoreUtil;

/**
 * Servlet hiển thị danh sách thông báo quản trị cho nhân viên / người bán (SELLER).
 * URL: GET /admin-notifications
 */
public class AdminNotificationsServlet extends HttpServlet {
    private static final Logger LOGGER = Logger.getLogger(AdminNotificationsServlet.class.getName());
    private static final long serialVersionUID = 1L;
    public static final int PAGE_SIZE = 15;

    private final AdminNotificationService notificationService = new AdminNotificationServiceImpl();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        res.setContentType("text/html; charset=UTF-8");

        HttpSession session = req.getSession(false);
        if (!StoreUtil.isLoggedIn(UserRole.SELLER, session)) {
            res.sendRedirect(req.getContextPath() + "/SellerLogin.html");
            return;
        }

        String filter = "unread".equalsIgnoreCase(req.getParameter("filter")) ? "unread" : "all";
        boolean unreadOnly = "unread".equals(filter);
        int page = parsePositiveInt(req.getParameter("page"), 1);
        int offset = (page - 1) * PAGE_SIZE;

        List<AdminNotification> notifications;
        boolean hasNext = false;
        long unreadCount = 0L;
        try {
            List<AdminNotification> fetched = notificationService.listPage(unreadOnly, PAGE_SIZE + 1, offset);
            if (fetched.size() > PAGE_SIZE) {
                hasNext = true;
                notifications = new ArrayList<>(fetched.subList(0, PAGE_SIZE));
            } else {
                notifications = fetched;
            }
            unreadCount = notificationService.countUnread();
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Error loading admin notifications page", e);
            notifications = Collections.emptyList();
            req.setAttribute("errorMsg", "Không thể tải danh sách thông báo. Vui lòng thử lại sau.");
        }

        String flashMsg = (String) session.getAttribute("adminNotifFlash");
        String flashType = (String) session.getAttribute("adminNotifFlashType");
        if (flashMsg != null) {
            req.setAttribute("flashMsg", flashMsg);
            req.setAttribute("flashType", flashType);
            session.removeAttribute("adminNotifFlash");
            session.removeAttribute("adminNotifFlashType");
        }

        req.setAttribute("notifications", notifications);
        req.setAttribute("filter", filter);
        req.setAttribute("currentPage", page);
        req.setAttribute("hasNext", hasNext);
        req.setAttribute("unreadCount", unreadCount);
        req.setAttribute("csrfToken", StoreUtil.getOrCreateCsrfToken(session));

        req.getRequestDispatcher("/admin-notifications.jsp").forward(req, res);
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
