package servlets;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.model.Book;
import com.bittercode.model.UsedBook;
import com.bittercode.model.UserRole;
import com.bittercode.service.BookService;
import com.bittercode.service.ConsignmentService;
import com.bittercode.service.impl.BookServiceImpl;
import com.bittercode.service.impl.ConsignmentServiceImpl;
import com.bittercode.util.StoreUtil;

import java.util.logging.Level;
import java.util.logging.Logger;
public class ViewBookServlet extends HttpServlet {
    private static final Logger LOGGER = Logger.getLogger(ViewBookServlet.class.getName());


    BookService bookService = new BookServiceImpl();
    ConsignmentService consignmentService = new ConsignmentServiceImpl();

    private static final String[] COVER_COLORS = {
        "#047857", // vibrant emerald
        "#be123c", // royal ruby crimson
        "#1d4ed8", // sapphire cobalt blue
        "#b45309", // golden amber leather
        "#6d28d9", // royal amethyst violet
        "#0f766e", // deep ocean teal
        "#c2410c", // fiery terracotta
        "#1e293b"  // sleek midnight slate
    };

    public void service(HttpServletRequest req, HttpServletResponse res) throws IOException, ServletException {
        PrintWriter pw = res.getWriter();
        res.setContentType("text/html; charset=UTF-8");

        // Check if customer or seller is logged in, or else return to login page
        if (!StoreUtil.isLoggedIn(UserRole.CUSTOMER, req.getSession()) && !StoreUtil.isLoggedIn(UserRole.SELLER, req.getSession())) {
            RequestDispatcher rd = req.getRequestDispatcher("CustomerLogin.html");
            rd.include(req, res);
            pw.println("<div class='bookshelf-auth-wrap' style='margin-top:-20px; margin-bottom:20px;'><div class='alert alert-warning text-center' style='border-radius:12px;'>Vui lòng đăng nhập để tiếp tục!</div></div>");
            return;
        }

        try {
            // Post-Redirect-Get pattern: If POST with selectedBookId, update cart and redirect to clean GET viewbook
            if ("POST".equalsIgnoreCase(req.getMethod()) && req.getParameter("selectedBookId") != null) {
                StoreUtil.updateCartItems(req);
                res.sendRedirect("viewbook");
                return;
            }

            // Add or Remove items from the cart, if requested
            StoreUtil.updateCartItems(req);

            int page = getPage(req);
            final int pageSize = 12;
            String category = getCategory(req.getParameter("category"));
            int totalBooks = bookService.getBookCountByCategory(category);
            int totalPages = Math.max(1, (int) Math.ceil((double) totalBooks / pageSize));
            page = Math.min(page, totalPages);
            List<Book> books = bookService.getBooksByCategory(category, page, pageSize);
            Map<String, UsedBook> listedUsedMap = Collections.emptyMap();
            if (books != null && !books.isEmpty()) {
                List<String> barcodes = new ArrayList<>(books.size());
                for (Book b : books) {
                    if (b.getBarcode() != null) {
                        barcodes.add(b.getBarcode());
                    }
                }
                listedUsedMap = consignmentService.findListedByBarcodes(barcodes);
            }

            // Select matching header based on logged in role
            String homeHeader = StoreUtil.isLoggedIn(UserRole.SELLER, req.getSession()) ? "SellerHome.html" : "CustomerHome.html";
            RequestDispatcher rd = req.getRequestDispatcher(homeHeader);
            rd.include(req, res);

            HttpSession session = req.getSession();

            // Set Available Books tab as active and render cart count badge
            StoreUtil.setActiveTab(pw, "books", session);
            String cartNotice = (String) session.getAttribute("cartNotice");
            if (cartNotice != null) {
                session.removeAttribute("cartNotice");
            }

            // Featured Book data (spotlight the first book if available)
            String featuredTitle = "The Last Thing He Told Me";
            String featuredAuthor = "Laura Dave";
            String featuredColor = "#255e50";
            if (books != null && !books.isEmpty()) {
                Book fBook = books.get(0);
                featuredTitle = fBook.getName();
                featuredAuthor = fBook.getAuthor();
                featuredColor = getBookColor(fBook.getBarcode());
            }

            pw.println("<main class=\"bookshelf-canvas\" style=\"padding-top:20px;\">");
            pw.println("  <section class=\"bookshelf-board\" aria-label=\"Online Book Store Shelves\">");
            pw.println("    <div class=\"bookshelf-stage\">");
            if (cartNotice != null && !cartNotice.trim().isEmpty()) {
                pw.println("      <div class='alert alert-warning text-center' style='border-radius:12px; margin-bottom:18px; font-weight:600;'>"
                        + escapeHtml(cartNotice) + "</div>");
            }

            // --- Upper Shelf (Hero / Featured / Author / Audio Player) ---
            pw.println("      <section class=\"top-shelf\">");
            pw.println("        <div class=\"hero-copy\">");
            pw.println("          <h1>Sách Mới &amp;<br>Thịnh Hành</h1>");
            pw.println("          <p>Khám phá thế giới tri thức từ các tác giả nổi tiếng.</p>");
            pw.println("          <div class=\"pill-search-input\">");
            pw.println("            <span>&#9906;</span>");
            pw.println("            <input type=\"search\" id=\"bookSearchInput\" placeholder=\"Tìm kiếm tựa sách, tác giả, chủ đề...\" onkeyup=\"filterBooks()\">");
            pw.println("          </div>");
            pw.println("        </div>");

            pw.println("        <div class=\"book-standing-3d featured-book\" style=\"--book-color:" + featuredColor + "\">");
            pw.println("          <span class=\"book-kicker\">Tác Phẩm Nổi Bật</span>");
            pw.println("          <span class=\"book-title\">" + escapeHtml(featuredTitle) + "</span>");
            pw.println("          <span class=\"book-author\">" + escapeHtml(featuredAuthor) + "</span>");
            pw.println("        </div>");

            pw.println("        <span class=\"vertical-label\">Tác Giả Nổi Bật</span>");
            pw.println("        <article class=\"author-card\">");
            pw.println("          <div class=\"author-card__header\">Stephen King<strong>Tuyển Tập</strong></div>");
            pw.println("          <div class=\"author-card__portrait\"></div>");
            pw.println("        </article>");

            // Secondary Featured Book (spotlight the second book if available)
            String secondTitle = "C++ Primer";
            String secondAuthor = "Stanley Lippman";
            String secondColor = "#1c3d5a";
            if (books != null && books.size() > 1) {
                Book sBook = books.get(1);
                secondTitle = sBook.getName();
                secondAuthor = sBook.getAuthor();
                secondColor = getBookColor(sBook.getBarcode());
            }

            pw.println("        <span class=\"vertical-label\">Biên Tập Viên Chọn</span>");
            pw.println("        <div class=\"book-standing-3d featured-book-secondary\" style=\"--book-color:" + secondColor + "\">");
            pw.println("          <span class=\"book-kicker\">Gợi Ý Hàng Đầu</span>");
            pw.println("          <span class=\"book-title\">" + escapeHtml(secondTitle) + "</span>");
            pw.println("          <span class=\"book-author\">" + escapeHtml(secondAuthor) + "</span>");
            pw.println("        </div>");
            pw.println("      </section>");
            renderPagination(pw, category, page, totalPages, totalBooks);

            // --- 3D Shelf Divider ---
            pw.println("      <div class=\"shelf-divider\"></div>");

            // --- Lower Shelf (Recent Bestsellers Grid) ---
            pw.println("      <section class=\"bottom-shelf-layout\">");
            renderCategoryNavigation(pw, category);
            pw.println("        <span class=\"vertical-label\">" + getCategoryTitle(category) + "</span>");
            pw.println("        <div class=\"bottom-shelf-books\" id=\"bookshelfContainer\">");

            if (books != null && !books.isEmpty()) {
                for (Book book : books) {
                    pw.println(this.addBookToCard(session, book, listedUsedMap.get(book.getBarcode())));
                }
            } else {
                pw.println("<p style='grid-column: 1/-1; padding: 40px; text-align: center; color: var(--text-secondary);'>Hiện chưa có cuốn sách nào trong danh mục.</p>");
            }

            pw.println("        </div>");
            pw.println("      </section>");

            // --- Bottom Checkout Bar ---
            pw.println("      <footer class=\"bottom-shelf-footer\">");
            pw.println("        <span class=\"shelf-note\">Hiển thị các đầu sách tuyển chọn trực tiếp trên kệ</span>");
            pw.println("        <form action=\"cart\" method=\"post\">");
            pw.println("          <button type=\"submit\" class=\"btn-checkout-shelf\" name=\"cart\">Xem giỏ hàng &amp; Thanh toán &rarr;</button>");
            pw.println("        </form>");
            pw.println("      </footer>");

            pw.println("    </div>");
            pw.println("  </section>");
            pw.println("</main>");

            // Instant Client-Side Filter Script
            pw.println("<script>");
            pw.println("function filterBooks() {");
            pw.println("  var query = document.getElementById('bookSearchInput').value.toLowerCase();");
            pw.println("  var cards = document.querySelectorAll('.book-listing');");
            pw.println("  cards.forEach(function(card) {");
            pw.println("    var text = card.textContent.toLowerCase();");
            pw.println("    card.style.display = text.indexOf(query) !== -1 ? 'grid' : 'none';");
            pw.println("  });");
            pw.println("}");
            pw.println("</script>");

        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
        }
    }

