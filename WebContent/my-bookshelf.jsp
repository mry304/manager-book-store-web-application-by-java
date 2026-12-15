<%@ page language="java" contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.io.PrintWriter" %>
<%@ page import="com.bittercode.model.UserRole, com.bittercode.util.StoreUtil" %>
<%
    if (!StoreUtil.isLoggedIn(UserRole.CUSTOMER, session) || StoreUtil.isLoggedIn(UserRole.SELLER, session)) {
        response.sendRedirect(request.getContextPath() + "/userlog");
        return;
    }
    String contextPath = request.getContextPath();
%>
<jsp:include page="CustomerHome.html" />
<%
    PrintWriter tabWriter = new PrintWriter(out);
    StoreUtil.setActiveTab(tabWriter, "my-bookshelf", session);
    tabWriter.flush();
%>
<link rel="stylesheet" href="<%= StoreUtil.escapeHtml(contextPath) %>/css/virtual-bookshelf.css">

<main class="bookshelf-canvas vbs-page" id="vbsApp"
      data-context-path="<%= StoreUtil.escapeHtml(contextPath) %>"
      data-store-url="<%= StoreUtil.escapeHtml(contextPath + "/viewbook") %>">
  <div class="vbs-container">

    <!-- Banner chế độ dữ liệu minh họa (?mock=1) -->
    <div class="vbs-mock-banner" id="vbsMockBanner" hidden role="status" aria-live="polite">
      <span class="vbs-mock-dot" aria-hidden="true"></span>
      <span class="vbs-mock-label">Dữ liệu minh họa</span>
      <span class="vbs-mock-desc">Đang xem trước giao diện tủ sách bằng bộ dữ liệu mẫu (không đọc/ghi CSDL).</span>
    </div>

    <!-- Đầu trang: Tiêu đề + Số liệu tổng quan + Vòng Thử thách đọc năm -->
    <header class="vbs-hero" aria-label="Tổng quan tủ sách và thử thách đọc">
      <div class="vbs-hero-left">
        <div class="vbs-eyebrow">
          <svg class="vbs-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"
               stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M4 19.5A2.5 2.5 0 0 1 6.5 17H20"></path>
            <path d="M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15A2.5 2.5 0 0 1 6.5 2z"></path>
          </svg>
          <span>Thư viện cá nhân</span>
        </div>
        <h1 class="vbs-title">Tủ sách của tôi</h1>
        <p class="vbs-subtitle">Góc lưu giữ những cuốn sách bạn đã sở hữu, tự do sắp xếp kệ gỗ và theo dõi hành trình đọc mỗi năm.</p>

        <div class="vbs-stats-row" aria-label="Thống kê đọc sách">
          <div class="vbs-stat-card">
            <span class="vbs-stat-value" id="vbsStatTotal">0</span>
            <span class="vbs-stat-label">Tổng số sách</span>
          </div>
          <div class="vbs-stat-card vbs-stat-reading">
            <span class="vbs-stat-value" id="vbsStatReading">0</span>
            <span class="vbs-stat-label">Đang đọc</span>
          </div>
          <div class="vbs-stat-card vbs-stat-finished">
            <span class="vbs-stat-value" id="vbsStatFinished">0</span>
            <span class="vbs-stat-label">Đã đọc xong</span>
          </div>
        </div>
      </div>

      <!-- Thẻ vòng tiến độ Thử thách đọc (SVG stroke-dashoffset + đặt/gỡ mục tiêu) -->
      <aside class="vbs-goal-card" id="vbsGoalCard" aria-label="Thử thách đọc trong năm">
        <div class="vbs-goal-main">
          <div class="vbs-goal-ring-wrap" aria-hidden="true">
            <svg class="vbs-goal-svg" viewBox="0 0 120 120">
              <circle class="vbs-goal-track" cx="60" cy="60" r="50"></circle>
              <circle class="vbs-goal-progress" id="vbsGoalCircle" cx="60" cy="60" r="50"></circle>
            </svg>
            <div class="vbs-goal-center">
              <span class="vbs-goal-fraction" id="vbsGoalFraction">0/0</span>
              <span class="vbs-goal-unit" id="vbsGoalUnit">cuốn</span>
            </div>
            <span class="vbs-goal-check-badge" id="vbsGoalCheckBadge" hidden>
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3"
                   stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <polyline points="20 6 9 17 4 12"></polyline>
              </svg>
            </span>
          </div>
          <div class="vbs-goal-copy">
            <h2 class="vbs-goal-heading" id="vbsGoalHeading">Thử thách đọc</h2>
            <p class="vbs-goal-status" id="vbsGoalStatus">Đang tải tiến độ mục tiêu đọc…</p>
            <div class="vbs-goal-meta-row">
              <span class="vbs-goal-pill" id="vbsGoalPill" hidden></span>
            </div>
            <div class="vbs-goal-actions" id="vbsGoalActions" hidden>
              <button type="button" class="vbs-goal-action-btn vbs-goal-action-primary" id="vbsGoalEditBtn"
                      aria-expanded="false" aria-controls="vbsGoalEditor">Đặt mục tiêu</button>
              <button type="button" class="vbs-goal-action-btn vbs-goal-action-ghost" id="vbsGoalDeleteBtn" hidden>Gỡ mục tiêu</button>
            </div>
          </div>
        </div>

        <!-- Bảng đặt mục tiêu đọc ngay trong trang -->
        <div class="vbs-goal-editor" id="vbsGoalEditor" hidden>
          <form class="vbs-goal-form" id="vbsGoalForm" novalidate>
            <div class="vbs-goal-form-top">
              <label for="vbsGoalTargetInput" class="vbs-form-label" id="vbsGoalInputLabel">Số cuốn mục tiêu trong năm</label>
              <div class="vbs-goal-stepper">
                <button type="button" class="vbs-step-btn" id="vbsGoalStepDown" aria-label="Giảm mục tiêu 1 cuốn">&minus;</button>
                <input type="number" id="vbsGoalTargetInput" name="goalTargetBooks" class="vbs-goal-number-input"
                       min="1" max="200" step="1" inputmode="numeric" value="12" required>
                <button type="button" class="vbs-step-btn" id="vbsGoalStepUp" aria-label="Tăng mục tiêu 1 cuốn">+</button>
              </div>
            </div>

            <div class="vbs-goal-presets" role="group" aria-label="Gợi ý nhanh mục tiêu số cuốn">
              <button type="button" class="vbs-chip-btn" data-goal-preset="6">6 cuốn</button>
              <button type="button" class="vbs-chip-btn" data-goal-preset="12">12 cuốn</button>
              <button type="button" class="vbs-chip-btn" data-goal-preset="24">24 cuốn</button>
              <button type="button" class="vbs-chip-btn" data-goal-preset="52">52 cuốn</button>
            </div>

            <div class="vbs-goal-form-actions">
              <button type="submit" class="vbs-btn-primary vbs-btn-sm" id="vbsGoalSaveBtn">Lưu mục tiêu</button>
              <button type="button" class="vbs-btn-secondary vbs-btn-sm" id="vbsGoalCancelBtn">Hủy</button>
            </div>
            <p class="vbs-form-error" id="vbsGoalError" role="alert" hidden></p>
          </form>
        </div>
      </aside>
    </header>

    <!-- Banner chúc mừng khi lần đầu hoàn thành thử thách đọc trong năm -->
    <div class="vbs-goal-celebration-banner" id="vbsGoalCelebrationBanner" hidden role="status" aria-live="polite">
      <div class="vbs-celebration-icon" aria-hidden="true">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2"
             stroke-linecap="round" stroke-linejoin="round">
          <path d="M6 9H4.5a2.5 2.5 0 0 1 0-5H6"></path>
          <path d="M18 9h1.5a2.5 2.5 0 0 0 0-5H18"></path>
          <path d="M4 22h16"></path>
          <path d="M10 14.66V17c0 .55-.47.98-.97 1.21C7.85 18.75 7 20.24 7 22"></path>
          <path d="M14 14.66V17c0 .55.47.98.97 1.21C16.15 18.75 17 20.24 17 22"></path>
          <path d="M18 2H6v7a6 6 0 0 0 12 0V2Z"></path>
        </svg>
      </div>
      <div class="vbs-celebration-copy">
        <strong class="vbs-celebration-title" id="vbsCelebrationBannerTitle">Hoàn thành thử thách đọc</strong>
        <span class="vbs-celebration-sub" id="vbsCelebrationBannerSub">Chúc mừng bạn đã chinh phục mục tiêu đọc năm nay!</span>
      </div>
      <button type="button" class="vbs-celebration-close" id="vbsCelebrationBannerClose" aria-label="Đóng thông báo hoàn thành thử thách">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2"
             stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <line x1="18" y1="6" x2="6" y2="18"></line>
          <line x1="6" y1="6" x2="18" y2="18"></line>
        </svg>
      </button>
    </div>

    <!-- Thanh công cụ quản lý kệ + Form tạo kệ ngay trong trang -->
    <section class="vbs-toolbar-wrap" id="vbsToolbarWrap" hidden aria-label="Quản lý kệ sách">
      <div class="vbs-toolbar">
        <div class="vbs-toolbar-info">
          <span class="vbs-toolbar-count" id="vbsShelfCountText">0 / 12 kệ</span>
          <span class="vbs-toolbar-hint">Kéo-thả sách giữa các kệ và ngăn kéo kho, hoặc bấm vào sách để chuyển kệ bằng bàn phím.</span>
        </div>
        <div class="vbs-toolbar-actions">
          <span class="vbs-limit-note" id="vbsShelfLimitNote" hidden>Đã đạt giới hạn tối đa số kệ</span>
          <button type="button" class="vbs-add-shelf-btn" id="vbsAddShelfBtn" aria-expanded="false" aria-controls="vbsCreateShelfPanel">
            <svg class="vbs-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4"
                 stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <line x1="12" y1="5" x2="12" y2="19"></line>
              <line x1="5" y1="12" x2="19" y2="12"></line>
            </svg>
            <span>Thêm kệ</span>
          </button>
        </div>
      </div>

      <!-- Form tạo kệ mới ngay trong trang -->
      <div class="vbs-create-shelf-panel" id="vbsCreateShelfPanel" hidden>
        <form class="vbs-create-shelf-form" id="vbsCreateShelfForm" novalidate>
          <div class="vbs-form-field">
            <label for="vbsNewShelfName" class="vbs-form-label">Tên kệ sách (1–60 ký tự)</label>
            <input type="text" id="vbsNewShelfName" name="newShelfName" class="vbs-form-input" maxlength="60"
                   placeholder="Ví dụ: Văn học yêu thích, Sách đọc cuối tuần…" autocomplete="off" required>
          </div>

          <div class="vbs-form-field">
            <span class="vbs-form-label" id="vbsCreateThemeLabel">Tông gỗ</span>
            <div class="vbs-swatch-group" id="vbsCreateThemeGroup" role="radiogroup" aria-labelledby="vbsCreateThemeLabel"></div>
          </div>

          <div class="vbs-form-actions">
            <button type="submit" class="vbs-btn-primary" id="vbsCreateShelfSubmit">Lưu kệ</button>
            <button type="button" class="vbs-btn-secondary" id="vbsCreateShelfCancel">Hủy</button>
          </div>
          <p class="vbs-form-error" id="vbsCreateShelfError" role="alert" hidden></p>
        </form>
      </div>
    </section>

    <!-- Khu vực tủ gỗ chính (skeleton / lỗi / trống / tủ gỗ nhiều tầng + ngăn kéo kho) -->
    <section class="vbs-stage" id="vbsStage" aria-live="polite" aria-busy="true">
      <div class="vbs-skeleton-cabinet" aria-label="Đang tải tủ sách của bạn">
        <div class="vbs-skeleton-tier">
          <div class="vbs-skeleton-spine" style="height: 186px; width: 42px;"></div>
          <div class="vbs-skeleton-spine" style="height: 210px; width: 48px;"></div>
          <div class="vbs-skeleton-spine" style="height: 174px; width: 38px;"></div>
          <div class="vbs-skeleton-spine" style="height: 202px; width: 44px;"></div>
          <div class="vbs-skeleton-spine" style="height: 192px; width: 40px;"></div>
          <div class="vbs-skeleton-spine" style="height: 216px; width: 46px;"></div>
          <div class="vbs-skeleton-spine" style="height: 182px; width: 36px;"></div>
        </div>
        <div class="vbs-skeleton-plank"></div>
        <div class="vbs-skeleton-tier">
          <div class="vbs-skeleton-spine" style="height: 198px; width: 46px;"></div>
          <div class="vbs-skeleton-spine" style="height: 176px; width: 38px;"></div>
          <div class="vbs-skeleton-spine" style="height: 208px; width: 44px;"></div>
          <div class="vbs-skeleton-spine" style="height: 188px; width: 40px;"></div>
          <div class="vbs-skeleton-spine" style="height: 214px; width: 50px;"></div>
        </div>
        <div class="vbs-skeleton-plank"></div>
      </div>
    </section>
  </div>
