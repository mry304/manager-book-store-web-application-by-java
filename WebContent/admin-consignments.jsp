<%@ page language="java" contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.text.SimpleDateFormat, java.util.List" %>
<%@ page import="com.bittercode.constant.BookCoinPolicy, com.bittercode.model.ConsignmentStatus, com.bittercode.model.UsedBook, com.bittercode.model.UserRole, com.bittercode.util.StoreUtil" %>
<%
    if (!StoreUtil.isLoggedIn(UserRole.SELLER, session)) {
        response.sendRedirect(request.getContextPath() + "/SellerLogin.html");
        return;
    }
    @SuppressWarnings("unchecked")
    List<UsedBook> consignments = (List<UsedBook>) request.getAttribute("consignments");
    String statusFilter = (String) request.getAttribute("statusFilter");
    if (statusFilter == null || statusFilter.isEmpty()) {
        statusFilter = ConsignmentStatus.PENDING_REVIEW.name();
    }
    Integer currentPageObj = (Integer) request.getAttribute("currentPage");
    int currentPage = currentPageObj != null ? currentPageObj : 1;
    Boolean hasNextObj = (Boolean) request.getAttribute("hasNext");
    boolean hasNext = Boolean.TRUE.equals(hasNextObj);
    String flashMsg = (String) request.getAttribute("flashMsg");
    String flashType = (String) request.getAttribute("flashType");
    String errorMsg = (String) request.getAttribute("errorMsg");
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
  .ac-wrap { padding: 32px 36px 48px; max-width: 1320px; margin: 0 auto; }
  .ac-title { font-family: 'Playfair Display', serif; font-size: 1.75rem; font-weight: 800; color: var(--text-primary); margin: 0 0 6px; }
  .ac-subtitle { font-size: 0.9rem; color: var(--text-secondary); margin: 0 0 22px; }
  .ac-filters { display: flex; flex-wrap: wrap; gap: 10px; margin-bottom: 22px; }
  .ac-filter-pill { display: inline-flex; align-items: center; padding: 8px 16px; border-radius: 999px; border: 1.5px solid rgba(197,137,64,0.28); background: #fff; color: var(--text-primary) !important; font-size: 0.86rem; font-weight: 600; text-decoration: none !important; transition: all .15s; }
  .ac-filter-pill:hover { border-color: var(--accent-primary); background: #fff9ed; }
  .ac-filter-pill.active { background: var(--accent-primary); border-color: var(--accent-primary); color: #fff !important; }
  .ac-table-wrap { background: #fff; border: 1px solid rgba(197,137,64,0.18); border-radius: 16px; overflow-x: auto; box-shadow: 0 4px 18px rgba(63,47,31,0.06); }
  .ac-table { width: 100%; border-collapse: collapse; font-size: 0.88rem; }
  .ac-table thead th { background: linear-gradient(135deg, #3d2b1f, #4a3728); color: #f4ead4; padding: 13px 14px; text-align: left; font-size: 0.78rem; text-transform: uppercase; letter-spacing: 0.03em; white-space: nowrap; }
  .ac-table tbody tr { border-bottom: 1px solid rgba(197,137,64,0.1); }
  .ac-table tbody tr:hover { background: #fffbf3; }
  .ac-table td { padding: 12px 14px; vertical-align: middle; }
  .ac-thumb { width: 46px; height: 62px; object-fit: cover; border-radius: 6px; border: 1px solid #e5ddd0; }
  .ac-thumb-empty { width: 46px; height: 62px; border-radius: 6px; background: #f3ece1; color: #8c7b68; font-size: 0.68rem; display: flex; align-items: center; justify-content: center; text-align: center; }
  .ac-pagination { display: flex; justify-content: space-between; align-items: center; margin-top: 20px; flex-wrap: wrap; gap: 12px; }
  @media (max-width: 991px) { .ac-wrap { padding: 20px 14px 36px; } }
</style>

<main class="admin-main-content">
  <div class="ac-wrap">
    <h1 class="ac-title">Duyệt Yêu Cầu Ký Gửi Sách Cũ</h1>
    <p class="ac-subtitle">Kiểm duyệt thông tin, hình ảnh sách cũ ký gửi từ khách hàng và đưa lên kệ bán</p>

    <% if (flashMsg != null && !flashMsg.isEmpty()) { %>
      <div class="alert <%= "error".equals(flashType) ? "alert-danger" : ("warning".equals(flashType) ? "alert-warning" : "alert-success") %>" style="border-radius:12px; margin-bottom:18px;" role="alert">
        <%= StoreUtil.escapeHtml(flashMsg) %>
      </div>
    <% } %>
    <% if (errorMsg != null && !errorMsg.isEmpty()) { %>
      <div class="alert alert-danger" style="border-radius:12px; margin-bottom:18px;" role="alert">
        <%= StoreUtil.escapeHtml(errorMsg) %>
      </div>
    <% } %>

    <nav class="ac-filters" aria-label="Lọc trạng thái ký gửi">
      <a href="admin-consignments?status=PENDING_REVIEW" class="ac-filter-pill <%= "PENDING_REVIEW".equals(statusFilter) ? "active" : "" %>">Chờ duyệt</a>
      <a href="admin-consignments?status=NEED_MORE_INFO" class="ac-filter-pill <%= "NEED_MORE_INFO".equals(statusFilter) ? "active" : "" %>">Cần bổ sung</a>
      <a href="admin-consignments?status=LISTED" class="ac-filter-pill <%= "LISTED".equals(statusFilter) ? "active" : "" %>">Đang bán</a>
      <a href="admin-consignments?status=SOLD" class="ac-filter-pill <%= "SOLD".equals(statusFilter) ? "active" : "" %>">Đã bán</a>
      <a href="admin-consignments?status=REJECTED" class="ac-filter-pill <%= "REJECTED".equals(statusFilter) ? "active" : "" %>">Từ chối</a>
      <a href="admin-consignments?status=ALL" class="ac-filter-pill <%= "ALL".equals(statusFilter) ? "active" : "" %>">Tất cả</a>
    </nav>

    <div class="ac-table-wrap">
      <% if (consignments == null || consignments.isEmpty()) { %>
        <div style="padding:48px 20px; text-align:center; color:var(--text-secondary);">
          Không có yêu cầu ký gửi nào phù hợp với bộ lọc hiện tại.
        </div>
      <% } else { %>
        <table class="ac-table">
          <thead>
            <tr>
              <th>Ảnh</th>
              <th>Mã / Tiêu đề</th>
              <th>Người ký gửi</th>
              <th>Giá gốc</th>
              <th>Giá bán lại</th>
              <th>Tình trạng</th>
              <th>Ngày gửi</th>
              <th>Trạng thái</th>
              <th>Thao tác</th>
            </tr>
          </thead>
          <tbody>
            <% for (UsedBook ub : consignments) {
                ConsignmentStatus st = ub.getConsignmentStatus();
                if (st == null) st = ConsignmentStatus.PENDING_REVIEW;
                String firstImg = (ub.getImageFileNames() != null && !ub.getImageFileNames().isEmpty())
                        ? ub.getImageFileNames().get(0) : null;
            %>
              <tr>
                <td>
                  <% if (firstImg != null) { %>
                    <img class="ac-thumb"
                         src="<%= request.getContextPath() + "/" + BookCoinPolicy.CONSIGNMENT_IMAGE_URL_PREFIX + StoreUtil.escapeHtml(firstImg) %>"
                         alt="<%= StoreUtil.escapeHtml(ub.getTitle()) %>">
                  <% } else { %>
                    <div class="ac-thumb-empty">Không có ảnh</div>
                  <% } %>
                </td>
                <td>
                  <div style="font-weight:700; color:var(--text-primary);">#<%= ub.getId() %> &mdash; <%= StoreUtil.escapeHtml(ub.getTitle()) %></div>
                  <div style="font-size:0.78rem; color:var(--text-secondary);">Tác giả: <%= StoreUtil.escapeHtml(ub.getAuthor()) %></div>
                </td>
                <td><strong><%= StoreUtil.escapeHtml(ub.getConsignorUsername()) %></strong></td>
                <td><%= StoreUtil.formatPrice(ub.getOriginalPrice()) %></td>
                <td><strong style="color:var(--accent-hover);"><%= StoreUtil.formatPrice(ub.getResalePrice()) %></strong></td>
                <td>
                  <strong><%= ub.getConditionPercent() %>%</strong>
                  <% if (ub.getConditionPercent() < BookCoinPolicy.MIN_APPROVAL_CONDITION_PERCENT) { %>
                    <div style="font-size:0.72rem; color:#b91c1c;">&lt; <%= BookCoinPolicy.MIN_APPROVAL_CONDITION_PERCENT %>%</div>
                  <% } %>
                </td>
                <td style="white-space:nowrap;"><%= ub.getCreatedAt() != null ? sdf.format(ub.getCreatedAt()) : "--" %></td>
                <td>
                  <span class="badge-order-base <%= st.getBadgeClass() %>">
                    <%= StoreUtil.escapeHtml(st.getDisplayName()) %>
                  </span>
                </td>
                <td>
                  <a href="admin-consignment-detail?id=<%= ub.getId() %>" class="btn-pill-buy" style="white-space:nowrap;">Xem chi tiết</a>
                </td>
              </tr>
            <% } %>
          </tbody>
        </table>
      <% } %>
    </div>

    <div class="ac-pagination">
      <div style="font-size:0.88rem; color:var(--text-secondary);">Trang <%= currentPage %></div>
      <div style="display:flex; gap:10px;">
        <% if (currentPage > 1) { %>
          <a class="btn-pill-secondary" href="admin-consignments?status=<%= StoreUtil.escapeHtml(statusFilter) %>&page=<%= currentPage - 1 %>">&larr; Trang trước</a>
        <% } %>
        <% if (hasNext) { %>
          <a class="btn-pill-secondary" href="admin-consignments?status=<%= StoreUtil.escapeHtml(statusFilter) %>&page=<%= currentPage + 1 %>">Trang sau &rarr;</a>
        <% } %>
      </div>
    </div>
  </div>
</main>