    private int getPage(HttpServletRequest req) {
        try {
            return Math.max(1, Integer.parseInt(req.getParameter("page")));
        } catch (Exception ignored) {
            return 1;
        }
    }

    private void renderPagination(PrintWriter pw, String category, int page, int totalPages, int totalBooks) {
        if (totalPages <= 1) return;
        String categoryQuery = "ALL".equals(category) ? "" : "&category=" + category;
        pw.println("      <nav class=\"pagination-nav bookshelf-pagination\" aria-label=\"Phân trang danh mục sách\">");
        pw.println("        <span class=\"pagination-summary\">" + totalBooks + " đầu sách · Trang " + page + "/" + totalPages + "</span>");
        pw.println("        <div class=\"pagination-links\">");
        if (page > 1) pw.println("<a href=\"viewbook?page=" + (page - 1) + categoryQuery + "\">&larr; Trước</a>");
        for (int i = Math.max(1, page - 2); i <= Math.min(totalPages, page + 2); i++) {
            pw.println("<a class=\"" + (i == page ? "active" : "") + "\" href=\"viewbook?page=" + i + categoryQuery + "\">" + i + "</a>");
        }
        if (page < totalPages) pw.println("<a href=\"viewbook?page=" + (page + 1) + categoryQuery + "\">Tiếp &rarr;</a>");
        pw.println("        </div></nav>");
    }

