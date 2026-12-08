<%@ page language="java" contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.net.URLEncoder, java.nio.charset.StandardCharsets, java.text.SimpleDateFormat" %>
<%@ page import="com.bittercode.constant.BookCoinPolicy, com.bittercode.model.ConsignmentStatus, com.bittercode.model.UsedBook, com.bittercode.model.UserRole, com.bittercode.util.StoreUtil" %>
<%
    if (!StoreUtil.isLoggedIn(UserRole.SELLER, session)) {
        response.sendRedirect(request.getContextPath() + "/SellerLogin.html");
        return;
    }
    UsedBook usedBook = (UsedBook) request.getAttribute("usedBook");
    if (usedBook == null) {
        response.sendRedirect(request.getContextPath() + "/admin-consignments");
        return;
    }
    ConsignmentStatus st = usedBook.getConsignmentStatus();
    if (st == null) st = ConsignmentStatus.PENDING_REVIEW;
    boolean canTakeAction = (st == ConsignmentStatus.PENDING_REVIEW || st == ConsignmentStatus.NEED_MORE_INFO);

    String csrfToken = (String) request.getAttribute("csrfToken");
    if (csrfToken == null || csrfToken.isEmpty()) {
        csrfToken = StoreUtil.getOrCreateCsrfToken(session);
    }

    String flashMsg = (String) request.getAttribute("flashMsg");
    String flashType = (String) request.getAttribute("flashType");
    String approvedBarcode = (String) request.getAttribute("approvedBarcode");
    if ((approvedBarcode == null || approvedBarcode.isEmpty()) && usedBook.getBookBarcode() != null) {
        approvedBarcode = usedBook.getBookBarcode();
    }
    String prevReason = (String) request.getAttribute("prevReason");
    String prevNote = (String) request.getAttribute("prevNote");

    String consignorFullName = (String) request.getAttribute("consignorFullName");
    String consignorPhone = (String) request.getAttribute("consignorPhone");
    String consignorEmail = (String) request.getAttribute("consignorEmail");

    long expectedCoins = usedBook.getResalePrice() / BookCoinPolicy.CONSIGNMENT_REWARD_DIVISOR;
    SimpleDateFormat sdf = new SimpleDateFormat("dd/MM/yyyy HH:mm");
%>

<jsp:include page="SellerHome.html" />

<script>
  if (typeof activeTab !== 'undefined' && document.getElementById(activeTab)) {
    document.getElementById(activeTab).classList.remove('active');
  }
  var consignTab = document.getElementById('admin-consignments');
  if (consignTab) {
    consignTab.classList.add('active');
  }
</script>

