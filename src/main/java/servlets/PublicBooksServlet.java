package servlets;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.constant.db.BooksDBConstants;
import com.bittercode.model.Book;
import com.bittercode.model.StoreException;
import com.bittercode.model.UsedBook;
import com.bittercode.model.UserRole;
import com.bittercode.service.AssistantApiHandler;
import com.bittercode.service.ConsignmentService;
import com.bittercode.service.impl.ConsignmentServiceImpl;
import com.bittercode.util.DBUtil;
import com.bittercode.util.StoreUtil;

/**
 * Public read-only catalog API for the landing page (index.html).
 * Returns currently on-sale books (quantity > 0 and active status) along with
 * caller authentication state so guests can browse books while detail/buy
 * actions require login.
 * URL: GET /api/public/books
 */
public class PublicBooksServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private static final Logger LOGGER = Logger.getLogger(PublicBooksServlet.class.getName());

    private static final int DEFAULT_PAGE_SIZE = 12;
    private static final int MAX_PAGE_SIZE = 24;

    private static final String SQL_ON_SALE_BOOKS =
            "SELECT barcode, name, author, price, quantity, publisher, image_url, description, status "
            + "FROM " + BooksDBConstants.TABLE_BOOK + " "
            + "WHERE quantity > 0 AND (status IS NULL OR UPPER(status) = 'ACTIVE') "
            + "ORDER BY barcode DESC";

    private static final String SQL_BESTSELLER_COUNTS =
            "SELECT od.book_barcode, SUM(od.quantity) AS sold_qty "
            + "FROM order_details od "
            + "INNER JOIN orders o ON o.order_id = od.order_id "
            + "WHERE UPPER(o.status) = 'COMPLETED' "
            + "GROUP BY od.book_barcode";

    private final ConsignmentService consignmentService = new ConsignmentServiceImpl();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        res.setContentType("application/json; charset=UTF-8");
        res.setCharacterEncoding("UTF-8");
        res.setHeader("Cache-Control", "no-cache, no-store, must-revalidate");
        res.setHeader("Pragma", "no-cache");
        res.setDateHeader("Expires", 0);

        HttpSession session = req.getSession(false);
        boolean isCustomer = StoreUtil.isLoggedIn(UserRole.CUSTOMER, session);
        boolean isSeller = StoreUtil.isLoggedIn(UserRole.SELLER, session);
        boolean authenticated = isCustomer || isSeller;
        String role = isSeller ? UserRole.SELLER.name() : (isCustomer ? UserRole.CUSTOMER.name() : null);

        String filter = normalizeFilter(req.getParameter("filter"));
        String sort = normalizeSort(req.getParameter("sort"));
        String query = req.getParameter("q") != null ? req.getParameter("q").trim() : "";
        int page = parsePositiveInt(req.getParameter("page"), 1);
        int pageSize = Math.min(MAX_PAGE_SIZE, parsePositiveInt(req.getParameter("size"), DEFAULT_PAGE_SIZE));

        try {
            List<Book> allOnSale = loadOnSaleBooks();
            Map<String, Integer> soldMap = loadBestsellerCounts();
            Map<String, UsedBook> usedMap = loadListedUsedBooks(allOnSale);

            Set<String> authors = new HashSet<>();
            int usedCount = 0;
            for (Book b : allOnSale) {
                if (b.getAuthor() != null && !b.getAuthor().trim().isEmpty()) {
                    authors.add(b.getAuthor().trim().toLowerCase(Locale.ROOT));
                }
                if (isUsedBook(b, usedMap)) {
                    usedCount++;
                }
            }

            // Pick top 3 featured books (prefer bestsellers / books with covers)
            List<Book> featuredCandidates = new ArrayList<>(allOnSale);
            featuredCandidates.sort((a, b) -> {
                int soldDiff = Integer.compare(
                        soldMap.getOrDefault(b.getBarcode(), 0),
                        soldMap.getOrDefault(a.getBarcode(), 0));
                if (soldDiff != 0) {
                    return soldDiff;
                }
                boolean aImg = a.getImageUrl() != null && !a.getImageUrl().trim().isEmpty();
                boolean bImg = b.getImageUrl() != null && !b.getImageUrl().trim().isEmpty();
                if (aImg != bImg) {
                    return bImg ? 1 : -1;
                }
                return Integer.compare(b.getQuantity(), a.getQuantity());
            });
            List<Map<String, Object>> featuredJson = new ArrayList<>();
            int featuredLimit = Math.min(3, featuredCandidates.size());
            String contextPath = req.getContextPath();
            for (int i = 0; i < featuredLimit; i++) {
                featuredJson.add(serializeBook(featuredCandidates.get(i), soldMap, usedMap, contextPath));
            }

            // Apply filter & search
            String lowerQuery = query.toLowerCase(Locale.ROOT);
            List<Book> filtered = new ArrayList<>();
            for (Book b : allOnSale) {
                if ("BESTSELLER".equals(filter) && soldMap.getOrDefault(b.getBarcode(), 0) <= 0) {
                    continue;
                }
                if ("USED".equals(filter) && !isUsedBook(b, usedMap)) {
                    continue;
                }
                if (!lowerQuery.isEmpty()) {
                    String nameLower = b.getName() != null ? b.getName().toLowerCase(Locale.ROOT) : "";
                    String authorLower = b.getAuthor() != null ? b.getAuthor().toLowerCase(Locale.ROOT) : "";
                    String pubLower = b.getPublisher() != null ? b.getPublisher().toLowerCase(Locale.ROOT) : "";
                    if (!nameLower.contains(lowerQuery) && !authorLower.contains(lowerQuery) && !pubLower.contains(lowerQuery)) {
                        continue;
                    }
                }
                filtered.add(b);
            }

            // Apply sort
            if ("BESTSELLER".equals(filter) && "default".equals(sort)) {
                filtered.sort((a, b) -> Integer.compare(
                        soldMap.getOrDefault(b.getBarcode(), 0),
                        soldMap.getOrDefault(a.getBarcode(), 0)));
            } else if ("price_asc".equals(sort)) {
                filtered.sort(Comparator.comparingDouble(Book::getPrice));
            } else if ("price_desc".equals(sort)) {
                filtered.sort((a, b) -> Double.compare(b.getPrice(), a.getPrice()));
            } else if ("title_asc".equals(sort)) {
                filtered.sort((a, b) -> {
                    String an = a.getName() != null ? a.getName() : "";
                    String bn = b.getName() != null ? b.getName() : "";
                    return an.compareToIgnoreCase(bn);
                });
            }

            int totalItems = filtered.size();
            int totalPages = Math.max(1, (int) Math.ceil((double) totalItems / pageSize));
            int safePage = Math.min(page, totalPages);
            int startIdx = (safePage - 1) * pageSize;
            int endIdx = Math.min(startIdx + pageSize, totalItems);

            List<Map<String, Object>> pageBooks = new ArrayList<>();
            for (int i = startIdx; i < endIdx; i++) {
                pageBooks.add(serializeBook(filtered.get(i), soldMap, usedMap, contextPath));
            }

            Map<String, Object> stats = new LinkedHashMap<>();
            stats.put("totalOnSale", allOnSale.size());
            stats.put("totalAuthors", authors.size());
            stats.put("usedCount", usedCount);

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("authenticated", authenticated);
            body.put("role", role);
            body.put("stats", stats);
            body.put("featured", featuredJson);
            body.put("books", pageBooks);
            body.put("page", safePage);
            body.put("pageSize", pageSize);
            body.put("totalItems", totalItems);
            body.put("totalPages", totalPages);

            res.setStatus(HttpServletResponse.SC_OK);
            res.getWriter().write(AssistantApiHandler.toJson(body));
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[PublicBooksServlet] Failed to load public catalog", e);
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("error", 1);
            err.put("message", "Không thể tải danh sách sách đang mở bán lúc này.");
            res.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            res.getWriter().write(AssistantApiHandler.toJson(err));
        }
    }

    private List<Book> loadOnSaleBooks() throws SQLException, StoreException {
        List<Book> books = new ArrayList<>();
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(SQL_ON_SALE_BOOKS);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Book b = new Book(
                        rs.getString(BooksDBConstants.COLUMN_BARCODE),
                        rs.getString(BooksDBConstants.COLUMN_NAME),
                        rs.getString(BooksDBConstants.COLUMN_AUTHOR),
                        rs.getDouble(BooksDBConstants.COLUMN_PRICE),
                        rs.getInt(BooksDBConstants.COLUMN_QUANTITY));
                b.setPublisher(rs.getString(BooksDBConstants.COLUMN_PUBLISHER));
                b.setImageUrl(rs.getString(BooksDBConstants.COLUMN_IMAGE_URL));
                b.setDescription(rs.getString(BooksDBConstants.COLUMN_DESCRIPTION));
                b.setStatus(rs.getString(BooksDBConstants.COLUMN_STATUS));
                books.add(b);
            }
        }
        return books;
    }

    private Map<String, Integer> loadBestsellerCounts() {
        Map<String, Integer> map = new HashMap<>();
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(SQL_BESTSELLER_COUNTS);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String bc = rs.getString("book_barcode");
                int qty = rs.getInt("sold_qty");
                if (bc != null) {
                    map.put(bc, qty);
                }
            }
        } catch (SQLException | StoreException e) {
            LOGGER.log(Level.WARNING, "[PublicBooksServlet] Could not query bestseller counts", e);
        }
        return map;
    }

    private Map<String, UsedBook> loadListedUsedBooks(List<Book> books) {
        if (books == null || books.isEmpty()) {
            return Collections.emptyMap();
        }
        List<String> barcodes = new ArrayList<>(books.size());
        for (Book b : books) {
            if (b.getBarcode() != null) {
                barcodes.add(b.getBarcode());
            }
        }
        try {
            Map<String, UsedBook> res = consignmentService.findListedByBarcodes(barcodes);
            return res != null ? res : Collections.emptyMap();
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "[PublicBooksServlet] Could not load used_books metadata", e);
            return Collections.emptyMap();
        }
    }

    private static boolean isUsedBook(Book book, Map<String, UsedBook> usedMap) {
        if (book == null || book.getBarcode() == null) {
            return false;
        }
        return usedMap.containsKey(book.getBarcode())
                || book.getBarcode().toUpperCase(Locale.ROOT).startsWith("UB-");
    }

    private static Map<String, Object> serializeBook(Book b,
                                                     Map<String, Integer> soldMap,
                                                     Map<String, UsedBook> usedMap,
                                                     String contextPath) {
        UsedBook used = usedMap.get(b.getBarcode());
        int soldQty = soldMap.getOrDefault(b.getBarcode(), 0);
        boolean isUsed = isUsedBook(b, usedMap);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("barcode", b.getBarcode());
        m.put("name", b.getName() != null ? b.getName() : "");
        m.put("author", b.getAuthor() != null ? b.getAuthor() : "");
        m.put("price", b.getPrice());
        m.put("quantity", b.getQuantity());
        m.put("publisher", b.getPublisher() != null ? b.getPublisher() : "");
        m.put("imageUrl", StoreUtil.resolveBookImageUrl(contextPath, b.getImageUrl()));
        m.put("description", b.getDescription() != null ? b.getDescription() : "");
        m.put("isUsed", isUsed);
        m.put("conditionPercent", used != null ? used.getConditionPercent() : null);
        m.put("isBestseller", soldQty > 0);
        m.put("soldCount", soldQty);
        return m;
    }

    private static String normalizeFilter(String raw) {
        if ("BESTSELLER".equalsIgnoreCase(raw)) return "BESTSELLER";
        if ("NEW".equalsIgnoreCase(raw)) return "NEW";
        if ("USED".equalsIgnoreCase(raw)) return "USED";
        return "ALL";
    }

    private static String normalizeSort(String raw) {
        if ("price_asc".equalsIgnoreCase(raw)) return "price_asc";
        if ("price_desc".equalsIgnoreCase(raw)) return "price_desc";
        if ("title_asc".equalsIgnoreCase(raw)) return "title_asc";
        return "default";
    }

    private static int parsePositiveInt(String raw, int fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            return v > 0 ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
