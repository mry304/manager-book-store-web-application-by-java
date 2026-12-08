package servlets;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.bittercode.model.CoinTransaction;
import com.bittercode.model.CoinTransactionType;
import com.bittercode.service.BookCoinService;
import com.bittercode.service.impl.BookCoinServiceImpl;

/**
 * Servlet hiển thị số dư và lịch sử giao dịch Book Coins của khách hàng đang đăng nhập.
 * URL: GET /book-coins
 */
public class BookCoinsServlet extends HttpServlet {
    private static final Logger LOGGER = Logger.getLogger(BookCoinsServlet.class.getName());
    private static final long serialVersionUID = 1L;
    private static final int PAGE_SIZE = 10;

    private final BookCoinService bookCoinService = new BookCoinServiceImpl();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        res.setContentType("text/html; charset=UTF-8");

        String username = ConsignmentServletHelper.requireCustomer(req, res);
        if (username == null) {
            return;
        }

        int page = parsePositiveInt(req.getParameter("page"), 1);
        int offset = (page - 1) * PAGE_SIZE;

        long balance = 0L;
        List<CoinTransaction> transactions = Collections.emptyList();
        Map<Long, String> consignedBookTitles = Collections.emptyMap();
        boolean hasNext = false;

        try {
            balance = bookCoinService.getBalance(username);
            List<CoinTransaction> fetched = bookCoinService.getHistory(username, PAGE_SIZE + 1, offset);
            if (fetched.size() > PAGE_SIZE) {
                hasNext = true;
                transactions = new ArrayList<>(fetched.subList(0, PAGE_SIZE));
            } else {
                transactions = fetched;
            }

            List<Long> consignBookIds = extractConsignRewardBookIds(transactions);
            if (!consignBookIds.isEmpty()) {
                consignedBookTitles = bookCoinService.findConsignedBookTitles(consignBookIds);
            }
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Error loading customer Book Coins history", e);
            req.setAttribute("errorMsg", "Không thể tải dữ liệu Book Coins lúc này, vui lòng thử lại sau.");
        }

        req.setAttribute("balance", balance);
        req.setAttribute("transactions", transactions);
        req.setAttribute("consignedBookTitles", consignedBookTitles);
        req.setAttribute("currentPage", page);
        req.setAttribute("hasNext", hasNext);
        req.getRequestDispatcher("/book-coins.jsp").forward(req, res);
    }

    private List<Long> extractConsignRewardBookIds(List<CoinTransaction> transactions) {
        if (transactions == null || transactions.isEmpty()) {
            return Collections.emptyList();
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (CoinTransaction tx : transactions) {
            if (tx == null || !CoinTransactionType.CONSIGN_REWARD.name().equalsIgnoreCase(tx.getType())) {
                continue;
            }
            String refId = tx.getRefId();
            if (refId == null || refId.trim().isEmpty()) {
                continue;
            }
            try {
                long id = Long.parseLong(refId.trim());
                if (id > 0) {
                    ids.add(id);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return new ArrayList<>(ids);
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
