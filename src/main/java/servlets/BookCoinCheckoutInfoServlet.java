package servlets;

import java.io.IOException;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.model.Cart;
import com.bittercode.model.UserRole;
import com.bittercode.service.BookCoinService;
import com.bittercode.service.impl.BookCoinServiceImpl;
import com.bittercode.service.impl.OrderServiceImpl;
import com.bittercode.util.StoreUtil;

/**
 * API JSON cung cấp thông tin Book Coins dùng cho trang thanh toán của khách hàng (CUSTOMER).
 * URL: GET /api/book-coins/checkout-info
 */
public class BookCoinCheckoutInfoServlet extends HttpServlet {
    private static final Logger LOGGER = Logger.getLogger(BookCoinCheckoutInfoServlet.class.getName());
    private static final long serialVersionUID = 1L;

    private final BookCoinService bookCoinService = new BookCoinServiceImpl();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        res.setContentType("application/json; charset=UTF-8");
        res.setHeader("Cache-Control", "no-cache, no-store, must-revalidate");
        res.setHeader("Pragma", "no-cache");
        res.setDateHeader("Expires", 0);

        HttpSession session = req.getSession(false);
        if (!StoreUtil.isLoggedIn(UserRole.CUSTOMER, session)) {
            res.setStatus(HttpServletResponse.SC_FORBIDDEN);
            res.getWriter().write("{\"error\":1,\"message\":\"Access denied\"}");
            return;
        }

        String username = StoreUtil.getCustomerUsername(session);
        if (username == null || username.trim().isEmpty()) {
            res.setStatus(HttpServletResponse.SC_FORBIDDEN);
            res.getWriter().write("{\"error\":1,\"message\":\"Access denied\"}");
            return;
        }

        try {
            Object cartObj = session.getAttribute("cartItems");
            if (!(cartObj instanceof List<?>)) {
                res.getWriter().write("{\"balance\":0,\"goodsTotal\":0,\"maxRedeemable\":0}");
                return;
            }
            @SuppressWarnings("unchecked")
            List<Cart> cartItems = (List<Cart>) cartObj;
            if (cartItems.isEmpty()) {
                res.getWriter().write("{\"balance\":0,\"goodsTotal\":0,\"maxRedeemable\":0}");
                return;
            }

            long goodsTotal = OrderServiceImpl.calculateGoodsTotalVnd(cartItems);
            long balance = bookCoinService.getBalance(username.trim());
            long maxRedeemable = bookCoinService.calculateMaxRedeemable(balance, goodsTotal);

            res.getWriter().write("{\"balance\":" + balance
                    + ",\"goodsTotal\":" + goodsTotal
                    + ",\"maxRedeemable\":" + maxRedeemable + "}");
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Error loading Book Coins checkout info", e);
            res.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            res.getWriter().write("{\"error\":1,\"message\":\"Internal server error\"}");
        }
    }
}
