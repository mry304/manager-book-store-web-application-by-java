package servlets;

import java.io.IOException;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.model.UserRole;
import com.bittercode.service.AdminAiReportApiHandler;
import com.bittercode.service.AssistantApiHandler;
import com.bittercode.service.AssistantApiHandler.ApiResponse;
import com.bittercode.service.AssistantApiHandler.BodyTooLargeException;
import com.bittercode.util.StoreUtil;

/**
 * Tiện ích dùng chung cho các servlet /api/admin/ai-report/*:
 * chỉ cho phép phiên SELLER, kiểm tra CSRF header X-CSRF-Token, đọc body <= 4 KB, trả JSON Jackson.
 */
final class AdminAiReportServletSupport {

    private static volatile AdminAiReportApiHandler sharedHandler;

    private AdminAiReportServletSupport() {
    }

    static AdminAiReportApiHandler getHandler() {
        AdminAiReportApiHandler instance = sharedHandler;
        if (instance == null) {
            synchronized (AdminAiReportServletSupport.class) {
                if (sharedHandler == null) {
                    sharedHandler = new AdminAiReportApiHandler();
                }
                instance = sharedHandler;
            }
        }
        return instance;
    }

    static void prepareJsonHeaders(HttpServletResponse res) {
        res.setContentType("application/json; charset=UTF-8");
        res.setCharacterEncoding("UTF-8");
        res.setHeader("Cache-Control", "no-cache, no-store, must-revalidate");
        res.setHeader("Pragma", "no-cache");
        res.setDateHeader("Expires", 0);
    }

    /**
     * Chỉ cho phép phiên SELLER (khách vãng lai và CUSTOMER đều nhận 403 JSON).
     */
    static String requireSellerUsername(HttpServletRequest req, HttpServletResponse res) throws IOException {
        HttpSession session = req.getSession(false);
        if (!StoreUtil.isLoggedIn(UserRole.SELLER, session)) {
            writeResponse(res, ApiResponse.error(HttpServletResponse.SC_FORBIDDEN, "Access denied"));
            return null;
        }
        Object sellerObj = session.getAttribute(UserRole.SELLER.toString());
        String username = sellerObj != null ? sellerObj.toString().trim() : "";
        if (username.isEmpty()) {
            writeResponse(res, ApiResponse.error(HttpServletResponse.SC_FORBIDDEN, "Access denied"));
            return null;
        }
        return username;
    }

    static boolean requireValidCsrf(HttpServletRequest req, HttpServletResponse res) throws IOException {
        HttpSession session = req.getSession(false);
        String token = req.getHeader(AssistantApiHandler.CSRF_HEADER_NAME);
        if (!StoreUtil.isValidCsrfToken(session, token)) {
            writeResponse(res, ApiResponse.error(HttpServletResponse.SC_FORBIDDEN,
                    "Phiên làm việc không hợp lệ hoặc đã hết hạn. Vui lòng tải lại trang."));
            return false;
        }
        return true;
    }

    static String readJsonBodyOrWriteError(HttpServletRequest req, HttpServletResponse res) throws IOException {
        req.setCharacterEncoding("UTF-8");
        try {
            return AssistantApiHandler.readLimitedBody(
                    req.getInputStream(), AssistantApiHandler.MAX_REQUEST_BODY_BYTES);
        } catch (BodyTooLargeException e) {
            writeResponse(res, ApiResponse.error(413, "Nội dung yêu cầu vượt quá giới hạn 4 KB."));
            return null;
        }
    }

    static void writeResponse(HttpServletResponse res, ApiResponse apiResponse) throws IOException {
        prepareJsonHeaders(res);
        res.setStatus(apiResponse.getStatusCode());
        for (Map.Entry<String, String> header : apiResponse.getHeaders().entrySet()) {
            res.setHeader(header.getKey(), header.getValue());
        }
        res.getWriter().write(AssistantApiHandler.toJson(apiResponse.getBody()));
    }
}
