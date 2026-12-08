<%@ page language="java" contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.io.PrintWriter, java.text.SimpleDateFormat, java.util.List, java.util.Locale, java.util.Map" %>
<%@ page import="com.bittercode.constant.BookCoinPolicy, com.bittercode.model.CoinTransaction, com.bittercode.model.CoinTransactionType, com.bittercode.model.UserRole, com.bittercode.util.StoreUtil" %>
<%
    if (!StoreUtil.isLoggedIn(UserRole.CUSTOMER, session)) {
        response.sendRedirect(request.getContextPath() + "/userlog");
        return;
    }
    Long balanceObj = (Long) request.getAttribute("balance");
    long balance = balanceObj != null ? balanceObj : 0L;
    @SuppressWarnings("unchecked")
    List<CoinTransaction> transactions = (List<CoinTransaction>) request.getAttribute("transactions");
    @SuppressWarnings("unchecked")
    Map<Long, String> consignedBookTitles = (Map<Long, String>) request.getAttribute("consignedBookTitles");
    Integer currentPageObj = (Integer) request.getAttribute("currentPage");
    int currentPage = currentPageObj != null ? currentPageObj : 1;
    Boolean hasNextObj = (Boolean) request.getAttribute("hasNext");
    boolean hasNext = Boolean.TRUE.equals(hasNextObj);
    String errorMsg = (String) request.getAttribute("errorMsg");

    SimpleDateFormat sdf = new SimpleDateFormat("dd/MM/yyyy HH:mm");
    Locale viLocale = Locale.GERMANY;
%>
<jsp:include page="CustomerHome.html" />
<%
    PrintWriter tabWriter = new PrintWriter(out);
    StoreUtil.setActiveTab(tabWriter, "book-coins", session);
    tabWriter.flush();
%>

