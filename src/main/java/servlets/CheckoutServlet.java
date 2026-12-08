package servlets;

import java.io.IOException;
import java.io.PrintWriter;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.model.UserRole;
import com.bittercode.util.StoreUtil;

import java.util.logging.Level;
import java.util.logging.Logger;
public class CheckoutServlet extends HttpServlet {
    private static final Logger LOGGER = Logger.getLogger(CheckoutServlet.class.getName());

    public void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException, ServletException {
        doPost(req, res);
    }

    public void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException, ServletException {
        req.setCharacterEncoding("UTF-8");
        res.setContentType("text/html; charset=UTF-8");
        PrintWriter pw = res.getWriter();
        HttpSession session = req.getSession();
        if (!StoreUtil.isLoggedIn(UserRole.CUSTOMER, session)) {
            RequestDispatcher rd = req.getRequestDispatcher("CustomerLogin.html");
            rd.include(req, res);
            pw.println("<table class=\"tab\"><tr><td>Vui lòng đăng nhập để tiếp tục!</td></tr></table>");
            return;
        }
        try {
            Object flashErrObj = session.getAttribute(ConsignmentServletHelper.CHECKOUT_FLASH_ERROR);
            String flashError = (flashErrObj instanceof String) ? (String) flashErrObj : null;
            if (flashErrObj != null) {
                session.removeAttribute(ConsignmentServletHelper.CHECKOUT_FLASH_ERROR);
            }

            RequestDispatcher rd = req.getRequestDispatcher("payment.html");
            rd.include(req, res);
            StoreUtil.setActiveTab(pw, "cart", session);

            Object amountObj = session.getAttribute("amountToPay");
            double amount = 0.0;
            if (amountObj instanceof Double) {
                amount = (Double) amountObj;
            } else if (amountObj != null) {
                try {
                    amount = Double.parseDouble(amountObj.toString());
                } catch (Exception ignored) {}
            }

            long goodsTotalRounded = Math.round(Math.max(0.0, amount));
            pw.println("<script>"
                    + "if (typeof window.initCheckoutAmountFallback === 'function') { window.initCheckoutAmountFallback(" + goodsTotalRounded + "); }"
                    + "var ctEl = document.getElementById('checkoutTotal'); if (ctEl) { ctEl.textContent = 'Tổng thanh toán: "
                    + StoreUtil.escapeHtml(StoreUtil.formatPrice(amount)).replace("'", "\\'")
                    + "'; }");
            if (flashError != null && !flashError.trim().isEmpty()) {
                String escapedHtml = StoreUtil.escapeHtml(flashError.trim())
                        .replace("\\", "\\\\")
                        .replace("'", "\\'")
                        .replace("\r", " ")
                        .replace("\n", " ");
                pw.println("var errEl = document.getElementById('checkoutError'); if (errEl) { errEl.innerHTML = '"
                        + escapedHtml + "'; errEl.style.display = 'block'; errEl.scrollIntoView({behavior:'smooth', block:'center'}); }");
            }
            pw.println("</script>");
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
    }

}
