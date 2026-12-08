<%@ page language="java" contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.util.List, java.text.SimpleDateFormat, java.net.URLEncoder" %>
<%@ page import="com.bittercode.model.AdminNotification, com.bittercode.util.StoreUtil, com.bittercode.constant.BookCoinPolicy" %>
<%!
  private String getVietnameseTypeLabel(String type) {
    if (type == null || type.trim().isEmpty()) {
      return "";
    }
    String clean = type.trim();
    if (BookCoinPolicy.NOTIF_CONSIGNMENT_SUBMITTED.equals(clean) || "CONSIGNMENT_SUBMITTED".equals(clean)) {
      return "Yêu cầu ký gửi mới";
    }
    if ("CONSIGNMENT_INFO_RESUBMITTED".equals(clean)
        || BookCoinPolicy.NOTIF_CONSIGNMENT_RESUBMITTED.equals(clean)) {
      return "Khách đã bổ sung thông tin ký gửi";
    }
    if (BookCoinPolicy.NOTIF_PAYMENT_RECONCILIATION.equals(clean) || "PAYMENT_RECONCILIATION".equals(clean)) {
      return "Cần đối soát thanh toán";
    }
    return clean;
  }
%>
<%
  List<AdminNotification> notifications = (List<AdminNotification>) request.getAttribute("notifications");
  String filter = (String) request.getAttribute("filter");
  if (filter == null) filter = "all";
  Integer pageObj = (Integer) request.getAttribute("currentPage");
  int currentPage = pageObj != null ? pageObj : 1;
  Boolean hasNextObj = (Boolean) request.getAttribute("hasNext");
  boolean hasNext = hasNextObj != null && hasNextObj;
  Long unreadObj = (Long) request.getAttribute("unreadCount");
  long unreadCount = unreadObj != null ? unreadObj : 0L;
  String csrfToken = (String) request.getAttribute("csrfToken");
  if (csrfToken == null) csrfToken = "";
  String flashMsg = (String) request.getAttribute("flashMsg");
  String flashType = (String) request.getAttribute("flashType");
  String errorMsg = (String) request.getAttribute("errorMsg");
  SimpleDateFormat sdf = new SimpleDateFormat("dd/MM/yyyy HH:mm");
%>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="UTF-8">
  <title>Thông báo quản trị - Sách Cũ &amp; Mới</title>
</head>
<body>
<jsp:include page="SellerHome.html" />
<script>
  (function () {
    var el = document.getElementById('admin-notifications');
    if (el) el.classList.add('active');
  })();
</script>

