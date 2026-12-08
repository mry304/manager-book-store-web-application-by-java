package servlets;

import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.constant.BookCoinPolicy;
import com.bittercode.model.ConsignmentStatus;
import com.bittercode.model.StoreException;
import com.bittercode.model.UsedBook;
import com.bittercode.model.UserRole;
import com.bittercode.service.AdminNotificationService;
import com.bittercode.service.ConsignmentService;
import com.bittercode.service.impl.AdminNotificationServiceImpl;
import com.bittercode.service.impl.ConsignmentServiceImpl;
import com.bittercode.util.ConsignmentEmailService;
import com.bittercode.util.StoreUtil;

/**
 * Servlet xử lý hành động duyệt / từ chối / yêu cầu bổ sung của quản trị viên (SELLER).
 * URL: POST /admin-consignment-action
 */
public class AdminConsignmentActionServlet extends HttpServlet {
    private static final Logger LOGGER = Logger.getLogger(AdminConsignmentActionServlet.class.getName());
    private static final long serialVersionUID = 1L;

    private final ConsignmentService consignmentService = new ConsignmentServiceImpl();
    private final AdminNotificationService notificationService = new AdminNotificationServiceImpl();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        res.sendRedirect(req.getContextPath() + "/admin-consignments");
    }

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

        Long id = parsePositiveLong(req.getParameter("id"));
        if (id == null) {
            session.setAttribute("adminConsignFlash", "Mã yêu cầu ký gửi không hợp lệ.");
            session.setAttribute("adminConsignFlashType", "error");
            res.sendRedirect(req.getContextPath() + "/admin-consignments");
            return;
        }

        Object sellerObj = session.getAttribute(UserRole.SELLER.toString());
        String adminUsername = sellerObj != null ? sellerObj.toString().trim() : "";
        if (adminUsername.isEmpty()) {
            res.sendRedirect(req.getContextPath() + "/SellerLogin.html");
            return;
        }

        String action = trimParam(req.getParameter("action")).toLowerCase();
        String reason = trimParam(req.getParameter("reason"));
        String note = trimParam(req.getParameter("note"));
        if (note.isEmpty() && !reason.isEmpty()) {
            note = reason;
        }

        try {
            switch (action) {
                case "approve": {
                    consignmentService.approve(id, adminUsername);
                    markNotificationsReadQuietly(id);
                    UsedBook updated = loadUpdatedQuietly(id);
                    if (updated != null) {
                        ConsignmentEmailService.getInstance().sendApprovedEmail(updated);
                        session.setAttribute("adminConsignApprovedBarcode", updated.getBookBarcode());
                    }
                    session.setAttribute("adminConsignFlash",
                            "Đã duyệt yêu cầu ký gửi #" + id + " và đưa sách lên kệ bán thành công.");
                    session.setAttribute("adminConsignFlashType", "success");
                    break;
                }
                case "reject": {
                    consignmentService.reject(id, adminUsername, reason);
                    markNotificationsReadQuietly(id);
                    UsedBook updated = loadUpdatedQuietly(id);
                    if (updated != null) {
                        ConsignmentEmailService.getInstance().sendRejectedEmail(updated);
                    }
                    session.setAttribute("adminConsignFlash",
                            "Đã từ chối yêu cầu ký gửi #" + id + ".");
                    session.setAttribute("adminConsignFlashType", "success");
                    break;
                }
                case "need_info": {
                    consignmentService.requestMoreInfo(id, adminUsername, note);
                    markNotificationsReadQuietly(id);
                    UsedBook updated = loadUpdatedQuietly(id);
                    if (updated != null) {
                        ConsignmentEmailService.getInstance().sendNeedMoreInfoEmail(updated);
                    }
                    session.setAttribute("adminConsignFlash",
                            "Đã gửi yêu cầu bổ sung thông tin (hạn "
                                    + BookCoinPolicy.INFO_RESPONSE_DEADLINE_DAYS + " ngày) cho ký gửi #" + id + ".");
                    session.setAttribute("adminConsignFlashType", "success");
                    break;
                }
                default: {
                    session.setAttribute("adminConsignFlash", "Hành động xử lý không hợp lệ.");
                    session.setAttribute("adminConsignFlashType", "error");
                }
            }
        } catch (StoreException se) {
            handleStoreException(session, id, action, reason, note, se);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Unexpected error in AdminConsignmentActionServlet", e);
            session.setAttribute("adminConsignFlash", "Đã xảy ra lỗi hệ thống, vui lòng thử lại sau.");
            session.setAttribute("adminConsignFlashType", "error");
        }

        res.sendRedirect(req.getContextPath() + "/admin-consignment-detail?id=" + id);
    }

    private void handleStoreException(HttpSession session, long id, String action,
                                      String reason, String note, StoreException se) {
        String code = se.getErrorCode();
        if (BookCoinPolicy.ERR_INVALID_STATE.equals(code)) {
            UsedBook latest = loadUpdatedQuietly(id);
            String stateSuffix = "";
            if (latest != null) {
                ConsignmentStatus st = latest.getConsignmentStatus();
                if (st != null) {
                    stateSuffix = " (trạng thái hiện tại: " + st.getDisplayName() + ")";
                }
                if (latest.getBookBarcode() != null && !latest.getBookBarcode().trim().isEmpty()) {
                    session.setAttribute("adminConsignApprovedBarcode", latest.getBookBarcode());
                }
            }
            session.setAttribute("adminConsignFlash",
                    "Yêu cầu đã được xử lý trước đó" + stateSuffix + ".");
            session.setAttribute("adminConsignFlashType", "warning");
            return;
        }

        if ("reject".equals(action) && !reason.isEmpty()) {
            session.setAttribute("adminConsignPrevReason", reason);
        } else if ("need_info".equals(action) && !note.isEmpty()) {
            session.setAttribute("adminConsignPrevNote", note);
        }

        if (BookCoinPolicy.ERR_APPROVAL_RULE.equals(code)
                || BookCoinPolicy.ERR_VALIDATION.equals(code)) {
            session.setAttribute("adminConsignFlash", se.getErrorMessage());
            session.setAttribute("adminConsignFlashType", "error");
        } else if (BookCoinPolicy.ERR_NOT_FOUND.equals(code)) {
            session.setAttribute("adminConsignFlash", "Không tìm thấy yêu cầu ký gửi #" + id + ".");
            session.setAttribute("adminConsignFlashType", "error");
        } else {
            LOGGER.log(Level.SEVERE, "Consignment admin action failed code=" + code, se);
            session.setAttribute("adminConsignFlash", "Đã xảy ra lỗi hệ thống, vui lòng thử lại sau.");
            session.setAttribute("adminConsignFlashType", "error");
        }
    }

    private UsedBook loadUpdatedQuietly(long id) {
        try {
            return consignmentService.getById(id);
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Could not reload consignment #" + id, e);
            return null;
        }
    }

    private void markNotificationsReadQuietly(long id) {
        try {
            String refId = String.valueOf(id);
            notificationService.markReadByRef(BookCoinPolicy.NOTIF_CONSIGNMENT_SUBMITTED, refId);
            notificationService.markReadByRef(BookCoinPolicy.NOTIF_CONSIGNMENT_RESUBMITTED, refId);
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Could not mark admin notifications read for #" + id, e);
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

    private String trimParam(String val) {
        return val == null ? "" : val.trim();
    }
}