<style>
  .acd-wrap { padding: 32px 36px 48px; max-width: 1180px; margin: 0 auto; }
  .acd-grid { display: grid; grid-template-columns: 1.45fr 1fr; gap: 24px; align-items: start; }
  .acd-card { background: #fff; border: 1px solid rgba(197,137,64,0.22); border-radius: 16px; padding: 24px; box-shadow: 0 4px 18px rgba(63,47,31,0.06); margin-bottom: 20px; }
  .acd-card h2 { font-family: 'Playfair Display', serif; font-size: 1.2rem; font-weight: 700; margin: 0 0 14px; color: var(--text-primary); }
  .acd-kv { display: grid; grid-template-columns: 170px 1fr; gap: 10px; padding: 8px 0; border-bottom: 1px dashed #efe7da; font-size: 0.9rem; }
  .acd-kv:last-child { border-bottom: none; }
  .acd-k { color: var(--text-secondary); font-weight: 600; }
  .acd-gallery { display: flex; flex-wrap: wrap; gap: 12px; margin-top: 10px; }
  .acd-gallery img { width: 148px; height: 196px; object-fit: cover; border-radius: 10px; border: 1px solid #e2d8ca; }
  .acd-action-box { padding: 16px; border: 1px solid #e7dfd3; border-radius: 12px; background: #fffcf7; margin-bottom: 16px; }
  @media (max-width: 960px) { .acd-wrap { padding: 20px 14px 36px; } .acd-grid { grid-template-columns: 1fr; } .acd-kv { grid-template-columns: 1fr; gap: 4px; } }
</style>

<main class="admin-main-content">
  <div class="acd-wrap">
    <div style="display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:12px; margin-bottom:18px;">
      <div>
        <a href="admin-consignments" style="font-size:0.88rem; font-weight:600; color:var(--accent-primary); text-decoration:none;">&larr; Quay lại danh sách duyệt ký gửi</a>
        <h1 style="font-family:'Playfair Display',serif; font-size:1.7rem; font-weight:800; margin:6px 0 0; color:var(--text-primary);">
          Chi Tiết Ký Gửi #<%= usedBook.getId() %>
        </h1>
      </div>
      <span class="badge-order-base <%= st.getBadgeClass() %>" style="font-size:0.86rem; padding:6px 14px;">
        <%= StoreUtil.escapeHtml(st.getDisplayName()) %>
      </span>
    </div>

    <% if (flashMsg != null && !flashMsg.isEmpty()) {
        String alertClass = "error".equals(flashType) ? "alert-danger" : ("warning".equals(flashType) ? "alert-warning" : "alert-success");
    %>
      <div class="alert <%= alertClass %>" style="border-radius:12px; margin-bottom:20px;" role="alert">
        <div><%= StoreUtil.escapeHtml(flashMsg) %></div>
        <% if (approvedBarcode != null && !approvedBarcode.isEmpty() && st == ConsignmentStatus.LISTED) { %>
          <div style="margin-top:8px;">
            <a href="book-detail?barcode=<%= URLEncoder.encode(approvedBarcode, StandardCharsets.UTF_8) %>" class="btn-pill-buy">
              Xem sách trên cửa hàng (<%= StoreUtil.escapeHtml(approvedBarcode) %>) &rarr;
            </a>
          </div>
        <% } %>
      </div>
    <% } %>

    <div class="acd-grid">
      <div>
        <section class="acd-card">
          <h2>Thông tin sách ký gửi</h2>
          <div class="acd-kv"><div class="acd-k">Tiêu đề</div><div><strong><%= StoreUtil.escapeHtml(usedBook.getTitle()) %></strong></div></div>
          <div class="acd-kv"><div class="acd-k">Tác giả</div><div><%= StoreUtil.escapeHtml(usedBook.getAuthor()) %></div></div>
          <div class="acd-kv"><div class="acd-k">Nhà xuất bản</div><div><%= usedBook.getPublisher() != null && !usedBook.getPublisher().isEmpty() ? StoreUtil.escapeHtml(usedBook.getPublisher()) : "--" %></div></div>
          <div class="acd-kv"><div class="acd-k">Giá bìa gốc</div><div><%= StoreUtil.formatPrice(usedBook.getOriginalPrice()) %></div></div>
          <div class="acd-kv">
            <div class="acd-k">Giá bán lại</div>
            <div>
              <strong style="color:var(--accent-hover);"><%= StoreUtil.formatPrice(usedBook.getResalePrice()) %></strong>
              <% if (usedBook.getResalePrice() > usedBook.getOriginalPrice()) { %>
                <span style="color:#b91c1c; font-size:0.8rem; margin-left:8px;">(Vượt giá gốc - không đủ điều kiện duyệt)</span>
              <% } %>
            </div>
          </div>
          <div class="acd-kv">
            <div class="acd-k">Tình trạng</div>
            <div>
              <strong><%= usedBook.getConditionPercent() %>%</strong>
              <% if (usedBook.getConditionPercent() < BookCoinPolicy.MIN_APPROVAL_CONDITION_PERCENT) { %>
                <span style="color:#b91c1c; font-size:0.8rem; margin-left:8px;">(Dưới ngưỡng <%= BookCoinPolicy.MIN_APPROVAL_CONDITION_PERCENT %>%)</span>
              <% } %>
            </div>
          </div>
          <div class="acd-kv"><div class="acd-k">Thưởng dự kiến</div><div><%= String.format(java.util.Locale.GERMANY, "%,d", expectedCoins) %> Book Coins</div></div>
          <div class="acd-kv"><div class="acd-k">Mô tả chi tiết</div><div style="white-space:pre-line;"><%= usedBook.getDescription() != null && !usedBook.getDescription().isEmpty() ? StoreUtil.escapeHtml(usedBook.getDescription()) : "--" %></div></div>
          <div class="acd-kv"><div class="acd-k">Ngày gửi</div><div><%= usedBook.getCreatedAt() != null ? sdf.format(usedBook.getCreatedAt()) : "--" %></div></div>
        </section>

        <section class="acd-card">
          <h2>Hình ảnh sách thực tế (<%= usedBook.getImageFileNames().size() %> ảnh)</h2>
          <% if (usedBook.getImageFileNames().isEmpty()) { %>
            <p style="color:var(--text-secondary); margin:0;">Chưa có hình ảnh đính kèm.</p>
          <% } else { %>
            <div class="acd-gallery">
              <% for (String fileName : usedBook.getImageFileNames()) { %>
                <a href="<%= request.getContextPath() + "/" + BookCoinPolicy.CONSIGNMENT_IMAGE_URL_PREFIX + StoreUtil.escapeHtml(fileName) %>" target="_blank" rel="noopener">
                  <img src="<%= request.getContextPath() + "/" + BookCoinPolicy.CONSIGNMENT_IMAGE_URL_PREFIX + StoreUtil.escapeHtml(fileName) %>"
                       alt="Ảnh ký gửi #<%= usedBook.getId() %>">
                </a>
              <% } %>
            </div>
          <% } %>
        </section>
      </div>

      <div>
        <section class="acd-card">
          <h2>Người ký gửi</h2>
          <div class="acd-kv"><div class="acd-k">Tên đăng nhập</div><div><strong><%= StoreUtil.escapeHtml(usedBook.getConsignorUsername()) %></strong></div></div>
          <div class="acd-kv"><div class="acd-k">Họ và tên</div><div><%= consignorFullName != null && !consignorFullName.isEmpty() ? StoreUtil.escapeHtml(consignorFullName) : "--" %></div></div>
          <div class="acd-kv"><div class="acd-k">Email</div><div><%= consignorEmail != null && !consignorEmail.isEmpty() ? StoreUtil.escapeHtml(consignorEmail) : "--" %></div></div>
          <div class="acd-kv"><div class="acd-k">Số điện thoại</div><div><%= consignorPhone != null && !consignorPhone.isEmpty() ? StoreUtil.escapeHtml(consignorPhone) : "--" %></div></div>
        </section>

        <section class="acd-card">
          <h2>Thông tin kiểm duyệt</h2>
          <div class="acd-kv"><div class="acd-k">Trạng thái</div><div><span class="badge-order-base <%= st.getBadgeClass() %>"><%= StoreUtil.escapeHtml(st.getDisplayName()) %></span></div></div>
          <% if (usedBook.getReviewNote() != null && !usedBook.getReviewNote().isEmpty()) { %>
            <div class="acd-kv"><div class="acd-k">Lý do / Ghi chú</div><div style="white-space:pre-line;"><%= StoreUtil.escapeHtml(usedBook.getReviewNote()) %></div></div>
          <% } %>
          <% if (usedBook.getInfoDeadline() != null) { %>
            <div class="acd-kv"><div class="acd-k">Hạn bổ sung</div><div><%= sdf.format(usedBook.getInfoDeadline()) %></div></div>
          <% } %>
          <% if (usedBook.getReviewedBy() != null && !usedBook.getReviewedBy().isEmpty()) { %>
            <div class="acd-kv"><div class="acd-k">Người duyệt</div><div><%= StoreUtil.escapeHtml(usedBook.getReviewedBy()) %></div></div>
          <% } %>
          <% if (usedBook.getReviewedAt() != null) { %>
            <div class="acd-kv"><div class="acd-k">Thời gian duyệt</div><div><%= sdf.format(usedBook.getReviewedAt()) %></div></div>
          <% } %>
          <% if (usedBook.getBookBarcode() != null && !usedBook.getBookBarcode().isEmpty()) { %>
            <div class="acd-kv">
              <div class="acd-k">Mã sách trên kệ</div>
              <div>
                <a href="book-detail?barcode=<%= URLEncoder.encode(usedBook.getBookBarcode(), StandardCharsets.UTF_8) %>" style="font-weight:700; color:var(--accent-primary);">
                  <%= StoreUtil.escapeHtml(usedBook.getBookBarcode()) %>
                </a>
              </div>
            </div>
          <% } %>
          <% if (usedBook.getSoldOrderId() != null && !usedBook.getSoldOrderId().isEmpty()) { %>
            <div class="acd-kv"><div class="acd-k">Mã đơn đã bán</div><div><%= StoreUtil.escapeHtml(usedBook.getSoldOrderId()) %></div></div>
          <% } %>
        </section>

        <% if (canTakeAction) { %>
          <section class="acd-card">
            <h2>Xử lý yêu cầu</h2>

            <form action="admin-consignment-action" method="post" class="acd-action-box js-admin-action-form">
              <input type="hidden" name="csrfToken" value="<%= StoreUtil.escapeHtml(csrfToken) %>">
              <input type="hidden" name="id" value="<%= usedBook.getId() %>">
              <input type="hidden" name="action" value="approve">
              <div style="font-weight:700; margin-bottom:6px; color:#15803d;">1. Duyệt &amp; Đăng bán lên kệ</div>
              <p style="font-size:0.83rem; color:var(--text-secondary); margin:0 0 12px;">
                Tạo sách mới trong kho với số lượng = 1, mã <strong><%= StoreUtil.escapeHtml(BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX + usedBook.getId()) %></strong>.
              </p>
              <button type="submit" class="btn-checkout-shelf" style="width:100%;">Duyệt Ký Gửi &rarr;</button>
            </form>

            <form action="admin-consignment-action" method="post" class="acd-action-box js-admin-action-form">
              <input type="hidden" name="csrfToken" value="<%= StoreUtil.escapeHtml(csrfToken) %>">
              <input type="hidden" name="id" value="<%= usedBook.getId() %>">
              <input type="hidden" name="action" value="need_info">
              <div style="font-weight:700; margin-bottom:6px; color:#b45309;">2. Yêu cầu bổ sung thông tin</div>
              <textarea name="note" rows="3" required minlength="<%= BookCoinPolicy.MIN_ADMIN_NOTE_LENGTH %>"
                        placeholder="Nhập nội dung yêu cầu bổ sung (tối thiểu <%= BookCoinPolicy.MIN_ADMIN_NOTE_LENGTH %> ký tự)..."
                        style="width:100%; padding:10px 12px; border:1px solid #cbd5e1; border-radius:10px; margin-bottom:10px; font-family:inherit; font-size:0.88rem;"><%= StoreUtil.escapeHtml(prevNote) %></textarea>
              <button type="submit" class="btn-pill-secondary" style="width:100%; border-color:#d97706; color:#92400e;">
                Yêu cầu bổ sung (+<%= BookCoinPolicy.INFO_RESPONSE_DEADLINE_DAYS %> ngày)
              </button>
            </form>

            <form action="admin-consignment-action" method="post" class="acd-action-box js-admin-action-form" style="margin-bottom:0;">
              <input type="hidden" name="csrfToken" value="<%= StoreUtil.escapeHtml(csrfToken) %>">
              <input type="hidden" name="id" value="<%= usedBook.getId() %>">
              <input type="hidden" name="action" value="reject">
              <div style="font-weight:700; margin-bottom:6px; color:#b91c1c;">3. Từ chối yêu cầu</div>
              <textarea name="reason" rows="3" required minlength="<%= BookCoinPolicy.MIN_ADMIN_NOTE_LENGTH %>"
                        placeholder="Nhập lý do từ chối (tối thiểu <%= BookCoinPolicy.MIN_ADMIN_NOTE_LENGTH %> ký tự)..."
                        style="width:100%; padding:10px 12px; border:1px solid #cbd5e1; border-radius:10px; margin-bottom:10px; font-family:inherit; font-size:0.88rem;"><%= StoreUtil.escapeHtml(prevReason) %></textarea>
              <button type="submit" class="btn-pill-secondary" style="width:100%; border-color:#dc2626; color:#b91c1c;">
                Từ chối yêu cầu
              </button>
            </form>
          </section>
        <% } %>
      </div>
    </div>
  </div>
</main>

<script>
document.querySelectorAll('.js-admin-action-form').forEach(function(form) {
  form.addEventListener('submit', function() {
    var btns = document.querySelectorAll('.js-admin-action-form button[type="submit"]');
    btns.forEach(function(btn) { btn.disabled = true; });
  });
});
</script>