<style>
  .an-wrap { max-width: 1180px; margin: 0 auto; }
  .an-header { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 14px; margin-bottom: 18px; }
  .an-title { margin: 0; font-size: 1.5rem; font-weight: 800; color: var(--text-primary, #1f2937); }
  .an-subtitle { margin: 4px 0 0; font-size: 0.9rem; color: var(--text-secondary, #6b7280); }
  .an-toolbar { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 16px; }
  .an-filters { display: flex; flex-wrap: wrap; gap: 8px; }
  .an-filter-pill {
    display: inline-flex; align-items: center; gap: 6px; padding: 7px 14px; border-radius: 999px;
    font-size: 0.85rem; font-weight: 600; text-decoration: none; border: 1px solid var(--border-color, #d1d5db);
    color: var(--text-primary, #374151); background: #fff;
  }
  .an-filter-pill.active {
    background: var(--accent, #2563eb); color: #fff; border-color: var(--accent, #2563eb);
  }
  .an-flash {
    padding: 11px 15px; border-radius: 10px; margin-bottom: 16px; font-size: 0.9rem; font-weight: 500; border: 1px solid transparent;
  }
  .an-flash-success { background: #dcfce7; border-color: #86efac; color: #166534; }
  .an-flash-error { background: #fee2e2; border-color: #fca5a5; color: #991b1b; }
  .an-flash-info { background: #eff6ff; border-color: #bfdbfe; color: #1e40af; }
  .an-table-wrap {
    background: #fff; border: 1px solid var(--border-color, #e5e7eb); border-radius: 14px; overflow-x: auto;
    box-shadow: 0 2px 10px rgba(0, 0, 0, 0.04);
  }
  .an-table { width: 100%; border-collapse: collapse; min-width: 820px; }
  .an-table th {
    text-align: left; font-size: 0.8rem; text-transform: uppercase; letter-spacing: 0.03em;
    color: var(--text-secondary, #6b7280); padding: 12px 14px; border-bottom: 1px solid var(--border-color, #e5e7eb);
    background: #f9fafb;
  }
  .an-table td {
    padding: 13px 14px; border-bottom: 1px solid var(--border-color, #f1f5f9); font-size: 0.9rem; vertical-align: middle;
  }
  .an-table tr:last-child td { border-bottom: none; }
  .an-row-unread { background: #fffbeb; }
  .an-row-unread td:first-child { border-left: 4px solid #f59e0b; }
  .an-type-badge {
    display: inline-block; padding: 4px 10px; border-radius: 999px; font-size: 0.78rem; font-weight: 700;
    background: #eff6ff; color: #1d4ed8; white-space: nowrap;
  }
  .an-type-reconcile { background: #fef2f2; color: #b91c1c; }
  .an-status-unread {
    display: inline-block; padding: 3px 10px; border-radius: 999px; font-size: 0.78rem; font-weight: 700;
    background: #fef3c7; color: #92400e; white-space: nowrap;
  }
  .an-status-read {
    display: inline-block; padding: 3px 10px; border-radius: 999px; font-size: 0.78rem; font-weight: 600;
    background: #f3f4f6; color: #4b5563; white-space: nowrap;
  }
  .an-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
  .an-btn-link {
    display: inline-block; padding: 6px 12px; border-radius: 8px; font-size: 0.82rem; font-weight: 600;
    text-decoration: none; background: #2563eb; color: #fff; white-space: nowrap;
  }
  .an-btn-link:hover { background: #1d4ed8; color: #fff; }
  .an-btn-mark {
    padding: 6px 11px; border-radius: 8px; font-size: 0.82rem; font-weight: 600; cursor: pointer;
    border: 1px solid #d1d5db; background: #fff; color: #374151; white-space: nowrap;
  }
  .an-btn-mark:hover { background: #f3f4f6; }
  .an-btn-mark-all {
    padding: 8px 15px; border-radius: 10px; font-size: 0.86rem; font-weight: 600; cursor: pointer;
    border: 1px solid #1f2937; background: #1f2937; color: #fff;
  }
  .an-btn-mark-all:disabled { opacity: 0.45; cursor: not-allowed; }
  .an-empty { text-align: center; padding: 40px 20px; color: var(--text-secondary, #6b7280); font-size: 0.95rem; }
  .an-pagination { display: flex; align-items: center; justify-content: space-between; margin-top: 16px; }
</style>

<main class="admin-main">
  <div class="an-wrap">
    <div class="an-header">
      <div>
        <h1 class="an-title">Thông báo quản trị</h1>
        <p class="an-subtitle">Theo dõi các yêu cầu ký gửi và đối soát thanh toán cần xử lý (<%= unreadCount %> chưa đọc).</p>
      </div>
      <form method="post" action="admin-notifications-action" style="margin:0;">
        <input type="hidden" name="action" value="mark_all_read">
        <input type="hidden" name="filter" value="<%= StoreUtil.escapeHtml(filter) %>">
        <input type="hidden" name="page" value="<%= currentPage %>">
        <input type="hidden" name="csrfToken" value="<%= StoreUtil.escapeHtml(csrfToken) %>">
        <button type="submit" class="an-btn-mark-all" <%= unreadCount <= 0 ? "disabled" : "" %>>
          Đánh dấu tất cả đã đọc
        </button>
      </form>
    </div>

    <% if (flashMsg != null && !flashMsg.isEmpty()) { %>
      <div class="an-flash <%= "error".equals(flashType) ? "an-flash-error" : ("info".equals(flashType) ? "an-flash-info" : "an-flash-success") %>">
        <%= StoreUtil.escapeHtml(flashMsg) %>
      </div>
    <% } %>

    <% if (errorMsg != null && !errorMsg.isEmpty()) { %>
      <div class="an-flash an-flash-error"><%= StoreUtil.escapeHtml(errorMsg) %></div>
    <% } %>

    <div class="an-toolbar">
      <div class="an-filters">
        <a href="admin-notifications?filter=all" class="an-filter-pill <%= "all".equals(filter) ? "active" : "" %>">Tất cả</a>
        <a href="admin-notifications?filter=unread" class="an-filter-pill <%= "unread".equals(filter) ? "active" : "" %>">
          Chưa đọc (<%= unreadCount %>)
        </a>
      </div>
    </div>

    <div class="an-table-wrap">
      <% if (notifications == null || notifications.isEmpty()) { %>
        <div class="an-empty">
          <%= "unread".equals(filter) ? "Hiện không có thông báo chưa đọc nào." : "Chưa có thông báo nào." %>
        </div>
      <% } else { %>
        <table class="an-table">
          <thead>
            <tr>
              <th>Loại thông báo</th>
              <th>Nội dung</th>
              <th>Thời gian</th>
              <th>Trạng thái</th>
              <th>Hành động</th>
            </tr>
          </thead>
          <tbody>
            <% for (AdminNotification item : notifications) {
                 String rawType = item.getType() != null ? item.getType().trim() : "";
                 String rawRefId = item.getRefId() != null ? item.getRefId().trim() : "";
                 boolean isUnread = !item.isRead();
                 boolean isConsignment = rawType.startsWith("CONSIGNMENT_") && !rawRefId.isEmpty();
                 boolean isReconciliation = (BookCoinPolicy.NOTIF_PAYMENT_RECONCILIATION.equals(rawType)
                     || "PAYMENT_RECONCILIATION".equals(rawType)) && !rawRefId.isEmpty();
                 String typeLabel = getVietnameseTypeLabel(rawType);
            %>
              <tr class="<%= isUnread ? "an-row-unread" : "" %>">
                <td>
                  <span class="an-type-badge <%= isReconciliation ? "an-type-reconcile" : "" %>">
                    <%= StoreUtil.escapeHtml(typeLabel) %>
                  </span>
                </td>
                <td>
                  <div style="<%= isUnread ? "font-weight:600; color:#111827;" : "color:#374151;" %>">
                    <%= StoreUtil.escapeHtml(item.getMessage()) %>
                  </div>
                  <% if (isReconciliation) { %>
                    <div style="font-size:0.8rem; color:#6b7280; margin-top:4px;">
                      Mã đơn: <strong><%= StoreUtil.escapeHtml(rawRefId) %></strong>
                    </div>
                  <% } %>
                </td>
                <td style="white-space:nowrap;">
                  <%= item.getCreatedAt() != null ? StoreUtil.escapeHtml(sdf.format(item.getCreatedAt())) : "--" %>
                </td>
                <td>
                  <% if (isUnread) { %>
                    <span class="an-status-unread">Chưa đọc</span>
                  <% } else { %>
                    <span class="an-status-read">Đã đọc</span>
                  <% } %>
                </td>
                <td>
                  <div class="an-actions">
                    <% if (isConsignment) { %>
                      <a href="admin-consignment-detail?id=<%= StoreUtil.escapeHtml(URLEncoder.encode(rawRefId, "UTF-8")) %>"
                         class="an-btn-link">Xem ký gửi</a>
                    <% } else if (isReconciliation) { %>
                      <a href="orders?status=ALL&amp;q=<%= StoreUtil.escapeHtml(URLEncoder.encode(rawRefId, "UTF-8")) %>"
                         class="an-btn-link">Quản lý đơn hàng</a>
                    <% } %>

                    <% if (isUnread) { %>
                      <form method="post" action="admin-notifications-action" style="margin:0;">
                        <input type="hidden" name="action" value="mark_read">
                        <input type="hidden" name="id" value="<%= item.getId() %>">
                        <input type="hidden" name="filter" value="<%= StoreUtil.escapeHtml(filter) %>">
                        <input type="hidden" name="page" value="<%= currentPage %>">
                        <input type="hidden" name="csrfToken" value="<%= StoreUtil.escapeHtml(csrfToken) %>">
                        <button type="submit" class="an-btn-mark">Đánh dấu đã đọc</button>
                      </form>
                    <% } %>
                  </div>
                </td>
              </tr>
            <% } %>
          </tbody>
        </table>
      <% } %>
    </div>

    <div class="an-pagination">
      <div style="font-size:0.88rem; color:var(--text-secondary, #6b7280);">Trang <%= currentPage %></div>
      <div style="display:flex; gap:10px;">
        <% if (currentPage > 1) { %>
          <a class="btn-pill-secondary" href="admin-notifications?filter=<%= StoreUtil.escapeHtml(filter) %>&amp;page=<%= currentPage - 1 %>">&larr; Trang trước</a>
        <% } %>
        <% if (hasNext) { %>
          <a class="btn-pill-secondary" href="admin-notifications?filter=<%= StoreUtil.escapeHtml(filter) %>&amp;page=<%= currentPage + 1 %>">Trang sau &rarr;</a>
        <% } %>
      </div>
    </div>
  </div>
</main>
</body>
</html>