    private void renderCategoryNavigation(PrintWriter pw, String category) {
        pw.println("        <nav class=\"book-category-nav\" aria-label=\"Danh mục sách\">");
        renderCategoryLink(pw, "ALL", "&#128218; Tất cả sách", category);
        renderCategoryLink(pw, "BESTSELLER", "&#128293; Bán chạy", category);
        renderCategoryLink(pw, "FEATURED", "&#10024; Nổi bật", category);
        renderCategoryLink(pw, "NEW", "&#127775; Mới về", category);
        pw.println("        </nav>");
    }

    private void renderCategoryLink(PrintWriter pw, String key, String label, String activeCategory) {
        String href = "ALL".equals(key) ? "viewbook" : "viewbook?category=" + key;
        pw.println("          <a href=\"" + href + "\" class=\"book-category-link " + (key.equals(activeCategory) ? "active" : "") + "\">" + label + "</a>");
    }

    private String getCategory(String category) {
        if ("BESTSELLER".equalsIgnoreCase(category) || "FEATURED".equalsIgnoreCase(category) || "NEW".equalsIgnoreCase(category)) return category.trim().toUpperCase();
        return "ALL";
    }

    private String getCategoryTitle(String category) {
        if ("BESTSELLER".equals(category)) return "Sách Bán Chạy";
        if ("FEATURED".equals(category)) return "Sách Nổi Bật";
        if ("NEW".equals(category)) return "Sách Mới Về";
        return "Danh Mục Sách";
    }

    public String addBookToCard(HttpSession session, Book book) {
        return addBookToCard(session, book, null);
    }