</main>

<!-- Bảng chi tiết sách (Modal desktop / Bottom Sheet mobile) + Điều khiển chuyển kệ/vị trí không cần kéo-thả -->
<div class="vbs-modal" id="vbsModal" role="dialog" aria-modal="true" aria-labelledby="vbsModalTitle" hidden>
  <div class="vbs-modal-backdrop" id="vbsModalBackdrop"></div>
  <div class="vbs-modal-dialog" id="vbsModalDialog" tabindex="-1">
    <div class="vbs-sheet-grabber" aria-hidden="true"></div>
    <button type="button" class="vbs-modal-close" id="vbsModalClose" aria-label="Đóng bảng chi tiết sách">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2"
           stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <line x1="18" y1="6" x2="6" y2="18"></line>
        <line x1="6" y1="6" x2="18" y2="18"></line>
      </svg>
    </button>

    <div class="vbs-modal-body">
      <div class="vbs-modal-cover-col">
        <div class="vbs-modal-cover-tilt" id="vbsModalCoverTilt">
          <div class="vbs-modal-book-stage" id="vbsModalCoverStage"></div>
          <div class="vbs-cover-glare" id="vbsCoverGlare" aria-hidden="true"></div>
          <div class="vbs-cover-shadow" id="vbsCoverShadow" aria-hidden="true"></div>
        </div>
      </div>
      <div class="vbs-modal-info-col" id="vbsModalInfoCol">
        <div class="vbs-modal-badges vbs-modal-reveal" id="vbsModalBadges"></div>
        <h2 class="vbs-modal-title vbs-modal-reveal" id="vbsModalTitle"></h2>
        <p class="vbs-modal-author vbs-modal-reveal" id="vbsModalAuthor"></p>

        <div class="vbs-modal-progress-box vbs-modal-reveal" id="vbsModalProgressBox">
          <div class="vbs-modal-progress-head">
            <div class="vbs-modal-progress-title-wrap">
              <label for="vbsProgressSlider" class="vbs-modal-progress-label">Tiến độ đọc</label>
              <span class="vbs-progress-saving-note" id="vbsProgressSavingNote" hidden>Đang lưu…</span>
            </div>
            <strong class="vbs-modal-progress-pct" id="vbsModalPercent">0%</strong>
          </div>
          <div class="vbs-modal-progress-track" role="progressbar" id="vbsModalProgressBar"
               aria-valuemin="0" aria-valuemax="100" aria-valuenow="0" aria-valuetext="0 phần trăm">
            <div class="vbs-modal-progress-fill" id="vbsModalProgressFill"></div>
          </div>

          <div class="vbs-progress-slider-row">
            <button type="button" class="vbs-step-btn vbs-progress-step-btn" id="vbsProgressDecBtn"
                    aria-label="Giảm tiến độ 5 phần trăm" title="Giảm 5%">&minus;5</button>
            <input type="range" id="vbsProgressSlider" name="readingProgress" class="vbs-progress-slider"
                   min="0" max="100" step="1" value="0"
                   aria-label="Thanh kéo tiến độ đọc" aria-valuetext="0 phần trăm">
            <button type="button" class="vbs-step-btn vbs-progress-step-btn" id="vbsProgressIncBtn"
                    aria-label="Tăng tiến độ 5 phần trăm" title="Tăng 5%">+5</button>
          </div>

          <div class="vbs-progress-presets" role="group" aria-label="Chọn nhanh tiến độ đọc">
            <button type="button" class="vbs-chip-btn" data-progress-preset="0">0%</button>
            <button type="button" class="vbs-chip-btn" data-progress-preset="25">25%</button>
            <button type="button" class="vbs-chip-btn" data-progress-preset="50">50%</button>
            <button type="button" class="vbs-chip-btn" data-progress-preset="75">75%</button>
            <button type="button" class="vbs-chip-btn vbs-chip-finish" data-progress-preset="100">Đã đọc xong</button>
          </div>

          <span class="vbs-sr-only" id="vbsProgressLiveStatus" role="status" aria-live="polite" aria-atomic="true"></span>
        </div>

        <!-- Đường thay thế không cần kéo-thả: chuyển kệ + dịch trái/phải -->
        <div class="vbs-modal-organize vbs-modal-reveal" id="vbsModalOrganize">
          <div class="vbs-organize-row">
            <label for="vbsMoveSelect" class="vbs-organize-label">Chuyển tới kệ…</label>
            <div class="vbs-organize-move-controls">
              <select id="vbsMoveSelect" name="targetShelf" class="vbs-organize-select" aria-label="Chọn kệ đích hoặc kho"></select>
              <button type="button" id="vbsMoveSubmitBtn" class="vbs-btn-primary vbs-btn-sm">Chuyển</button>
            </div>
          </div>
          <div class="vbs-organize-shift-row">
            <span class="vbs-organize-label">Vị trí trên kệ</span>
            <div class="vbs-shift-btns">
              <button type="button" id="vbsShiftLeftBtn" class="vbs-btn-secondary vbs-btn-sm" aria-label="Dịch sách sang trái">
                &larr; Dịch trái
              </button>
              <button type="button" id="vbsShiftRightBtn" class="vbs-btn-secondary vbs-btn-sm" aria-label="Dịch sách sang phải">
                Dịch phải &rarr;
              </button>
            </div>
          </div>
        </div>

        <dl class="vbs-modal-meta vbs-modal-reveal" id="vbsModalMeta"></dl>
      </div>
    </div>
  </div>
