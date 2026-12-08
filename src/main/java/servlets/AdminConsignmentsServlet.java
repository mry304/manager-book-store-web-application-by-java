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

import com.bittercode.model.ConsignmentStatus;
import com.bittercode.model.UsedBook;
import com.bittercode.model.UserRole;
import com.bittercode.service.ConsignmentService;
import com.bittercode.service.impl.ConsignmentServiceImpl;
import com.bittercode.util.StoreUtil;

/**
 * Servlet hiển thị danh sách yêu cầu ký gửi cho quản trị viên (SELLER), có lọc trạng thái và phân trang.
 * URL: GET /admin-consignments
 */
public class AdminConsignmentsServlet extends HttpServlet {
    private static final Logger LOGGER = Logger.getLogger(AdminConsignmentsServlet.class.getName());
    private static final long serialVersionUID = 1L;
    private static final int PAGE_SIZE = 10;

    private final ConsignmentService consignmentService = new ConsignmentServiceImpl();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        res.setContentType("text/html; charset=UTF-8");

        HttpSession session = req.getSession(false);
        if (!StoreUtil.isLoggedIn(UserRole.SELLER, session)) {
            res.sendRedirect(req.getContextPath() + "/SellerLogin.html");
            return;
        }

        String statusFilter = resolveStatusFilter(req.getParameter("status"));
        int page = parsePositiveInt(req.getParameter("page"), 1);
        int offset = (page - 1) * PAGE_SIZE;

        List<UsedBook> consignments;
        boolean hasNext = false;
        try {
            List<UsedBook> fetched = consignmentService.listForAdmin(statusFilter, PAGE_SIZE + 1, offset);
            if (fetched.size() > PAGE_SIZE) {
                hasNext = true;
                consignments = new ArrayList<>(fetched.subList(0, PAGE_SIZE));
            } else {
                consignments = fetched;
            }
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Error loading admin consignments list", e);
            consignments = Collections.emptyList();
            req.setAttribute("errorMsg", "Không thể tải danh sách yêu cầu ký gửi. Vui lòng thử lại sau.");
        }

        String flashMsg = (String) session.getAttribute("adminConsignFlash");
        String flashType = (String) session.getAttribute("adminConsignFlashType");
        String approvedBarcode = (String) session.getAttribute("adminConsignApprovedBarcode");
        if (flashMsg != null) {
            req.setAttribute("flashMsg", flashMsg);
            req.setAttribute("flashType", flashType);
            req.setAttribute("approvedBarcode", approvedBarcode);
            session.removeAttribute("adminConsignFlash");
            session.removeAttribute("adminConsignFlashType");
            session.removeAttribute("adminConsignApprovedBarcode");
        }

        req.setAttribute("consignments", consignments);
        req.setAttribute("statusFilter", statusFilter);
        req.setAttribute("currentPage", page);
        req.setAttribute("hasNext", hasNext);
        req.getRequestDispatcher("/admin-consignments.jsp").forward(req, res);
    }

    private String resolveStatusFilter(String rawStatus) {
        if (rawStatus == null || rawStatus.trim().isEmpty()) {
            return ConsignmentStatus.PENDING_REVIEW.name();
        }
        String trimmed = rawStatus.trim().toUpperCase();
        if ("ALL".equals(trimmed)) {
            return "ALL";
        }
        ConsignmentStatus status = ConsignmentStatus.fromString(trimmed);
        return status != null ? status.name() : ConsignmentStatus.PENDING_REVIEW.name();
    }

    private int parsePositiveInt(String raw, int defaultVal) {
        if (raw == null || raw.trim().isEmpty()) {
            return defaultVal;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            return parsed > 0 ? parsed : defaultVal;
        } catch (NumberFormatException e) {
            return defaultVal;
        }
    }
}