    public String addBookToCard(HttpSession session, Book book, UsedBook usedBook) {
        String bCode = book.getBarcode();
        String safeBarcode = escapeHtml(bCode);
        int bQty = book.getQuantity();
        boolean isUsedBook = usedBook != null;
        int maxAllowed = isUsedBook ? Math.min(1, bQty) : bQty;
        String bookColor = getBookColor(bCode);

        // Quantity of current book in cart
        int cartItemQty = 0;
        if (session.getAttribute("qty_" + bCode) != null) {
            cartItemQty = (int) session.getAttribute("qty_" + bCode);
        }
        if (isUsedBook && cartItemQty > 1) {
            cartItemQty = 1;
            session.setAttribute("qty_" + bCode, 1);
        }

        // Button / Stepper to add/remove item from cart
        String button = "";
        if (bQty > 0) {
            if (cartItemQty == 0) {
                button = "<form action=\"viewbook\" method=\"post\" style='margin:0;'>"
                        + "<input type='hidden' name='selectedBookId' value='" + safeBarcode + "'>"
                        + "<input type='hidden' name='qty_" + safeBarcode + "' value='1'/>"
                        + "<button type='submit' class=\"btn-pill-buy\" name='addToCart'>Chọn mua</button>"
                        + "</form>";
            } else {
                String plusDisabled = (isUsedBook && cartItemQty >= 1)
                        ? " disabled title=\"Sách cũ ký gửi chỉ có tối đa 1 cuốn\""
                        : " title=\"Thêm một\"";
                button = "<form method='post' action='viewbook' class='cart-stepper'>"
                        + "<button type='submit' name='removeFromCart' class=\"stepper-btn minus\" title=\"Bớt một\">&minus;</button>"
                        + "<input type='hidden' name='selectedBookId' value='" + safeBarcode + "'/>"
                        + "<label class='stepper-quantity-field' title='Nhập số lượng rồi nhấn Enter hoặc rời khỏi ô'>"
                        + "<span>SL</span><input type='number' name='quantity' class='stepper-qty-input' value='" + cartItemQty + "' min='1' max='" + maxAllowed + "' inputmode='numeric' aria-label='Số lượng " + escapeHtml(book.getName()) + "' onkeydown=\"if(event.key==='Enter'){event.preventDefault();this.form.requestSubmit(this.form.querySelector('.quantity-update'));}\" onblur=\"this.form.requestSubmit(this.form.querySelector('.quantity-update'));\">"
                        + "</label>"
                        + "<button type='submit' name='setQuantity' class=\"quantity-update\" hidden aria-label=\"Cập nhật số lượng\"></button>"
                        + "<button type='submit' name='addToCart' class=\"stepper-btn plus\"" + plusDisabled + ">&plus;</button>"
                        + "</form>";
            }
        } else {
            button = "<span class=\"badge-out-of-stock\">Tạm hết hàng</span>";
        }

        String[] kickers = {"BÁN CHẠY", "MỚI NHẤT", "GỢI Ý", "NỔI BẬT", "ĐẶC SẮC"};
        String kicker = isUsedBook ? "SÁCH CŨ" : kickers[Math.abs(bCode.hashCode()) % kickers.length];
        String usedBadge = isUsedBook
                ? "    <div style=\"margin-bottom:4px;\"><span style=\"display:inline-block; background:#fef3c7; color:#92400e; border:1px solid #fde68a; border-radius:999px; font-size:0.74rem; font-weight:700; padding:2px 9px;\">Sách cũ &middot; " + usedBook.getConditionPercent() + "%</span></div>"
                : "";

        return "<article class=\"book-listing\">"
                + "  <a href=\"book-detail?barcode=" + safeBarcode + "\" style=\"text-decoration:none; color:inherit;\">"
                + "  <div class=\"book-standing-3d\" style=\"--book-color:" + bookColor + "\">"
                + "    <div class=\"book-sheen-glare\"></div>"
                + "    <span class=\"book-kicker\">" + kicker + "</span>"
                + "    <span class=\"book-title\">" + escapeHtml(book.getName()) + "</span>"
                + "    <span class=\"book-author\">" + escapeHtml(book.getAuthor()) + "</span>"
                + "  </div>"
                + "  </a>"
                + "  <div class=\"listing-copy\">"
                + "    <div style=\"display:flex; align-items:center; gap:8px; margin-bottom:4px;\">"
                + "      <div class=\"stars\">&#9733;&#9733;&#9733;&#9733;&#9733;</div>"
                + "      <span class=\"badge-tag-star\" style=\"font-size:0.62rem; padding:1px 6px;\">4.9</span>"
                + "    </div>"
                + usedBadge
                + "    <h3 title=\"" + escapeHtml(book.getName()) + "\"><a href=\"book-detail?barcode=" + safeBarcode + "\" style=\"text-decoration:none; color:inherit;\">" + escapeHtml(book.getName()) + "</a></h3>"
                + "    <p class=\"author-text\">" + escapeHtml(book.getAuthor()) + "</p>"
                + "    <div class=\"price-tag\">" + StoreUtil.formatPrice(book.getPrice()) + "</div>"
                + button
                + "    <a href=\"book-detail?barcode=" + safeBarcode + "\" class=\"btn-pill-buy\" style=\"margin-top:8px; font-size:0.8rem; padding:6px 14px;\">&#128214; Xem chi ti&#7871;t</a>"
                + "  </div>"
                + "</article>";
    }

    private String getBookColor(String barcode) {
        if (barcode == null || barcode.isEmpty()) {
            return COVER_COLORS[0];
        }
        int index = Math.abs(barcode.hashCode()) % COVER_COLORS.length;
        return COVER_COLORS[index];
    }

    private String escapeHtml(String input) {
        if (input == null) return "";
        return input.replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;")
                    .replace("\"", "&quot;");
    }
}
