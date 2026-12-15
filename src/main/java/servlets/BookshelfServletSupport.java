package servlets;

import java.io.IOException;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.model.UserRole;
import com.bittercode.service.AssistantApiHandler;
import com.bittercode.service.AssistantApiHandler.ApiResponse;
import com.bittercode.service.AssistantApiHandler.BodyTooLargeException;
import com.bittercode.service.BookshelfApiHandler;
import com.bittercode.util.StoreUtil;

/**
 * Tiện ích dùng chung cho các servlet /api/bookshelf/*:
 * kiểm tra phiên CUSTOMER (chặn SELLER & guest bằng 403), CSRF header X-CSRF-Token,
 * đọc body UTF-8 giới hạn 16 KB (413), trả JSON qua Jackson ObjectMapper.
 */
final class BookshelfServletSupport {

    private static volatile BookshelfApiHandler sharedHandler;

    private BookshelfServletSupport() {
    }

    static BookshelfApiHandler getHandler() {
        BookshelfApiHandler instance = sharedHandler;
        if (instance == null) {
            synchronized (BookshelfServletSupport.class) {
                if (sharedHandler == null) {
                    sharedHandler = new BookshelfApiHandler();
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
     * Chỉ cho phép khách hàng đã đăng nhập (CUSTOMER). Khách vãng lai và SELLER đều nhận 403 JSON.
     */
    static String requireCustomerUsername(HttpServletRequest req, HttpServletResponse res) throws IOException {
        HttpSession session = req.getSession(false);
        boolean isCustomer = StoreUtil.isLoggedIn(UserRole.CUSTOMER, session);
        boolean isSeller = StoreUtil.isLoggedIn(UserRole.SELLER, session);
        String username = StoreUtil.getCustomerUsername(session);

        ApiResponse authError = BookshelfApiHandler.checkCustomerAuthorization(isCustomer, isSeller, username);
        if (authError != null) {
            writeResponse(res, authError);
            return null;
        }
        return username.trim();
    }

    /**
     * Kiểm tra CSRF token qua header X-CSRF-Token bằng StoreUtil.isValidCsrfToken.
     */
    static boolean requireValidCsrf(HttpServletRequest req, HttpServletResponse res) throws IOException {
        HttpSession session = req.getSession(false);
        String token = req.getHeader(BookshelfApiHandler.CSRF_HEADER_NAME);
        ApiResponse csrfError = BookshelfApiHandler.checkCsrfValidation(
                StoreUtil.isValidCsrfToken(session, token));
        if (csrfError != null) {
            writeResponse(res, csrfError);
            return false;
        }
        return true;
    }

    /**
     * Đặt UTF-8 trước khi đọc luồng body và giới hạn tối đa 16 KB.
     */
    static String readJsonBodyOrWriteError(HttpServletRequest req, HttpServletResponse res) throws IOException {
        req.setCharacterEncoding("UTF-8");
        try {
            return AssistantApiHandler.readLimitedBody(
                    req.getInputStream(), BookshelfApiHandler.MAX_REQUEST_BODY_BYTES);
        } catch (BodyTooLargeException e) {
            writeResponse(res, ApiResponse.error(413, "Nội dung yêu cầu vượt quá giới hạn 16 KB."));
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