</div>

<!-- Hộp xác nhận xóa kệ trong trang (không dùng window.confirm) -->
<div class="vbs-confirm-modal" id="vbsConfirmModal" role="alertdialog" aria-modal="true"
     aria-labelledby="vbsConfirmTitle" aria-describedby="vbsConfirmDesc" hidden>
  <div class="vbs-confirm-backdrop" id="vbsConfirmBackdrop"></div>
  <div class="vbs-confirm-dialog" id="vbsConfirmDialog" tabindex="-1">
    <h3 class="vbs-confirm-title" id="vbsConfirmTitle">Xóa kệ sách?</h3>
    <p class="vbs-confirm-desc" id="vbsConfirmDesc"></p>
    <div class="vbs-confirm-actions">
      <button type="button" class="vbs-btn-secondary" id="vbsConfirmCancelBtn">Hủy</button>
      <button type="button" class="vbs-btn-danger" id="vbsConfirmOkBtn">Xóa kệ</button>
    </div>
  </div>
</div>

<!-- Canvas dùng chung cho hiệu ứng confetti (dọn dẹp sau khi hoàn tất) -->
<canvas class="vbs-confetti-canvas" id="vbsConfettiCanvas" aria-hidden="true"></canvas>

<!-- Vùng Toast thông báo (góc dưới trái, tránh đè widget chat AI ở góc dưới phải) -->
<div class="vbs-toast-region" id="vbsToastRegion" role="status" aria-live="polite" aria-atomic="false"></div>

<!-- Thư viện cục bộ: GSAP 3.13.0 + Flip + SortableJS 1.15.6 + canvas-confetti 1.9.4 (không nạp CDN; có fallback nếu thiếu) -->
<script src="<%= StoreUtil.escapeHtml(contextPath) %>/js/vendor/gsap.min.js" defer></script>
<script src="<%= StoreUtil.escapeHtml(contextPath) %>/js/vendor/Flip.min.js" defer></script>
<script src="<%= StoreUtil.escapeHtml(contextPath) %>/js/vendor/Sortable.min.js" defer></script>
<script src="<%= StoreUtil.escapeHtml(contextPath) %>/js/vendor/confetti.browser.min.js" defer></script>
<script src="<%= StoreUtil.escapeHtml(contextPath) %>/js/virtual-bookshelf.js" charset="UTF-8" defer></script>
