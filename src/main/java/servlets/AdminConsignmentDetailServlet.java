package servlets;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.constant.BookCoinPolicy;
import com.bittercode.constant.db.UsersDBConstants;
import com.bittercode.model.UsedBook;
import com.bittercode.model.UserRole;
import com.bittercode.service.AdminNotificationService;
import com.bittercode.service.ConsignmentService;
import com.bittercode.service.impl.AdminNotificationServiceImpl;
import com.bittercode.service.impl.ConsignmentServiceImpl;
import com.bittercode.util.DBUtil;
import com.bittercode.util.StoreUtil;

/**
 * Servlet xem chi tiết yêu cầu ký gửi cho quản trị viên (SELLER) và đánh dấu đã đọc thông báo.
 * URL: GET /admin-consignment-detail?id=...
 */
public class AdminConsignmentDetailServlet extends HttpServlet {
    private static final Logger LOGGER = Logger.getLogger(AdminConsignmentDetailServlet.class.getName());
    private static final long serialVersionUID = 1L;

    private final ConsignmentService consignmentService = new ConsignmentServiceImpl();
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

        Long id = parsePositiveLong(req.getParameter("id"));
        if (id == null) {
            res.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        try {
            UsedBook usedBook = consignmentService.getById(id);
            if (usedBook == null) {
                res.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }

            // Đánh dấu đã đọc mọi thông báo liên quan đến yêu cầu ký gửi này
            try {
                String refId = String.valueOf(id);
                notificationService.markReadByRef(BookCoinPolicy.NOTIF_CONSIGNMENT_SUBMITTED, refId);
                notificationService.markReadByRef(BookCoinPolicy.NOTIF_CONSIGNMENT_RESUBMITTED, refId);
            } catch (Exception notifEx) {
                LOGGER.log(Level.WARNING, "Failed marking notifications read for consignment #" + id, notifEx);
            }

            populateConsignorSummary(req, usedBook.getConsignorUsername());

            String flashMsg = (String) session.getAttribute("adminConsignFlash");
            String flashType = (String) session.getAttribute("adminConsignFlashType");
            String approvedBarcode = (String) session.getAttribute("adminConsignApprovedBarcode");
            String prevReason = (String) session.getAttribute("adminConsignPrevReason");
            String prevNote = (String) session.getAttribute("adminConsignPrevNote");
            if (flashMsg != null) {
                req.setAttribute("flashMsg", flashMsg);
                req.setAttribute("flashType", flashType);
                req.setAttribute("approvedBarcode", approvedBarcode);
                session.removeAttribute("adminConsignFlash");
                session.removeAttribute("adminConsignFlashType");
                session.removeAttribute("adminConsignApprovedBarcode");
            }
            if (prevReason != null) {
                req.setAttribute("prevReason", prevReason);
                session.removeAttribute("adminConsignPrevReason");
            }
            if (prevNote != null) {
                req.setAttribute("prevNote", prevNote);
                session.removeAttribute("adminConsignPrevNote");
            }

            req.setAttribute("usedBook", usedBook);
            req.setAttribute("csrfToken", StoreUtil.getOrCreateCsrfToken(session));
            req.getRequestDispatcher("/admin-consignment-detail.jsp").forward(req, res);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Error loading consignment detail #" + id, e);
            res.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
    }

    private void populateConsignorSummary(HttpServletRequest req, String consignorUsername) {
        if (consignorUsername == null || consignorUsername.trim().isEmpty()) {
            return;
        }
        String sql = "SELECT " + UsersDBConstants.COLUMN_FIRSTNAME + ", "
                + UsersDBConstants.COLUMN_LASTNAME + ", "
                + UsersDBConstants.COLUMN_PHONE + ", "
                + UsersDBConstants.COLUMN_MAILID
                + " FROM " + UsersDBConstants.TABLE_USERS
                + " WHERE " + UsersDBConstants.COLUMN_USERNAME + " = ?";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, consignorUsername.trim());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String first = rs.getString(UsersDBConstants.COLUMN_FIRSTNAME);
                    String last = rs.getString(UsersDBConstants.COLUMN_LASTNAME);
                    String fullName = ((first != null ? first : "") + " " + (last != null ? last : "")).trim();
                    req.setAttribute("consignorFullName", fullName);
                    req.setAttribute("consignorPhone", rs.getString(UsersDBConstants.COLUMN_PHONE));
                    req.setAttribute("consignorEmail", rs.getString(UsersDBConstants.COLUMN_MAILID));
                }
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Could not load consignor summary for " + consignorUsername, e);
        }
    }

    private Long parsePositiveLong(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            long val = Long.parseLong(raw.trim());
            return val > 0 ? val : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