<style>
  .bc-summary-grid {
    display: grid;
    grid-template-columns: minmax(260px, 340px) 1fr;
    gap: 18px;
    margin-bottom: 24px;
  }
  .bc-balance-card {
    padding: 22px 24px;
    border-radius: 18px;
    background: linear-gradient(135deg, #3d2b1f, #5c3f28);
    color: #fdf8ef;
    box-shadow: 0 10px 24px rgba(63, 47, 31, 0.18);
  }
  .bc-balance-label {
    font-size: 0.84rem;
    text-transform: uppercase;
    letter-spacing: 0.04em;
    color: #ead6b7;
    margin-bottom: 6px;
  }
  .bc-balance-value {
    font-size: 2rem;
    font-weight: 800;
    line-height: 1.15;
    color: #fff;
  }
  .bc-policy-card {
    padding: 20px 24px;
    border-radius: 18px;
    background: #fffaf2;
    border: 1px solid rgba(197, 137, 64, 0.25);
    display: flex;
    flex-direction: column;
    justify-content: center;
    gap: 8px;
  }
  .bc-policy-title {
    margin: 0;
    font-size: 1rem;
    font-weight: 700;
    color: var(--text-primary);
  }
  .bc-policy-text {
    margin: 0;
    font-size: 0.9rem;
    line-height: 1.55;
    color: var(--text-secondary);
  }
  .bc-table-wrap {
    border: 1px solid rgba(197, 137, 64, 0.2);
    border-radius: 16px;
    overflow-x: auto;
    background: #fff;
  }
  .bc-table {
    width: 100%;
    border-collapse: collapse;
    font-size: 0.9rem;
  }
  .bc-table thead th {
    background: #f6efe4;
    color: #4a3728;
    font-size: 0.78rem;
    text-transform: uppercase;
    letter-spacing: 0.03em;
    padding: 13px 16px;
    text-align: left;
    white-space: nowrap;
    border-bottom: 1px solid rgba(197, 137, 64, 0.2);
  }
  .bc-table tbody tr {
    border-bottom: 1px solid rgba(197, 137, 64, 0.1);
  }
  .bc-table tbody tr:last-child {
    border-bottom: none;
  }
  .bc-table tbody tr:hover {
    background: #fffcf6;
  }
  .bc-table td {
    padding: 13px 16px;
    vertical-align: middle;
  }
  .bc-delta-plus {
    color: #15803d;
    font-weight: 700;
    white-space: nowrap;
  }
  .bc-delta-minus {
    color: #dc2626;
    font-weight: 700;
    white-space: nowrap;
  }
  .bc-delta-zero {
    color: var(--text-secondary);
    font-weight: 600;
  }
  .bc-pagination {
    display: flex;
    justify-content: space-between;
    align-items: center;
    flex-wrap: wrap;
    gap: 12px;
    margin-top: 20px;
  }
  @media (max-width: 768px) {
    .bc-summary-grid {
      grid-template-columns: 1fr;
    }
  }
</style>

<main class="bookshelf-canvas" style="padding-top:28px;">
  <div class="bookshelf-page-container" style="max-width:1080px; margin:0 auto;">
    <div class="bookshelf-page-card" style="box-shadow: var(--shadow-canvas);">
      <header class="bookshelf-page-header" style="display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:14px;">
        <div>
          <h1>Book Coins Của Tôi</h1>
          <p>Theo dõi số dư hiện tại và lịch sử biến động Book Coins</p>
        </div>
        <a href="<%= request.getContextPath() %>/my-consignments" class="btn-pill-buy">Xem sách ký gửi</a>
      </header>

      <% if (errorMsg != null && !errorMsg.isEmpty()) { %>
        <div class="alert alert-danger" style="border-radius:12px; margin-bottom:20px;" role="alert">
          <%= StoreUtil.escapeHtml(errorMsg) %>
        </div>
      <% } %>

      <section class="bc-summary-grid" aria-label="Tổng quan Book Coins">
        <div class="bc-balance-card">
          <div class="bc-balance-label">Số dư hiện tại</div>
          <div class="bc-balance-value"><%= String.format(viLocale, "%,d", balance) %> <span style="font-size:1rem; font-weight:600; color:#f4ead4;">Book Coins</span></div>
        </div>
        <div class="bc-policy-card">
          <h2 class="bc-policy-title">Cách tích lũy &amp; sử dụng Book Coins</h2>
          <p class="bc-policy-text">
            <strong>Tích lũy:</strong> Người ký gửi nhận <strong><%= BookCoinPolicy.CONSIGNMENT_REWARD_PERCENT %>%</strong> giá bán lại (làm tròn xuống) sau khi đơn hàng chứa sách ký gửi của mình hoàn tất.
          </p>
          <p class="bc-policy-text">
            <strong>Sử dụng khi thanh toán:</strong> Quy đổi <strong>1 Book Coin = <%= String.format(viLocale, "%,d", BookCoinPolicy.COIN_VALUE_VND) %> VNĐ</strong>;
            dùng tối đa <strong><%= BookCoinPolicy.MAX_REDEEM_PERCENT %>%</strong> tiền hàng của đơn;
            luôn còn ít nhất <strong><%= String.format(viLocale, "%,d", BookCoinPolicy.MIN_PAYABLE_VND) %> VNĐ</strong> phải thanh toán;
            Book Coins đã dùng được hoàn lại khi đơn hàng bị hủy.
          </p>
        </div>
      </section>

      <section aria-label="Lịch sử giao dịch Book Coins">
        <h2 style="font-size:1.1rem; font-weight:700; color:var(--text-primary); margin:0 0 14px;">Lịch sử giao dịch</h2>

        <% if (transactions == null || transactions.isEmpty()) { %>
          <div class="bookshelf-empty-state">
            <div class="empty-icon">&#129689;</div>
            <% if (currentPage > 1) { %>
              <h3>Không có giao dịch nào ở trang <%= currentPage %></h3>
              <p>Bạn có thể quay lại trang đầu để xem các giao dịch gần nhất.</p>
              <a href="<%= request.getContextPath() %>/book-coins?page=1" class="btn-checkout-shelf">Về trang đầu</a>
            <% } else { %>
              <h3>Bạn chưa có giao dịch Book Coins nào</h3>
              <p>Khi sách cũ bạn ký gửi được bán và đơn hàng hoàn tất, phần thưởng Book Coins sẽ xuất hiện tại đây.</p>
              <a href="<%= request.getContextPath() %>/consign" class="btn-checkout-shelf">Ký gửi sách cũ ngay &rarr;</a>
            <% } %>
          </div>
        <% } else { %>
          <div class="bc-table-wrap">
            <table class="bc-table">
              <thead>
                <tr>
                  <th>Thời gian</th>
                  <th>Loại giao dịch</th>
                  <th style="text-align:right;">Biến động</th>
                  <th style="text-align:right;">Số dư sau</th>
                  <th>Ghi chú</th>
                </tr>
              </thead>
              <tbody>
                <% for (CoinTransaction tx : transactions) {
                    CoinTransactionType txType = CoinTransactionType.fromString(tx.getType());
                    String typeLabel;
                    if (txType == CoinTransactionType.CONSIGN_REWARD) {
                        typeLabel = "Thưởng ký gửi";
                    } else if (txType == CoinTransactionType.ORDER_REDEEM) {
                        typeLabel = "Dùng cho đơn hàng";
                    } else if (txType == CoinTransactionType.ORDER_REFUND) {
                        typeLabel = "Hoàn coin đơn hàng";
                    } else {
                        typeLabel = tx.getType() != null ? tx.getType() : "--";
                    }

                    long signedAmount = tx.getAmount();
                    String formattedAbs = String.format(viLocale, "%,d", Math.abs(signedAmount));
                    String deltaDisplay;
                    String deltaClass;
                    if (signedAmount > 0) {
                        deltaDisplay = "+" + formattedAbs;
                        deltaClass = "bc-delta-plus";
                    } else if (signedAmount < 0) {
                        deltaDisplay = "\u2212" + formattedAbs;
                        deltaClass = "bc-delta-minus";
                    } else {
                        deltaDisplay = "0";
                        deltaClass = "bc-delta-zero";
                    }

                    String bookTitle = null;
                    if (txType == CoinTransactionType.CONSIGN_REWARD && tx.getRefId() != null && consignedBookTitles != null) {
                        try {
                            long refBookId = Long.parseLong(tx.getRefId().trim());
                            bookTitle = consignedBookTitles.get(refBookId);
                        } catch (NumberFormatException ignored) {
                        }
                    }

                    boolean isOrderType = (txType == CoinTransactionType.ORDER_REDEEM || txType == CoinTransactionType.ORDER_REFUND);
                    String orderIdVal = (tx.getOrderId() != null && !tx.getOrderId().trim().isEmpty()) ? tx.getOrderId().trim() : null;
                    String noteVal = (tx.getNote() != null && !tx.getNote().trim().isEmpty()) ? tx.getNote().trim() : null;
                %>
                  <tr>
                    <td style="white-space:nowrap; color:var(--text-secondary);">
                      <%= tx.getCreatedAt() != null ? sdf.format(tx.getCreatedAt()) : "--" %>
                    </td>
                    <td>
                      <span style="display:inline-block; padding:4px 10px; border-radius:999px; background:#f4ead4; color:#6b4416; font-size:0.82rem; font-weight:700; white-space:nowrap;">
                        <%= StoreUtil.escapeHtml(typeLabel) %>
                      </span>
                    </td>
                    <td style="text-align:right;" class="<%= deltaClass %>">
                      <%= deltaDisplay %>
                    </td>
                    <td style="text-align:right; font-weight:700; color:var(--text-primary); white-space:nowrap;">
                      <%= String.format(viLocale, "%,d", tx.getBalanceAfter()) %>
                    </td>
                    <td>
                      <% if (txType == CoinTransactionType.CONSIGN_REWARD) { %>
                        <% if (bookTitle != null && !bookTitle.trim().isEmpty()) { %>
                          <div style="font-weight:600; color:var(--text-primary);">Sách: <%= StoreUtil.escapeHtml(bookTitle) %></div>
                        <% } else if (tx.getRefId() != null && !tx.getRefId().trim().isEmpty()) { %>
                          <div style="font-weight:600; color:var(--text-primary);">Sách ký gửi #<%= StoreUtil.escapeHtml(tx.getRefId().trim()) %></div>
                        <% } %>
                      <% } else if (isOrderType && orderIdVal != null) { %>
                        <div style="font-weight:600; color:var(--text-primary);">Mã đơn: <%= StoreUtil.escapeHtml(orderIdVal) %></div>
                      <% } else if (txType == null && orderIdVal != null) { %>
                        <div style="font-weight:600; color:var(--text-primary);">Mã đơn: <%= StoreUtil.escapeHtml(orderIdVal) %></div>
                      <% } %>

                      <% if (noteVal != null) { %>
                        <div style="font-size:0.84rem; color:var(--text-secondary); margin-top:2px;"><%= StoreUtil.escapeHtml(noteVal) %></div>
                      <% } else if (bookTitle == null && !(isOrderType && orderIdVal != null)) { %>
                        <span style="color:var(--text-muted);">--</span>
                      <% } %>
                    </td>
                  </tr>
                <% } %>
              </tbody>
            </table>
          </div>

          <nav class="bc-pagination" aria-label="Phân trang lịch sử Book Coins">
            <div>
              <% if (currentPage > 1) { %>
                <a href="<%= request.getContextPath() %>/book-coins?page=<%= currentPage - 1 %>" class="btn-pill-buy">&larr; Trang trước</a>
              <% } %>
            </div>
            <span style="font-size:0.88rem; color:var(--text-secondary); font-weight:600;">Trang <%= currentPage %></span>
            <div>
              <% if (hasNext) { %>
                <a href="<%= request.getContextPath() %>/book-coins?page=<%= currentPage + 1 %>" class="btn-pill-buy">Trang sau &rarr;</a>
              <% } %>
            </div>
          </nav>
        <% } %>
      </section>
    </div>
  </div>
</main>
