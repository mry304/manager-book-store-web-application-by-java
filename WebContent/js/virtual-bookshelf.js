(function () {
  'use strict';

  var SVG_NS = 'http://www.w3.org/2000/svg';
  var RING_CIRCUMFERENCE = 2 * Math.PI * 50; // r = 50 -> 314.159
  var MAX_CONCURRENT_BOOK_ANIM = 28;
  var DUST_MOTE_COUNT = 10;
  var MAX_RETRY_429 = 2;

  // Bảng 12 màu gáy sách ấm cổ điển hài hòa với theme gỗ/kem/hổ phách
  var SPINE_PALETTE = [
    '#244F43', // Forest Pine
    '#7A2835', // Burgundy Wine
    '#233B54', // Oxford Navy
    '#9E4B32', // Terracotta Clay
    '#996B29', // Deep Ochre
    '#563551', // Antique Plum
    '#4B5A36', // Olive Moss
    '#29565C', // Slate Teal
    '#4D352B', // Espresso Leather
    '#853B27', // Rust Sienna
    '#2F3654', // Midnight Indigo
    '#7C5338'  // Warm Cedar
  ];

  var WOOD_THEMES = ['oak', 'walnut', 'maple', 'mahogany', 'espresso'];
  var WOOD_THEME_LABELS = {
    oak: 'Gỗ Sồi',
    walnut: 'Gỗ Óc Chó',
    maple: 'Gỗ Phong',
    mahogany: 'Gỗ Gụ Đỏ',
    espresso: 'Gỗ Espresso'
  };

  var STATUS_LABELS = {
    NOT_STARTED: 'Chưa đọc',
    READING: 'Đang đọc',
    FINISHED: 'Đã đọc xong'
  };

  var appEl = document.getElementById('vbsApp');
  if (!appEl) {
    return;
  }

  var urlParams = new URLSearchParams(window.location.search);
  var contextPath = (appEl.getAttribute('data-context-path') || '').replace(/\/+$/, '');
  var storeUrl = appEl.getAttribute('data-store-url') || (contextPath + '/viewbook');
  var isMockMode = urlParams.get('mock') === '1';
  var isMockFailMode = isMockMode && urlParams.get('fail') === '1';
  var mockCountParam = parseMockCount(urlParams.get('n'));

  var gsapLib = (typeof window.gsap !== 'undefined' && window.gsap) ? window.gsap : null;
  var flipLib = (typeof window.Flip !== 'undefined' && window.Flip) ? window.Flip : null;
  var sortableLib = (typeof window.Sortable !== 'undefined' && window.Sortable) ? window.Sortable : null;
  var confettiLib = (typeof window.confetti === 'function') ? window.confetti : null;
  if (gsapLib && flipLib && typeof gsapLib.registerPlugin === 'function') {
    gsapLib.registerPlugin(flipLib);
  }

  var isFinePointer = Boolean(window.matchMedia && window.matchMedia('(hover: hover) and (pointer: fine)').matches);
  var isLiteMode = detectLiteMode(urlParams.get('fx'));
  if (isLiteMode) {
    appEl.classList.add('vbs-fx-lite');
  }
  if (gsapLib && !prefersReducedMotion()) {
    appEl.classList.add('vbs-gsap-ready');
  }

  // Tham chiếu DOM chính
  var mockBannerEl = document.getElementById('vbsMockBanner');
  var toolbarWrapEl = document.getElementById('vbsToolbarWrap');
  var shelfCountTextEl = document.getElementById('vbsShelfCountText');
  var shelfLimitNoteEl = document.getElementById('vbsShelfLimitNote');
  var addShelfBtnEl = document.getElementById('vbsAddShelfBtn');
  var createShelfPanelEl = document.getElementById('vbsCreateShelfPanel');
  var createShelfFormEl = document.getElementById('vbsCreateShelfForm');
  var newShelfNameInputEl = document.getElementById('vbsNewShelfName');
  var createThemeGroupEl = document.getElementById('vbsCreateThemeGroup');
  var createShelfSubmitEl = document.getElementById('vbsCreateShelfSubmit');
  var createShelfCancelEl = document.getElementById('vbsCreateShelfCancel');
  var createShelfErrorEl = document.getElementById('vbsCreateShelfError');

  var stageEl = document.getElementById('vbsStage');
  var statTotalEl = document.getElementById('vbsStatTotal');
  var statReadingEl = document.getElementById('vbsStatReading');
  var statFinishedEl = document.getElementById('vbsStatFinished');
  var goalCardEl = document.getElementById('vbsGoalCard');
  var goalCircleEl = document.getElementById('vbsGoalCircle');
  var goalFractionEl = document.getElementById('vbsGoalFraction');
  var goalUnitEl = document.getElementById('vbsGoalUnit');
  var goalCheckBadgeEl = document.getElementById('vbsGoalCheckBadge');
  var goalHeadingEl = document.getElementById('vbsGoalHeading');
  var goalStatusEl = document.getElementById('vbsGoalStatus');
  var goalPillEl = document.getElementById('vbsGoalPill');
  var goalActionsEl = document.getElementById('vbsGoalActions');
  var goalEditBtnEl = document.getElementById('vbsGoalEditBtn');
  var goalDeleteBtnEl = document.getElementById('vbsGoalDeleteBtn');
  var goalEditorEl = document.getElementById('vbsGoalEditor');
  var goalFormEl = document.getElementById('vbsGoalForm');
  var goalInputLabelEl = document.getElementById('vbsGoalInputLabel');
  var goalTargetInputEl = document.getElementById('vbsGoalTargetInput');
  var goalStepDownEl = document.getElementById('vbsGoalStepDown');
  var goalStepUpEl = document.getElementById('vbsGoalStepUp');
  var goalSaveBtnEl = document.getElementById('vbsGoalSaveBtn');
  var goalCancelBtnEl = document.getElementById('vbsGoalCancelBtn');
  var goalErrorEl = document.getElementById('vbsGoalError');
  var goalCelebrationBannerEl = document.getElementById('vbsGoalCelebrationBanner');
  var celebrationBannerTitleEl = document.getElementById('vbsCelebrationBannerTitle');
  var celebrationBannerSubEl = document.getElementById('vbsCelebrationBannerSub');
  var celebrationBannerCloseEl = document.getElementById('vbsCelebrationBannerClose');

  var modalEl = document.getElementById('vbsModal');
  var modalBackdropEl = document.getElementById('vbsModalBackdrop');
  var modalDialogEl = document.getElementById('vbsModalDialog');
  var modalCloseEl = document.getElementById('vbsModalClose');
  var modalCoverTiltEl = document.getElementById('vbsModalCoverTilt');
  var modalCoverStageEl = document.getElementById('vbsModalCoverStage');
  var coverGlareEl = document.getElementById('vbsCoverGlare');
  var coverShadowEl = document.getElementById('vbsCoverShadow');
  var modalBadgesEl = document.getElementById('vbsModalBadges');
  var modalTitleEl = document.getElementById('vbsModalTitle');
  var modalAuthorEl = document.getElementById('vbsModalAuthor');
  var modalProgressBoxEl = document.getElementById('vbsModalProgressBox');
  var modalPercentEl = document.getElementById('vbsModalPercent');
  var modalProgressBarEl = document.getElementById('vbsModalProgressBar');
  var modalProgressFillEl = document.getElementById('vbsModalProgressFill');
  var progressSavingNoteEl = document.getElementById('vbsProgressSavingNote');
  var progressSliderEl = document.getElementById('vbsProgressSlider');
  var progressDecBtnEl = document.getElementById('vbsProgressDecBtn');
  var progressIncBtnEl = document.getElementById('vbsProgressIncBtn');
  var progressLiveStatusEl = document.getElementById('vbsProgressLiveStatus');
  var modalMetaEl = document.getElementById('vbsModalMeta');
  var moveSelectEl = document.getElementById('vbsMoveSelect');
  var moveSubmitBtnEl = document.getElementById('vbsMoveSubmitBtn');
  var shiftLeftBtnEl = document.getElementById('vbsShiftLeftBtn');
  var shiftRightBtnEl = document.getElementById('vbsShiftRightBtn');

  var confirmModalEl = document.getElementById('vbsConfirmModal');
  var confirmBackdropEl = document.getElementById('vbsConfirmBackdrop');
  var confirmDialogEl = document.getElementById('vbsConfirmDialog');
  var confirmTitleEl = document.getElementById('vbsConfirmTitle');
  var confirmDescEl = document.getElementById('vbsConfirmDesc');
  var confirmCancelBtnEl = document.getElementById('vbsConfirmCancelBtn');
  var confirmOkBtnEl = document.getElementById('vbsConfirmOkBtn');
  var confettiCanvasEl = document.getElementById('vbsConfettiCanvas');
  var toastRegionEl = document.getElementById('vbsToastRegion');

  // Trạng thái ứng dụng & hàng đợi ghi tuần tự
  var state = {
    csrfToken: '',
    shelves: [],
    warehouse: [],
    goal: { year: new Date().getFullYear(), targetBooks: null, completedBooks: 0, reached: false },
    summary: { totalBooks: 0, finishedBooks: 0, readingBooks: 0, notStartedBooks: 0 },
    limits: {
      maxShelves: 12,
      maxShelfNameLength: 60,
      minGoalTarget: 1,
      maxGoalTarget: 200,
      allowedWoodThemes: WOOD_THEMES.slice()
    }
  };

  var displayedStats = { total: 0, reading: 0, finished: 0 };
  var sharedConfettiInstance = null;
  var confettiCleanupTimerId = null;
  var confettiWaveTimers = [];
  var celebratedFinishedBarcodes = {};
  var celebratedGoalKeys = {};
  var pendingRibbonAnim = { barcode: null, mode: null };

  // Gộp yêu cầu tiến độ (chỉ gửi giá trị mới nhất trên cùng một cuốn)
  var progressSeqCounter = 0;
  var latestProgressSeqByBarcode = {};
  var progressDebounceTimerId = null;
  var pendingDebouncedProgress = null;
  var sliderPointerDown = false;
  var isSavingGoal = false;

  var hasRenderedOnce = false;
  var isDrawerOpen = false;
  var selectedCreateTheme = 'oak';
  var mockNextShelfId = 100;
  var savingShelfIds = {};
  var savingBarcodes = {};
  var writeQueue = Promise.resolve();
  var activeSortables = [];
  var isDraggingBook = false;
  var drawerHoverTimerId = null;
  var activeDropTierEl = null;
  var currentDrawerController = null;

  var activeTriggerEl = null;
  var activePulledEl = null;
  var activeModalBarcode = null;
  var activeFlyEl = null;
  var isModalTransitioning = false;
  var closeTimerId = null;
  var tierObserver = null;
  var tiltCleanup = null;
  var lampParallaxCleanup = null;

  var pendingConfirmAction = null;
  var confirmTriggerEl = null;

  document.addEventListener('visibilitychange', function () {
    appEl.classList.toggle('is-tab-hidden', Boolean(document.hidden));
  });

  // Đóng popover chọn tông gỗ khi bấm ra ngoài
  document.addEventListener('click', function (ev) {
    var openPopovers = document.querySelectorAll('.vbs-theme-popover:not([hidden])');
    for (var i = 0; i < openPopovers.length; i++) {
      var pop = openPopovers[i];
      if (!pop.parentNode.contains(ev.target)) {
        pop.hidden = true;
      }
    }
  });

  function prefersReducedMotion() {
    return Boolean(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  }

  function detectLiteMode(fxParam) {
    if (fxParam === 'lite') return true;
    if (fxParam === 'full') return false;
    if (navigator.connection && navigator.connection.saveData) return true;
    if (typeof navigator.hardwareConcurrency === 'number' && navigator.hardwareConcurrency > 0 && navigator.hardwareConcurrency <= 4) return true;
    if (typeof navigator.deviceMemory === 'number' && navigator.deviceMemory > 0 && navigator.deviceMemory <= 4) return true;
    return false;
  }

  function parseMockCount(raw) {
    if (raw === null || raw === '') return null;
    var n = parseInt(raw, 10);
    if (isNaN(n) || n <= 0) return null;
    return Math.min(Math.max(n, 1), 500);
  }

  function canUseGsap() {
    return Boolean(gsapLib && !prefersReducedMotion());
  }

  function canUseFlip() {
    return Boolean(gsapLib && flipLib && !prefersReducedMotion());
  }

  function cloneState(src) {
    return JSON.parse(JSON.stringify(src));
  }

  function hashBarcode(barcode) {
    var str = String(barcode || '');
    var hash = 0x811c9dc5;
    for (var i = 0; i < str.length; i++) {
      hash ^= str.charCodeAt(i);
      hash = Math.imul(hash, 0x01000193);
    }
    return hash >>> 0;
  }

  function getBookVisualMetrics(barcode) {
    var h = hashBarcode(barcode);
    var height = 176 + (h % 50);
    var width = 37 + ((h >>> 8) % 15);
    var color = SPINE_PALETTE[h % SPINE_PALETTE.length];
    var shouldLean = ((h >>> 16) % 12) === 0;
    var leanMag = 3 + ((h >>> 20) % 5);
    var leanSign = ((h >>> 24) & 1) === 0 ? 1 : -1;
    var restTilt = shouldLean ? (leanMag * leanSign) : 0;
    return { height: height, width: width, color: color, restTilt: restTilt };
  }

  function sanitizeImageUrl(rawUrl) {
    if (typeof rawUrl !== 'string') return '';
    var trimmed = rawUrl.trim();
    if (!trimmed || /[\u0000-\u001F\u007F]/.test(trimmed)) return '';
    var lower = trimmed.toLowerCase();
    if (lower.indexOf('http://') === 0 || lower.indexOf('https://') === 0) return trimmed;
    if (trimmed.indexOf('//') === 0) return '';
    if (/^[a-z][a-z0-9+.-]*:/i.test(trimmed)) return '';
    return trimmed;
  }

  function cleanShelfNameInput(raw) {
    return String(raw || '').replace(/[\u0000-\u001F\u007F]+/g, '').trim();
  }

  function normalizeForDuplicateCheck(name) {
    var base = cleanShelfNameInput(name).toLowerCase();
    if (typeof base.normalize === 'function') {
      base = base.normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/đ/g, 'd');
    }
    return base;
  }

  function formatVietnamDate(isoString) {
    if (!isoString) return 'Chưa có';
    var d = new Date(isoString);
    if (isNaN(d.getTime())) return 'Chưa có';
    try {
      return new Intl.DateTimeFormat('vi-VN', {
        day: '2-digit', month: '2-digit', year: 'numeric',
        hour: '2-digit', minute: '2-digit', timeZone: 'Asia/Ho_Chi_Minh'
      }).format(d);
    } catch (_) {
      return d.toLocaleString('vi-VN');
    }
  }

  function deriveStatus(book) {
    if (book && STATUS_LABELS[book.status]) return book.status;
    var p = Number(book && book.progressPercent) || 0;
    if (p <= 0) return 'NOT_STARTED';
    if (p >= 100) return 'FINISHED';
    return 'READING';
  }

  function clampPercent(val) {
    var n = Math.round(Number(val) || 0);
    return Math.max(0, Math.min(100, n));
  }

  function createSvgElement(tag, attrs) {
    var el = document.createElementNS(SVG_NS, tag);
    if (attrs) {
      Object.keys(attrs).forEach(function (k) {
        el.setAttribute(k, String(attrs[k]));
      });
    }
    return el;
  }

  function clearWillChange(el) {
    return function () {
      if (el) el.style.willChange = '';
    };
  }

  // =========================================================================
  // Toast thông báo (aria-live="polite", góc dưới trái)
  // =========================================================================
  function showToast(message, type) {
    if (!toastRegionEl || !message) return;
    var toast = document.createElement('div');
    toast.className = 'vbs-toast vbs-toast-' + (type || 'info');

    var textSpan = document.createElement('span');
    textSpan.textContent = String(message);

    var closeBtn = document.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'vbs-toast-close';
    closeBtn.setAttribute('aria-label', 'Đóng thông báo');
    closeBtn.textContent = '×';

    toast.appendChild(textSpan);
    toast.appendChild(closeBtn);
    toastRegionEl.appendChild(toast);

    var removed = false;
    function dismiss() {
      if (removed) return;
      removed = true;
      toast.classList.add('is-leaving');
      window.setTimeout(function () {
        if (toast.parentNode) toast.parentNode.removeChild(toast);
      }, prefersReducedMotion() ? 60 : 220);
    }

    closeBtn.addEventListener('click', dismiss);
    window.setTimeout(dismiss, type === 'error' ? 4600 : 3200);
  }

  // =========================================================================
  // Hàng đợi ghi tuần tự + cập nhật lạc quan + hoàn tác + xử lý 429/404/409
  // =========================================================================
  function sleep(ms) {
    return new Promise(function (resolve) {
      window.setTimeout(resolve, ms);
    });
  }

  function postJsonApi(path, payload, attempt, prevSnapshot) {
    var tryNo = attempt || 0;
    if (isMockMode) {
      return simulateMockWrite(path, payload, prevSnapshot);
    }

    return fetch(contextPath + path, {
      method: 'POST',
      credentials: 'same-origin',
      headers: {
        'Content-Type': 'application/json; charset=UTF-8',
        'Accept': 'application/json',
        'X-CSRF-Token': state.csrfToken || ''
      },
      body: JSON.stringify(payload)
    }).then(function (res) {
      if (res.status === 429 && tryNo < MAX_RETRY_429) {
        var retryHeader = parseInt(res.headers.get('Retry-After') || '2', 10);
        var waitSec = (!isNaN(retryHeader) && retryHeader > 0) ? Math.min(retryHeader, 15) : 2;
        showToast('Bạn đang thao tác nhanh, tự động thử lại sau ' + waitSec + ' giây…', 'info');
        return sleep(waitSec * 1000).then(function () {
          return postJsonApi(path, payload, tryNo + 1, prevSnapshot);
        });
      }

      return res.json().catch(function () {
        return { error: 1, message: 'Phản hồi từ máy chủ không hợp lệ.' };
      }).then(function (body) {
        if (!res.ok) {
          var err = new Error((body && body.message) || 'Thao tác không thành công.');
          err.status = res.status;
          err.body = body;
          throw err;
        }
        return body;
      });
    });
  }

  function enqueueWrite(task) {
    writeQueue = writeQueue.then(function () {
      if (typeof task.shouldSkip === 'function' && task.shouldSkip()) {
        if (typeof task.onFinally === 'function') task.onFinally();
        return;
      }

      var prevSnapshot = cloneState(state);
      if (typeof task.markSaving === 'function') {
        task.markSaving(true);
      }
      if (typeof task.optimistic === 'function') {
        task.optimistic();
        if (!task.skipOptimisticRender) {
          renderAfterStateChange();
        }
      }

      return task.execute(prevSnapshot)
        .then(function (serverData) {
          if (typeof task.markSaving === 'function') {
            task.markSaving(false);
          }
          if (typeof task.reconcile === 'function') {
            task.reconcile(serverData, prevSnapshot);
          }
          renderAfterStateChange(Boolean(task.animateHeaderOnSuccess));
          if (task.successMessage) {
            showToast(task.successMessage, 'success');
          }
          if (typeof task.afterSuccess === 'function') {
            task.afterSuccess(serverData, prevSnapshot);
          }
        })
        .catch(function (err) {
          if (typeof task.markSaving === 'function') {
            task.markSaving(false);
          }
          // Hoàn tác hoàn toàn state về snapshot trước thao tác
          state = prevSnapshot;
          renderAfterStateChange(false);

          var status = err && err.status ? err.status : 0;
          var msg = (err && err.message) ? err.message : 'Không thể lưu thay đổi. Đã khôi phục trạng thái trước đó.';

          if (status === 403 && msg === 'Access denied') {
            window.location.href = contextPath + '/userlog';
            return;
          }

          if (typeof task.onError === 'function') {
            task.onError(err, msg, status);
          } else {
            showToast(msg, 'error');
          }

          // Với 404 hoặc 409 (có thể lệch dữ liệu giữa các tab), đồng bộ lại /api/bookshelf/init
          if (!isMockMode && (status === 404 || status === 409)) {
            refreshFromServerSilent();
          }
        })
        .finally(function () {
          if (typeof task.onFinally === 'function') {
            task.onFinally();
          }
        });
    });
    return writeQueue;
  }

  // =========================================================================
  // Tiện ích ngày giờ Việt Nam (+07:00) & đếm sách hoàn thành trong năm
  // =========================================================================
  function getNowVietnamParts() {
    var now = new Date();
    var vnMs = now.getTime() + (7 * 3600000);
    var d = new Date(vnMs);
    var pad = function (n) { return n < 10 ? ('0' + n) : String(n); };
    return {
      year: d.getUTCFullYear(),
      iso: d.getUTCFullYear() + '-' + pad(d.getUTCMonth() + 1) + '-' + pad(d.getUTCDate())
        + 'T' + pad(d.getUTCHours()) + ':' + pad(d.getUTCMinutes()) + ':' + pad(d.getUTCSeconds()) + '+07:00'
    };
  }

  function countCompletedBooksInYear(snapshotObj, year) {
    var prefix = String(year) + '-';
    var count = 0;
    function scan(list) {
      if (!Array.isArray(list)) return;
      for (var i = 0; i < list.length; i++) {
        var b = list[i];
        if (b && b.finishedAt && String(b.finishedAt).indexOf(prefix) === 0) {
          count++;
        }
      }
    }
    var shelves = snapshotObj && snapshotObj.shelves ? snapshotObj.shelves : [];
    for (var s = 0; s < shelves.length; s++) {
      scan(shelves[s].books);
    }
    scan(snapshotObj && snapshotObj.warehouse);
    return count;
  }

  function recomputeSummaryFromState() {
    var total = 0;
    var finished = 0;
    var reading = 0;
    var notStarted = 0;
    function tally(list) {
      if (!Array.isArray(list)) return;
      for (var i = 0; i < list.length; i++) {
        total++;
        var st = deriveStatus(list[i]);
        if (st === 'FINISHED') finished++;
        else if (st === 'READING') reading++;
        else notStarted++;
      }
    }
    for (var s = 0; s < state.shelves.length; s++) {
      tally(state.shelves[s].books);
    }
    tally(state.warehouse);
    state.summary = {
      totalBooks: total,
      finishedBooks: finished,
      readingBooks: reading,
      notStartedBooks: notStarted
    };
  }

  // =========================================================================
  // Mô phỏng ghi cục bộ cho chế độ ?mock=1 (kèm ?mock=1&fail=1 thử hoàn tác)
  // =========================================================================
  function simulateMockWrite(path, payload, prevSnapshot) {
    return sleep(150).then(function () {
      if (isMockFailMode) {
        var fakeErr = new Error('Lỗi mô phỏng (?mock=1&fail=1): Không thể lưu thay đổi, đang hoàn tác.');
        fakeErr.status = 500;
        throw fakeErr;
      }

      var action = payload && payload.action;
      var baseState = prevSnapshot || state;
      if (path === '/api/bookshelf/shelves') {
        if (action === 'create') {
          var cleanName = cleanShelfNameInput(payload.name);
          if (!cleanName || cleanName.length > 60) {
            var eLen = new Error('Tên kệ sách phải từ 1 đến 60 ký tự.');
            eLen.status = 400;
            throw eLen;
          }
          if (state.shelves.length >= (state.limits.maxShelves || 12)) {
            var eLim = new Error('Bạn chỉ có thể tạo tối đa 12 kệ sách.');
            eLim.status = 400;
            throw eLim;
          }
          var normNew = normalizeForDuplicateCheck(cleanName);
          for (var i = 0; i < state.shelves.length; i++) {
            if (normalizeForDuplicateCheck(state.shelves[i].name) === normNew && !state.shelves[i]._optimistic) {
              var eDup = new Error('Bạn đã có một kệ tên tương tự');
              eDup.status = 409;
              throw eDup;
            }
          }
          var newShelf = {
            id: mockNextShelfId++,
            name: cleanName,
            sortOrder: state.shelves.length,
            woodTheme: payload.woodTheme || 'oak',
            books: []
          };
          return { shelf: newShelf };
        }

        if (action === 'rename') {
          var renameName = cleanShelfNameInput(payload.name);
          var normRename = normalizeForDuplicateCheck(renameName);
          var targetShelf = null;
          for (var r = 0; r < state.shelves.length; r++) {
            if (state.shelves[r].id === payload.shelfId) {
              targetShelf = state.shelves[r];
            } else if (normalizeForDuplicateCheck(state.shelves[r].name) === normRename) {
              var eDup2 = new Error('Bạn đã có một kệ tên tương tự');
              eDup2.status = 409;
              throw eDup2;
            }
          }
          if (!targetShelf) {
            var e404 = new Error('Không tìm thấy kệ sách.');
            e404.status = 404;
            throw e404;
          }
          return {
            shelf: {
              id: targetShelf.id,
              name: renameName,
              sortOrder: targetShelf.sortOrder,
              woodTheme: targetShelf.woodTheme
            }
          };
        }

        if (action === 'set_theme') {
          var thShelf = findShelfById(payload.shelfId);
          if (!thShelf) {
            var eTh404 = new Error('Không tìm thấy kệ sách.');
            eTh404.status = 404;
            throw eTh404;
          }
          return {
            shelf: {
              id: thShelf.id,
              name: thShelf.name,
              sortOrder: thShelf.sortOrder,
              woodTheme: payload.woodTheme
            }
          };
        }

        if (action === 'reorder') {
          var meta = [];
          for (var k = 0; k < payload.shelfIds.length; k++) {
            var sObj = findShelfById(payload.shelfIds[k]);
            if (sObj) {
              meta.push({ id: sObj.id, name: sObj.name, sortOrder: k, woodTheme: sObj.woodTheme });
            }
          }
          return { shelves: meta };
        }

        if (action === 'delete') {
          return {
            deleted: true,
            shelfId: payload.shelfId,
            warehouse: cloneState(state.warehouse)
          };
        }
      }

      if (path === '/api/bookshelf/items') {
        if (action === 'move') {
          var found = findBookLocation(payload.barcode);
          if (!found) {
            var eBook = new Error('Không tìm thấy sách trong tủ sách của bạn.');
            eBook.status = 404;
            throw eBook;
          }
          return { item: cloneState(found.book) };
        }
        if (action === 'reorder') {
          var containerList = payload.shelfId === null
            ? state.warehouse
            : (findShelfById(payload.shelfId) ? findShelfById(payload.shelfId).books : []);
          return { shelfId: payload.shelfId, items: cloneState(containerList) };
        }
      }

      if (path === '/api/bookshelf/progress' && action === 'update') {
        var rawPct = Number(payload.percent);
        if (!Number.isInteger(rawPct) || rawPct < 0 || rawPct > 100) {
          var ePct = new Error('Tiến độ đọc (percent) phải là số nguyên từ 0 đến 100.');
          ePct.status = 400;
          throw ePct;
        }
        var simState = cloneState(baseState);
        var lockedBook = null;
        for (var ps = 0; ps < simState.shelves.length && !lockedBook; ps++) {
          var sb = simState.shelves[ps].books || [];
          for (var pi = 0; pi < sb.length; pi++) {
            if (sb[pi].barcode === payload.barcode) { lockedBook = sb[pi]; break; }
          }
        }
        if (!lockedBook) {
          for (var pw = 0; pw < simState.warehouse.length; pw++) {
            if (simState.warehouse[pw].barcode === payload.barcode) { lockedBook = simState.warehouse[pw]; break; }
          }
        }
        if (!lockedBook) {
          var eProg404 = new Error('Không tìm thấy sách trong tủ sách của bạn.');
          eProg404.status = 404;
          throw eProg404;
        }

        var vnNow = getNowVietnamParts();
        var goalYear = (simState.goal && simState.goal.year) ? simState.goal.year : vnNow.year;
        var completedBefore = countCompletedBooksInYear(simState, goalYear);
        var prevPct = clampPercent(lockedBook.progressPercent);

        var nextStartedAt = lockedBook.startedAt || null;
        if (rawPct > 0 && !nextStartedAt) {
          nextStartedAt = vnNow.iso;
        }

        var nextFinishedAt = null;
        var justFinished = false;
        if (rawPct === 100) {
          if (prevPct < 100) {
            nextFinishedAt = vnNow.iso;
            justFinished = true;
          } else {
            nextFinishedAt = lockedBook.finishedAt || vnNow.iso;
          }
        } else {
          nextFinishedAt = null;
        }

        lockedBook.progressPercent = rawPct;
        lockedBook.status = rawPct === 0 ? 'NOT_STARTED' : (rawPct === 100 ? 'FINISHED' : 'READING');
        lockedBook.startedAt = nextStartedAt;
        lockedBook.finishedAt = nextFinishedAt;

        var completedAfter = countCompletedBooksInYear(simState, goalYear);
        var targetBooks = (simState.goal && simState.goal.targetBooks) ? Number(simState.goal.targetBooks) : null;
        var reachedNow = Boolean(targetBooks && targetBooks > 0 && completedAfter >= targetBooks);
        var goalReached = Boolean(
          targetBooks && targetBooks > 0
          && completedBefore < targetBooks
          && completedAfter >= targetBooks
        );

        return {
          item: cloneState(lockedBook),
          justFinished: justFinished,
          goal: {
            year: goalYear,
            targetBooks: targetBooks,
            completedBooks: completedAfter,
            reached: reachedNow
          },
          goalReached: goalReached
        };
      }

      if (path === '/api/bookshelf/goals') {
        var minGoal = (baseState.limits && baseState.limits.minGoalTarget) || 1;
        var maxGoal = (baseState.limits && baseState.limits.maxGoalTarget) || 200;
        var gYear = (baseState.goal && baseState.goal.year) ? baseState.goal.year : getNowVietnamParts().year;
        var completedInYear = countCompletedBooksInYear(baseState, gYear);

        if (action === 'set') {
          var rawTarget = Number(payload.targetBooks);
          if (!Number.isInteger(rawTarget) || rawTarget < minGoal || rawTarget > maxGoal) {
            var eGoal = new Error('Mục tiêu đọc phải là số nguyên từ ' + minGoal + ' đến ' + maxGoal + ' cuốn.');
            eGoal.status = 400;
            throw eGoal;
          }
          return {
            goal: {
              year: gYear,
              targetBooks: rawTarget,
              completedBooks: completedInYear,
              reached: completedInYear >= rawTarget
            }
          };
        }

        if (action === 'delete') {
          if (!baseState.goal || !baseState.goal.targetBooks) {
            var eNoGoal = new Error('Bạn chưa thiết lập mục tiêu đọc cho năm hiện tại.');
            eNoGoal.status = 404;
            throw eNoGoal;
          }
          return {
            deleted: true,
            goal: {
              year: gYear,
              targetBooks: null,
              completedBooks: completedInYear,
              reached: false
            }
          };
        }
      }

      return {};
    });
  }

  // =========================================================================
  // Tiện ích tìm kiếm & cập nhật trên state cục bộ
  // =========================================================================
  function findShelfById(shelfId) {
    for (var i = 0; i < state.shelves.length; i++) {
      if (state.shelves[i].id === shelfId) return state.shelves[i];
    }
    return null;
  }

  function findBookLocation(barcode) {
    for (var s = 0; s < state.shelves.length; s++) {
      var books = state.shelves[s].books || [];
      for (var i = 0; i < books.length; i++) {
        if (books[i].barcode === barcode) {
          return { book: books[i], shelf: state.shelves[s], shelfId: state.shelves[s].id, list: books, index: i };
        }
      }
    }
    for (var w = 0; w < state.warehouse.length; w++) {
      if (state.warehouse[w].barcode === barcode) {
        return { book: state.warehouse[w], shelf: null, shelfId: null, list: state.warehouse, index: w };
      }
    }
    return null;
  }

  function reindexPositions(list, shelfId) {
    for (var i = 0; i < list.length; i++) {
      list[i].shelfId = shelfId;
      list[i].position = i;
    }
  }

  function applyLocalMoveBook(barcode, targetShelfId, targetPosition) {
    var loc = findBookLocation(barcode);
    if (!loc) return null;
    var destList = targetShelfId === null
      ? state.warehouse
      : (findShelfById(targetShelfId) ? findShelfById(targetShelfId).books : null);
    if (!destList) return null;

    var movedBook = loc.list.splice(loc.index, 1)[0];
    reindexPositions(loc.list, loc.shelfId);

    var insertIdx = (targetPosition === null || targetPosition === undefined)
      ? destList.length
      : Math.max(0, Math.min(targetPosition, destList.length));
    destList.splice(insertIdx, 0, movedBook);
    reindexPositions(destList, targetShelfId);
    return movedBook;
  }

  function applyLocalReorderContainer(shelfId, orderedBarcodes) {
    var list = shelfId === null
      ? state.warehouse
      : (findShelfById(shelfId) ? findShelfById(shelfId).books : null);
    if (!list) return;
    var byCode = {};
    for (var i = 0; i < list.length; i++) {
      byCode[list[i].barcode] = list[i];
    }
    var next = [];
    for (var j = 0; j < orderedBarcodes.length; j++) {
      if (byCode[orderedBarcodes[j]]) {
        next.push(byCode[orderedBarcodes[j]]);
      }
    }
    if (next.length === list.length) {
      list.length = 0;
      for (var k = 0; k < next.length; k++) {
        next[k].shelfId = shelfId;
        next[k].position = k;
        list.push(next[k]);
      }
    }
  }

  // =========================================================================
  // Toolbar & Form tạo kệ ngay trong trang
  // =========================================================================
  function initCreateShelfForm() {
    if (!createThemeGroupEl) return;
    createThemeGroupEl.textContent = '';

    for (var i = 0; i < WOOD_THEMES.length; i++) {
      (function (themeKey) {
        var btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'vbs-swatch-btn' + (themeKey === selectedCreateTheme ? ' is-selected' : '');
        btn.setAttribute('role', 'radio');
        btn.setAttribute('aria-checked', themeKey === selectedCreateTheme ? 'true' : 'false');
        btn.dataset.theme = themeKey;

        var dot = document.createElement('span');
        dot.className = 'vbs-swatch-dot';
        dot.setAttribute('data-theme', themeKey);
        dot.setAttribute('aria-hidden', 'true');

        var label = document.createElement('span');
        label.textContent = WOOD_THEME_LABELS[themeKey] || themeKey;

        btn.appendChild(dot);
        btn.appendChild(label);
        btn.addEventListener('click', function () {
          selectedCreateTheme = themeKey;
          var siblings = createThemeGroupEl.querySelectorAll('.vbs-swatch-btn');
          for (var j = 0; j < siblings.length; j++) {
            var active = siblings[j].dataset.theme === themeKey;
            siblings[j].classList.toggle('is-selected', active);
            siblings[j].setAttribute('aria-checked', active ? 'true' : 'false');
          }
        });
        createThemeGroupEl.appendChild(btn);
      })(WOOD_THEMES[i]);
    }

    if (addShelfBtnEl) {
      addShelfBtnEl.addEventListener('click', function () {
        toggleCreateShelfPanel(createShelfPanelEl.hidden);
      });
    }
    if (createShelfCancelEl) {
      createShelfCancelEl.addEventListener('click', function () {
        toggleCreateShelfPanel(false);
        if (addShelfBtnEl) addShelfBtnEl.focus();
      });
    }
    if (createShelfFormEl) {
      createShelfFormEl.addEventListener('submit', function (ev) {
        ev.preventDefault();
        submitCreateShelf();
      });
    }
  }

  function toggleCreateShelfPanel(show) {
    if (!createShelfPanelEl || !addShelfBtnEl) return;
    var maxShelves = (state.limits && state.limits.maxShelves) || 12;
    if (show && state.shelves.length >= maxShelves) {
      showToast('Bạn đã đạt tối đa ' + maxShelves + ' kệ sách.', 'error');
      return;
    }
    createShelfPanelEl.hidden = !show;
    addShelfBtnEl.setAttribute('aria-expanded', show ? 'true' : 'false');
    if (createShelfErrorEl) {
      createShelfErrorEl.hidden = true;
      createShelfErrorEl.textContent = '';
    }
    if (show && newShelfNameInputEl) {
      newShelfNameInputEl.focus();
    }
  }

  function showCreateFormError(msg) {
    if (!createShelfErrorEl) return;
    createShelfErrorEl.textContent = msg;
    createShelfErrorEl.hidden = false;
  }

  function submitCreateShelf() {
    var cleanName = cleanShelfNameInput(newShelfNameInputEl ? newShelfNameInputEl.value : '');
    var maxLen = (state.limits && state.limits.maxShelfNameLength) || 60;
    if (cleanName.length < 1 || cleanName.length > maxLen) {
      showCreateFormError('Tên kệ sách phải có từ 1 đến ' + maxLen + ' ký tự.');
      if (newShelfNameInputEl) newShelfNameInputEl.focus();
      return;
    }

    if (createShelfErrorEl) {
      createShelfErrorEl.hidden = true;
      createShelfErrorEl.textContent = '';
    }
    if (createShelfSubmitEl) createShelfSubmitEl.disabled = true;

    var chosenTheme = selectedCreateTheme;
    var tempId = -Date.now();

    enqueueWrite({
      markSaving: function (saving) {
        if (saving) savingShelfIds[tempId] = true;
        else delete savingShelfIds[tempId];
      },
      optimistic: function () {
        state.shelves.push({
          id: tempId,
          name: cleanName,
          sortOrder: state.shelves.length,
          woodTheme: chosenTheme,
          books: [],
          _optimistic: true
        });
      },
      execute: function () {
        return postJsonApi('/api/bookshelf/shelves', {
          action: 'create',
          name: cleanName,
          woodTheme: chosenTheme
        });
      },
      reconcile: function (res) {
        var created = res && res.shelf ? res.shelf : null;
        if (!created) return;
        for (var i = 0; i < state.shelves.length; i++) {
          if (state.shelves[i].id === tempId) {
            state.shelves[i] = {
              id: created.id,
              name: created.name,
              sortOrder: created.sortOrder,
              woodTheme: created.woodTheme,
              books: Array.isArray(created.books) ? created.books : []
            };
            break;
          }
        }
      },
      afterSuccess: function () {
        if (newShelfNameInputEl) newShelfNameInputEl.value = '';
        toggleCreateShelfPanel(false);
      },
      onError: function (err, msg) {
        showCreateFormError(msg);
        showToast(msg, 'error');
      },
      onFinally: function () {
        if (createShelfSubmitEl) createShelfSubmitEl.disabled = false;
      },
      successMessage: 'Đã tạo kệ "' + cleanName + '".'
    });
  }

  function updateToolbarUI() {
    if (!toolbarWrapEl) return;
    var totalBooks = Number(state.summary && state.summary.totalBooks) || 0;
    var showToolbar = totalBooks > 0 || state.shelves.length > 0 || state.warehouse.length > 0;
    toolbarWrapEl.hidden = !showToolbar;
    if (!showToolbar) return;

    var maxShelves = (state.limits && state.limits.maxShelves) || 12;
    var currentCount = state.shelves.length;
    var atLimit = currentCount >= maxShelves;

    if (shelfCountTextEl) {
      shelfCountTextEl.textContent = currentCount + ' / ' + maxShelves + ' kệ';
    }
    if (addShelfBtnEl) {
      addShelfBtnEl.disabled = atLimit;
    }
    if (shelfLimitNoteEl) {
      shelfLimitNoteEl.hidden = !atLimit;
      shelfLimitNoteEl.textContent = 'Đã đạt tối đa ' + maxShelves + ' kệ sách';
    }
    if (atLimit && createShelfPanelEl && !createShelfPanelEl.hidden) {
      toggleCreateShelfPanel(false);
    }
  }

  // =========================================================================
  // Hộp xác nhận trong trang dùng chung (xóa kệ / gỡ mục tiêu, không dùng confirm())
  // =========================================================================
  function openConfirmModal(opts) {
    if (!confirmModalEl || !opts) return;
    confirmTriggerEl = opts.triggerEl || null;
    confirmTitleEl.textContent = opts.title || 'Xác nhận thao tác?';
    confirmDescEl.textContent = opts.desc || '';
    confirmOkBtnEl.textContent = opts.okLabel || 'Xác nhận';
    pendingConfirmAction = typeof opts.onConfirm === 'function' ? opts.onConfirm : null;

    confirmModalEl.hidden = false;
    confirmOkBtnEl.disabled = false;
    confirmOkBtnEl.focus();
  }

  function openConfirmDeleteModal(shelf, triggerEl) {
    var bookCount = Array.isArray(shelf.books) ? shelf.books.length : 0;
    openConfirmModal({
      title: 'Xóa kệ "' + shelf.name + '"?',
      desc: bookCount > 0
        ? ('Kệ này đang có ' + bookCount + ' cuốn sách. Khi xóa kệ, toàn bộ sách sẽ được chuyển gọn về ngăn kéo kho và giữ nguyên tiến độ đọc.')
        : 'Kệ rỗng này sẽ được gỡ khỏi tủ sách của bạn.',
      okLabel: 'Xóa kệ',
      triggerEl: triggerEl,
      onConfirm: function () { executeDeleteShelf(shelf); }
    });
  }

  function openConfirmDeleteGoalModal(triggerEl) {
    var year = (state.goal && state.goal.year) ? state.goal.year : getNowVietnamParts().year;
    openConfirmModal({
      title: 'Gỡ mục tiêu đọc năm ' + year + '?',
      desc: 'Mục tiêu số cuốn của năm ' + year + ' sẽ được gỡ bỏ. Tiến độ đọc của từng cuốn sách vẫn được giữ nguyên.',
      okLabel: 'Gỡ mục tiêu',
      triggerEl: triggerEl,
      onConfirm: function () { submitDeleteGoal(); }
    });
  }

  function closeConfirmDeleteModal() {
    if (!confirmModalEl || confirmModalEl.hidden) return;
    confirmModalEl.hidden = true;
    pendingConfirmAction = null;
    if (confirmTriggerEl && typeof confirmTriggerEl.focus === 'function') {
      confirmTriggerEl.focus();
    }
    confirmTriggerEl = null;
  }

  if (confirmCancelBtnEl) confirmCancelBtnEl.addEventListener('click', closeConfirmDeleteModal);
  if (confirmBackdropEl) confirmBackdropEl.addEventListener('click', closeConfirmDeleteModal);
  if (confirmOkBtnEl) {
    confirmOkBtnEl.addEventListener('click', function () {
      var fn = pendingConfirmAction;
      closeConfirmDeleteModal();
      if (typeof fn === 'function') fn();
    });
  }

  function animateBooksFlyingToDrawer(shelfId) {
    if (!canUseGsap()) return;
    var tierEl = stageEl.querySelector('.vbs-shelf-tier[data-shelf-id="' + shelfId + '"]');
    var drawerToggle = stageEl.querySelector('.vbs-drawer-toggle');
    if (!tierEl || !drawerToggle) return;

    var spines = Array.prototype.slice.call(tierEl.querySelectorAll('.vbs-spine')).slice(0, 10);
    if (spines.length === 0) return;

    var targetRect = drawerToggle.getBoundingClientRect();
    var targetX = targetRect.left + targetRect.width * 0.5;
    var targetY = targetRect.top + targetRect.height * 0.5;

    for (var i = 0; i < spines.length; i++) {
      var rect = spines[i].getBoundingClientRect();
      var ghost = document.createElement('div');
      ghost.style.position = 'fixed';
      ghost.style.left = rect.left + 'px';
      ghost.style.top = rect.top + 'px';
      ghost.style.width = rect.width + 'px';
      ghost.style.height = rect.height + 'px';
      ghost.style.borderRadius = '4px';
      ghost.style.background = spines[i].style.getPropertyValue('--spine-bg') || '#7A2835';
      ghost.style.zIndex = '1062';
      ghost.style.pointerEvents = 'none';
      ghost.style.boxShadow = '0 10px 20px rgba(20,10,4,0.4)';
      document.body.appendChild(ghost);

      (function (el, idx, r) {
        gsapLib.to(el, {
          x: targetX - (r.left + r.width / 2),
          y: targetY - (r.top + r.height / 2),
          scale: 0.25,
          rotation: (idx % 2 === 0 ? 18 : -18),
          opacity: 0,
          duration: 0.44,
          delay: idx * 0.025,
          ease: 'power2.in',
          onComplete: function () {
            if (el.parentNode) el.parentNode.removeChild(el);
          }
        });
      })(ghost, i, rect);
    }
  }

  function executeDeleteShelf(shelf) {
    var shelfId = shelf.id;
    var shelfName = shelf.name;
    animateBooksFlyingToDrawer(shelfId);

    enqueueWrite({
      markSaving: function (saving) {
        if (saving) savingShelfIds[shelfId] = true;
        else delete savingShelfIds[shelfId];
      },
      optimistic: function () {
        var removedIdx = -1;
        for (var i = 0; i < state.shelves.length; i++) {
          if (state.shelves[i].id === shelfId) {
            removedIdx = i;
            break;
          }
        }
        if (removedIdx !== -1) {
          var removedShelf = state.shelves.splice(removedIdx, 1)[0];
          var movedBooks = Array.isArray(removedShelf.books) ? removedShelf.books : [];
          for (var j = 0; j < movedBooks.length; j++) {
            movedBooks[j].shelfId = null;
            state.warehouse.push(movedBooks[j]);
          }
          reindexPositions(state.warehouse, null);
          for (var k = 0; k < state.shelves.length; k++) {
            state.shelves[k].sortOrder = k;
          }
        }
      },
      execute: function () {
        return postJsonApi('/api/bookshelf/shelves', {
          action: 'delete',
          shelfId: shelfId
        });
      },
      reconcile: function (res) {
        if (res && Array.isArray(res.warehouse)) {
          state.warehouse = res.warehouse;
        }
      },
      afterSuccess: function () {
        if (currentDrawerController && typeof currentDrawerController.bounceBadge === 'function') {
          currentDrawerController.bounceBadge();
        }
      },
      successMessage: 'Đã xóa kệ "' + shelfName + '" và chuyển sách về kho.'
    });
  }

  // =========================================================================
  // Đổi tên, đổi tông gỗ & sắp xếp kệ (lên/xuống)
  // =========================================================================
  function submitRenameShelf(shelfId, newName) {
    var cleanName = cleanShelfNameInput(newName);
    var maxLen = (state.limits && state.limits.maxShelfNameLength) || 60;
    if (cleanName.length < 1 || cleanName.length > maxLen) {
      showToast('Tên kệ sách phải có từ 1 đến ' + maxLen + ' ký tự.', 'error');
      renderAfterStateChange();
      return;
    }
    var current = findShelfById(shelfId);
    if (!current || current.name === cleanName) {
      renderAfterStateChange();
      return;
    }

    enqueueWrite({
      markSaving: function (saving) {
        if (saving) savingShelfIds[shelfId] = true;
        else delete savingShelfIds[shelfId];
      },
      optimistic: function () {
        var s = findShelfById(shelfId);
        if (s) s.name = cleanName;
      },
      execute: function () {
        return postJsonApi('/api/bookshelf/shelves', {
          action: 'rename',
          shelfId: shelfId,
          name: cleanName
        });
      },
      reconcile: function (res) {
        if (res && res.shelf) {
          var s = findShelfById(shelfId);
          if (s) s.name = res.shelf.name;
        }
      },
      successMessage: 'Đã đổi tên kệ thành "' + cleanName + '".'
    });
  }

  function submitSetShelfTheme(shelfId, woodTheme) {
    var current = findShelfById(shelfId);
    if (!current || current.woodTheme === woodTheme) return;

    // Hiệu ứng chuyển mờ giữa 2 tông gỗ
    var tierEl = stageEl.querySelector('.vbs-shelf-tier[data-shelf-id="' + shelfId + '"]');
    if (tierEl && !prefersReducedMotion()) {
      tierEl.classList.remove('is-theme-switching');
      void tierEl.offsetWidth;
      tierEl.classList.add('is-theme-switching');
    }

    enqueueWrite({
      markSaving: function (saving) {
        if (saving) savingShelfIds[shelfId] = true;
        else delete savingShelfIds[shelfId];
      },
      optimistic: function () {
        var s = findShelfById(shelfId);
        if (s) s.woodTheme = woodTheme;
      },
      execute: function () {
        return postJsonApi('/api/bookshelf/shelves', {
          action: 'set_theme',
          shelfId: shelfId,
          woodTheme: woodTheme
        });
      },
      reconcile: function (res) {
        if (res && res.shelf) {
          var s = findShelfById(shelfId);
          if (s) s.woodTheme = res.shelf.woodTheme;
        }
      },
      successMessage: 'Đã đổi tông gỗ sang ' + (WOOD_THEME_LABELS[woodTheme] || woodTheme) + '.'
    });
  }

  function submitShiftShelfOrder(shelfId, delta) {
    var idx = -1;
    for (var i = 0; i < state.shelves.length; i++) {
      if (state.shelves[i].id === shelfId) {
        idx = i;
        break;
      }
    }
    var targetIdx = idx + delta;
    if (idx === -1 || targetIdx < 0 || targetIdx >= state.shelves.length) return;

    var nextIds = [];
    enqueueWrite({
      markSaving: function (saving) {
        if (saving) savingShelfIds[shelfId] = true;
        else delete savingShelfIds[shelfId];
      },
      optimistic: function () {
        var moved = state.shelves.splice(idx, 1)[0];
        state.shelves.splice(targetIdx, 0, moved);
        nextIds = [];
        for (var k = 0; k < state.shelves.length; k++) {
          state.shelves[k].sortOrder = k;
          nextIds.push(state.shelves[k].id);
        }
      },
      execute: function () {
        return postJsonApi('/api/bookshelf/shelves', {
          action: 'reorder',
          shelfIds: nextIds
        });
      },
      reconcile: function (res) {
        if (res && Array.isArray(res.shelves)) {
          var byId = {};
          for (var j = 0; j < state.shelves.length; j++) {
            byId[state.shelves[j].id] = state.shelves[j];
          }
          var ordered = [];
          for (var m = 0; m < res.shelves.length; m++) {
            var meta = res.shelves[m];
            var existing = byId[meta.id];
            if (existing) {
              existing.sortOrder = meta.sortOrder;
              ordered.push(existing);
            }
          }
          if (ordered.length === state.shelves.length) {
            state.shelves = ordered;
          }
        }
      },
      successMessage: 'Đã cập nhật thứ tự kệ sách.'
    });
  }

  // =========================================================================
  // Di chuyển & sắp xếp sách (dùng chung cho kéo-thả SortableJS và nút trong modal)
  // =========================================================================
  function submitMoveBook(barcode, targetShelfId, targetPosition, afterDone) {
    enqueueWrite({
      markSaving: function (saving) {
        if (saving) savingBarcodes[barcode] = true;
        else delete savingBarcodes[barcode];
      },
      optimistic: function () {
        applyLocalMoveBook(barcode, targetShelfId, targetPosition);
      },
      execute: function () {
        var body = { action: 'move', barcode: barcode, targetShelfId: targetShelfId };
        if (targetPosition !== null && targetPosition !== undefined) {
          body.targetPosition = targetPosition;
        }
        return postJsonApi('/api/bookshelf/items', body);
      },
      reconcile: function (res) {
        if (res && res.item) {
          var loc = findBookLocation(barcode);
          if (loc) {
            loc.book.shelfId = res.item.shelfId;
            loc.book.position = res.item.position;
          }
        }
      },
      afterSuccess: function () {
        playDropBounce(barcode);
        if (typeof afterDone === 'function') afterDone();
      },
      successMessage: targetShelfId === null
        ? 'Đã chuyển sách về kho.'
        : 'Đã chuyển sách sang kệ "' + (findShelfById(targetShelfId) ? findShelfById(targetShelfId).name : '') + '".'
    });
  }

  function submitReorderBooksInContainer(shelfId, orderedBarcodes, focusBarcode, afterDone) {
    enqueueWrite({
      markSaving: function (saving) {
        if (focusBarcode) {
          if (saving) savingBarcodes[focusBarcode] = true;
          else delete savingBarcodes[focusBarcode];
        }
      },
      optimistic: function () {
        applyLocalReorderContainer(shelfId, orderedBarcodes);
      },
      execute: function () {
        return postJsonApi('/api/bookshelf/items', {
          action: 'reorder',
          shelfId: shelfId,
          barcodes: orderedBarcodes
        });
      },
      reconcile: function (res) {
        if (res && Array.isArray(res.items)) {
          if (shelfId === null) {
            state.warehouse = res.items;
          } else {
            var shelf = findShelfById(shelfId);
            if (shelf) shelf.books = res.items;
          }
        }
      },
      afterSuccess: function () {
        if (focusBarcode) playDropBounce(focusBarcode);
        if (typeof afterDone === 'function') afterDone();
      },
      successMessage: 'Đã cập nhật vị trí sách.'
    });
  }

  function playDropBounce(barcode) {
    if (!canUseGsap() || !barcode) return;
    var el = stageEl.querySelector('[data-barcode="' + cssEscapeAttr(barcode) + '"]');
    if (!el) return;
    var restTilt = parseFloat(el.dataset.restTilt || '0') || 0;
    el.style.willChange = 'transform';
    gsapLib.fromTo(
      el,
      { y: -10, scale: 1.05, rotation: restTilt },
      { y: 0, scale: 1, rotation: restTilt, duration: 0.3, ease: 'back.out(2.2)', onComplete: clearWillChange(el) }
    );
  }

  function cssEscapeAttr(val) {
    return String(val || '').replace(/\\/g, '\\\\').replace(/"/g, '\\"');
  }

  // =========================================================================
  // Quản lý Confetti dùng chung + Chống ăn mừng lặp + Fallback ánh sáng vàng
  // =========================================================================
  var CONFETTI_COLORS = ['#F6C95E', '#E4B566', '#C58940', '#FFF6DC', '#D97736', '#B97822'];

  function getCelebrationStorageKey(kind) {
    var yr = (state.goal && state.goal.year) ? state.goal.year : getNowVietnamParts().year;
    return 'vbs:4b:' + kind + ':' + yr + ':' + (isMockMode ? 'mock' : 'live');
  }

  function loadCelebrationMap(kind) {
    var map = {};
    try {
      var raw = window.sessionStorage ? window.sessionStorage.getItem(getCelebrationStorageKey(kind)) : null;
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') {
          for (var k in parsed) {
            if (Object.prototype.hasOwnProperty.call(parsed, k) && parsed[k]) {
              map[k] = true;
            }
          }
        }
      }
    } catch (_) {
      // sessionStorage có thể bị khóa ở chế độ ẩn danh
    }
    return map;
  }

  function persistCelebrationMap(kind, map) {
    try {
      if (window.sessionStorage) {
        window.sessionStorage.setItem(getCelebrationStorageKey(kind), JSON.stringify(map));
      }
    } catch (_) {
      // bỏ qua nếu trình duyệt chặn storage
    }
  }

  function seedCelebrationMemoryFromState() {
    var savedBooks = loadCelebrationMap('books');
    var savedGoals = loadCelebrationMap('goals');

    function seedList(list) {
      if (!Array.isArray(list)) return;
      for (var i = 0; i < list.length; i++) {
        var b = list[i];
        if (b && b.barcode && clampPercent(b.progressPercent) === 100) {
          savedBooks[b.barcode] = true;
        }
      }
    }
    for (var s = 0; s < state.shelves.length; s++) {
      seedList(state.shelves[s].books);
    }
    seedList(state.warehouse);

    if (state.goal && state.goal.targetBooks && Number(state.goal.targetBooks) > 0) {
      var reached = Boolean(state.goal.reached)
        || (Number(state.goal.completedBooks) >= Number(state.goal.targetBooks));
      if (reached) {
        savedGoals[state.goal.year + ':' + state.goal.targetBooks] = true;
      }
    }

    celebratedFinishedBarcodes = savedBooks;
    celebratedGoalKeys = savedGoals;
    persistCelebrationMap('books', celebratedFinishedBarcodes);
    persistCelebrationMap('goals', celebratedGoalKeys);
  }

  function getSharedConfetti() {
    if (!confettiLib || !confettiCanvasEl || prefersReducedMotion()) return null;
    if (!sharedConfettiInstance) {
      try {
        sharedConfettiInstance = confettiLib.create(confettiCanvasEl, {
          resize: true,
          useWorker: false
        });
      } catch (_) {
        sharedConfettiInstance = null;
      }
    }
    return sharedConfettiInstance;
  }

  function cleanupConfettiCanvas() {
    for (var i = 0; i < confettiWaveTimers.length; i++) {
      window.clearTimeout(confettiWaveTimers[i]);
    }
    confettiWaveTimers = [];
    if (confettiCleanupTimerId !== null) {
      window.clearTimeout(confettiCleanupTimerId);
      confettiCleanupTimerId = null;
    }
    if (sharedConfettiInstance && typeof sharedConfettiInstance.reset === 'function') {
      try { sharedConfettiInstance.reset(); } catch (_) { /* ignore */ }
    }
    if (confettiCanvasEl) {
      confettiCanvasEl.classList.remove('is-active');
      var ctx = confettiCanvasEl.getContext ? confettiCanvasEl.getContext('2d') : null;
      if (ctx) {
        ctx.clearRect(0, 0, confettiCanvasEl.width, confettiCanvasEl.height);
      }
    }
  }

  function scheduleConfettiCleanup(delayMs) {
    if (confettiCleanupTimerId !== null) {
      window.clearTimeout(confettiCleanupTimerId);
    }
    confettiCleanupTimerId = window.setTimeout(cleanupConfettiCanvas, delayMs);
  }

  function triggerGoldGlow(el) {
    if (!el) return;
    el.classList.remove('is-gold-celebrating');
    void el.offsetWidth;
    el.classList.add('is-gold-celebrating');
    window.setTimeout(function () {
      el.classList.remove('is-gold-celebrating');
    }, 950);
  }

  function getModalCoverNormalizedOrigin() {
    var target = (modalCoverStageEl && !modalEl.hidden) ? modalCoverStageEl : null;
    if (!target || window.innerWidth <= 0 || window.innerHeight <= 0) {
      return { x: 0.5, y: 0.45 };
    }
    var rect = target.getBoundingClientRect();
    if (!rect || rect.width <= 0 || rect.height <= 0) {
      return { x: 0.5, y: 0.45 };
    }
    return {
      x: Math.max(0.08, Math.min(0.92, (rect.left + rect.width / 2) / window.innerWidth)),
      y: Math.max(0.12, Math.min(0.85, (rect.top + rect.height * 0.42) / window.innerHeight))
    };
  }

  function fireJustFinishedCelebration(book) {
    var titleText = (book && book.name) ? book.name : 'cuốn sách này';
    showToast('Bạn vừa đọc xong «' + titleText + '»!', 'celebrate');

    var fire = getSharedConfetti();
    if (!fire) {
      triggerGoldGlow(modalCoverTiltEl);
      return;
    }

    var origin = getModalCoverNormalizedOrigin();
    confettiCanvasEl.classList.add('is-active');
    fire({
      particleCount: isLiteMode ? 32 : 56,
      spread: 72,
      startVelocity: 34,
      ticks: 165,
      gravity: 0.92,
      scalar: 0.95,
      origin: origin,
      colors: CONFETTI_COLORS,
      disableForReducedMotion: true
    });

    if (!isLiteMode) {
      confettiWaveTimers.push(window.setTimeout(function () {
        var f2 = getSharedConfetti();
        if (!f2) return;
        f2({
          particleCount: 34,
          spread: 98,
          startVelocity: 26,
          ticks: 150,
          gravity: 0.88,
          scalar: 0.88,
          origin: origin,
          colors: CONFETTI_COLORS,
          disableForReducedMotion: true
        });
      }, 240));
    }
    scheduleConfettiCleanup(2800);
  }

  function showGoalCelebrationBanner(year, targetBooks) {
    if (!goalCelebrationBannerEl) return;
    if (celebrationBannerTitleEl) {
      celebrationBannerTitleEl.textContent = 'Hoàn thành thử thách đọc ' + year;
    }
    if (celebrationBannerSubEl) {
      celebrationBannerSubEl.textContent = 'Chúc mừng bạn đã chinh phục mục tiêu ' + targetBooks + ' cuốn sách trong năm ' + year + '!';
    }
    goalCelebrationBannerEl.hidden = false;
  }

  function fireGoalReachedCelebration(goal) {
    var yr = (goal && goal.year) ? goal.year : getNowVietnamParts().year;
    var target = (goal && goal.targetBooks) ? goal.targetBooks : 0;
    showGoalCelebrationBanner(yr, target);
    triggerGoldGlow(goalCardEl);

    var fire = getSharedConfetti();
    if (!fire) {
      showToast('Chúc mừng! Bạn đã hoàn thành thử thách đọc ' + yr + '!', 'celebrate');
      return;
    }

    confettiCanvasEl.classList.add('is-active');
    var waves = isLiteMode
      ? [
          { delay: 0, opts: { particleCount: 55, spread: 88, startVelocity: 40, origin: { x: 0.5, y: 0.32 } } },
          { delay: 420, opts: { particleCount: 40, spread: 100, startVelocity: 34, origin: { x: 0.5, y: 0.28 } } }
        ]
      : [
          { delay: 0, opts: { particleCount: 64, angle: 60, spread: 64, startVelocity: 46, origin: { x: 0.12, y: 0.55 } } },
          { delay: 140, opts: { particleCount: 64, angle: 120, spread: 64, startVelocity: 46, origin: { x: 0.88, y: 0.55 } } },
          { delay: 420, opts: { particleCount: 72, spread: 112, startVelocity: 38, origin: { x: 0.5, y: 0.28 } } },
          { delay: 860, opts: { particleCount: 44, spread: 96, startVelocity: 30, origin: { x: 0.5, y: 0.22 } } }
        ];

    for (var i = 0; i < waves.length; i++) {
      (function (w) {
        confettiWaveTimers.push(window.setTimeout(function () {
          var fn = getSharedConfetti();
          if (!fn) return;
          fn({
            particleCount: w.opts.particleCount,
            angle: w.opts.angle,
            spread: w.opts.spread,
            startVelocity: w.opts.startVelocity,
            ticks: 210,
            gravity: 0.84,
            scalar: 1.04,
            origin: w.opts.origin,
            colors: CONFETTI_COLORS,
            disableForReducedMotion: true
          });
        }, w.delay));
      })(waves[i]);
    }
    scheduleConfettiCleanup(4200);
  }

  // =========================================================================
  // Mục tiêu đọc năm (đặt / chỉnh sửa / gỡ ngay trên thẻ đầu trang)
  // =========================================================================
  function getGoalLimits() {
    var minVal = (state.limits && Number(state.limits.minGoalTarget)) || 1;
    var maxVal = (state.limits && Number(state.limits.maxGoalTarget)) || 200;
    return { min: minVal, max: maxVal };
  }

  function syncGoalPresetChipHighlights(val) {
    if (!goalEditorEl) return;
    var chips = goalEditorEl.querySelectorAll('[data-goal-preset]');
    for (var i = 0; i < chips.length; i++) {
      var preset = parseInt(chips[i].getAttribute('data-goal-preset'), 10);
      chips[i].classList.toggle('is-active', preset === val);
    }
  }

  function syncGoalStepperButtons() {
    if (!goalTargetInputEl) return;
    var lim = getGoalLimits();
    var val = parseInt(goalTargetInputEl.value, 10);
    if (goalStepDownEl) goalStepDownEl.disabled = isSavingGoal || (!isNaN(val) && val <= lim.min);
    if (goalStepUpEl) goalStepUpEl.disabled = isSavingGoal || (!isNaN(val) && val >= lim.max);
    syncGoalPresetChipHighlights(isNaN(val) ? -1 : val);
  }

  function showGoalFormError(msg) {
    if (!goalErrorEl) return;
    goalErrorEl.textContent = msg || '';
    goalErrorEl.hidden = !msg;
  }

  function toggleGoalEditor(show) {
    if (!goalEditorEl || !goalEditBtnEl) return;
    goalEditorEl.hidden = !show;
    goalEditBtnEl.setAttribute('aria-expanded', show ? 'true' : 'false');
    showGoalFormError('');

    if (show && goalTargetInputEl) {
      var lim = getGoalLimits();
      var currentTarget = (state.goal && state.goal.targetBooks) ? Number(state.goal.targetBooks) : 12;
      var clamped = Math.max(lim.min, Math.min(lim.max, currentTarget));
      goalTargetInputEl.min = String(lim.min);
      goalTargetInputEl.max = String(lim.max);
      goalTargetInputEl.value = String(clamped);
      if (goalInputLabelEl) {
        var yr = (state.goal && state.goal.year) ? state.goal.year : getNowVietnamParts().year;
        goalInputLabelEl.textContent = 'Mục tiêu năm ' + yr + ' (' + lim.min + '–' + lim.max + ' cuốn)';
      }
      syncGoalStepperButtons();
      goalTargetInputEl.focus();
      goalTargetInputEl.select();
    }
  }

  function submitSetGoal() {
    if (!goalTargetInputEl || isSavingGoal) return;
    var lim = getGoalLimits();
    var rawStr = String(goalTargetInputEl.value || '').trim();
    var parsed = Number(rawStr);
    if (!rawStr || !Number.isInteger(parsed) || parsed < lim.min || parsed > lim.max) {
      showGoalFormError('Vui lòng nhập số nguyên từ ' + lim.min + ' đến ' + lim.max + ' cuốn.');
      goalTargetInputEl.focus();
      return;
    }

    showGoalFormError('');
    isSavingGoal = true;
    if (goalSaveBtnEl) goalSaveBtnEl.disabled = true;
    syncGoalStepperButtons();

    enqueueWrite({
      animateHeaderOnSuccess: true,
      optimistic: function () {
        var completed = Number(state.goal && state.goal.completedBooks) || 0;
        state.goal = {
          year: (state.goal && state.goal.year) || getNowVietnamParts().year,
          targetBooks: parsed,
          completedBooks: completed,
          reached: completed >= parsed
        };
      },
      skipOptimisticRender: true,
      execute: function (prevSnap) {
        return postJsonApi('/api/bookshelf/goals', {
          action: 'set',
          targetBooks: parsed
        }, 0, prevSnap);
      },
      reconcile: function (res) {
        if (res && res.goal) {
          state.goal = res.goal;
          // Đặt mục tiêu đã đạt/vượt: vòng chuyển vàng nhưng KHÔNG bắn confetti (tránh lạm dụng)
          if (res.goal.targetBooks && res.goal.targetBooks > 0
              && (res.goal.reached || Number(res.goal.completedBooks) >= Number(res.goal.targetBooks))) {
            celebratedGoalKeys[res.goal.year + ':' + res.goal.targetBooks] = true;
            persistCelebrationMap('goals', celebratedGoalKeys);
          }
        }
      },
      afterSuccess: function (res) {
        toggleGoalEditor(false);
        var yr = (res && res.goal && res.goal.year) || (state.goal && state.goal.year) || getNowVietnamParts().year;
        showToast('Đã lưu mục tiêu đọc ' + parsed + ' cuốn cho năm ' + yr + '.', 'success');
      },
      onError: function (err, msg) {
        showGoalFormError(msg);
        showToast(msg, 'error');
      },
      onFinally: function () {
        isSavingGoal = false;
        if (goalSaveBtnEl) goalSaveBtnEl.disabled = false;
        syncGoalStepperButtons();
      }
    });
  }

  function submitDeleteGoal() {
    if (isSavingGoal) return;
    isSavingGoal = true;
    if (goalDeleteBtnEl) goalDeleteBtnEl.disabled = true;
    if (goalEditBtnEl) goalEditBtnEl.disabled = true;

    enqueueWrite({
      animateHeaderOnSuccess: true,
      optimistic: function () {
        state.goal = {
          year: (state.goal && state.goal.year) || getNowVietnamParts().year,
          targetBooks: null,
          completedBooks: Number(state.goal && state.goal.completedBooks) || 0,
          reached: false
        };
      },
      skipOptimisticRender: true,
      execute: function (prevSnap) {
        return postJsonApi('/api/bookshelf/goals', { action: 'delete' }, 0, prevSnap);
      },
      reconcile: function (res) {
        if (res && res.goal) {
          state.goal = res.goal;
        }
      },
      afterSuccess: function () {
        toggleGoalEditor(false);
        if (goalCelebrationBannerEl) goalCelebrationBannerEl.hidden = true;
        var yr = (state.goal && state.goal.year) || getNowVietnamParts().year;
        showToast('Đã gỡ mục tiêu đọc năm ' + yr + '.', 'info');
      },
      onFinally: function () {
        isSavingGoal = false;
        if (goalDeleteBtnEl) goalDeleteBtnEl.disabled = false;
        if (goalEditBtnEl) goalEditBtnEl.disabled = false;
      }
    });
  }

  function initGoalControls() {
    if (goalEditBtnEl) {
      goalEditBtnEl.addEventListener('click', function () {
        toggleGoalEditor(goalEditorEl ? goalEditorEl.hidden : true);
      });
    }
    if (goalCancelBtnEl) {
      goalCancelBtnEl.addEventListener('click', function () {
        toggleGoalEditor(false);
        if (goalEditBtnEl) goalEditBtnEl.focus();
      });
    }
    if (goalDeleteBtnEl) {
      goalDeleteBtnEl.addEventListener('click', function () {
        openConfirmDeleteGoalModal(goalDeleteBtnEl);
      });
    }
    if (goalStepDownEl && goalTargetInputEl) {
      goalStepDownEl.addEventListener('click', function () {
        var lim = getGoalLimits();
        var cur = parseInt(goalTargetInputEl.value, 10);
        var next = isNaN(cur) ? lim.min : Math.max(lim.min, cur - 1);
        goalTargetInputEl.value = String(next);
        showGoalFormError('');
        syncGoalStepperButtons();
      });
    }
    if (goalStepUpEl && goalTargetInputEl) {
      goalStepUpEl.addEventListener('click', function () {
        var lim = getGoalLimits();
        var cur = parseInt(goalTargetInputEl.value, 10);
        var next = isNaN(cur) ? lim.min : Math.min(lim.max, cur + 1);
        goalTargetInputEl.value = String(next);
        showGoalFormError('');
        syncGoalStepperButtons();
      });
    }
    if (goalTargetInputEl) {
      goalTargetInputEl.addEventListener('input', function () {
        showGoalFormError('');
        syncGoalStepperButtons();
      });
    }
    if (goalEditorEl) {
      var presetChips = goalEditorEl.querySelectorAll('[data-goal-preset]');
      for (var i = 0; i < presetChips.length; i++) {
        presetChips[i].addEventListener('click', function (ev) {
          var lim = getGoalLimits();
          var v = parseInt(ev.currentTarget.getAttribute('data-goal-preset'), 10);
          if (!isNaN(v) && goalTargetInputEl) {
            goalTargetInputEl.value = String(Math.max(lim.min, Math.min(lim.max, v)));
            showGoalFormError('');
            syncGoalStepperButtons();
          }
        });
      }
    }
    if (goalFormEl) {
      goalFormEl.addEventListener('submit', function (ev) {
        ev.preventDefault();
        submitSetGoal();
      });
    }
    if (celebrationBannerCloseEl && goalCelebrationBannerEl) {
      celebrationBannerCloseEl.addEventListener('click', function () {
        goalCelebrationBannerEl.hidden = true;
      });
    }
  }

  // =========================================================================
  // Render Header (Đếm số mượt + Vòng SVG Thử thách đọc + Trạng thái mục tiêu)
  // =========================================================================
  function animateCount(el, target, instant, startFrom) {
    if (!el) return;
    var finalVal = Math.max(0, Math.round(Number(target) || 0));
    var fromVal = (typeof startFrom === 'number' && !isNaN(startFrom)) ? Math.max(0, Math.round(startFrom)) : 0;
    if (instant || prefersReducedMotion() || finalVal === fromVal) {
      el.textContent = String(finalVal);
      return;
    }
    var duration = hasRenderedOnce ? 460 : 720;
    var startTime = null;
    function step(ts) {
      if (startTime === null) startTime = ts;
      var progress = Math.min((ts - startTime) / duration, 1);
      var eased = 1 - Math.pow(1 - progress, 3);
      el.textContent = String(Math.round(fromVal + (finalVal - fromVal) * eased));
      if (progress < 1) window.requestAnimationFrame(step);
      else el.textContent = String(finalVal);
    }
    window.requestAnimationFrame(step);
  }

  function renderHeader(data, instant) {
    var summary = data.summary || {};
    var nextTotal = Math.max(0, Number(summary.totalBooks) || 0);
    var nextReading = Math.max(0, Number(summary.readingBooks) || 0);
    var nextFinished = Math.max(0, Number(summary.finishedBooks) || 0);

    animateCount(statTotalEl, nextTotal, instant, hasRenderedOnce ? displayedStats.total : 0);
    animateCount(statReadingEl, nextReading, instant, hasRenderedOnce ? displayedStats.reading : 0);
    animateCount(statFinishedEl, nextFinished, instant, hasRenderedOnce ? displayedStats.finished : 0);
    displayedStats.total = nextTotal;
    displayedStats.reading = nextReading;
    displayedStats.finished = nextFinished;

    var goal = data.goal || {};
    var year = goal.year || getNowVietnamParts().year;
    var completed = Math.max(0, Number(goal.completedBooks) || 0);
    var target = (goal.targetBooks !== null && goal.targetBooks !== undefined) ? Number(goal.targetBooks) : null;
    var hasTarget = Boolean(target && target > 0);

    goalHeadingEl.textContent = 'Thử thách đọc ' + year;
    goalCardEl.classList.remove('is-unset', 'is-reached');
    goalPillEl.hidden = true;
    if (goalCheckBadgeEl) goalCheckBadgeEl.hidden = true;

    if (goalActionsEl) goalActionsEl.hidden = false;
    if (goalEditBtnEl) goalEditBtnEl.textContent = hasTarget ? 'Sửa mục tiêu' : 'Đặt mục tiêu';
    if (goalDeleteBtnEl) goalDeleteBtnEl.hidden = !hasTarget;

    if (!hasTarget) {
      goalCardEl.classList.add('is-unset');
      goalFractionEl.textContent = String(completed);
      goalUnitEl.textContent = 'đã đọc';
      goalStatusEl.textContent = 'Bạn chưa đặt mục tiêu đọc cho năm ' + year
        + '. Đặt một mục tiêu nhỏ để tạo cảm hứng đọc đều đặn suốt năm!';
      goalCircleEl.style.strokeDasharray = String(RING_CIRCUMFERENCE);
      goalCircleEl.style.strokeDashoffset = String(RING_CIRCUMFERENCE);
      return;
    }

    var ratio = Math.min(completed / target, 1);
    var pct = Math.round(ratio * 100);
    var reached = Boolean(goal.reached) || completed >= target;
    if (reached) {
      goalCardEl.classList.add('is-reached');
      if (goalCheckBadgeEl) goalCheckBadgeEl.hidden = false;
    }

    goalFractionEl.textContent = completed + '/' + target;
    goalUnitEl.textContent = 'cuốn';
    var remaining = Math.max(0, target - completed);
    goalStatusEl.textContent = reached
      ? 'Tuyệt vời! Bạn đã chinh phục mục tiêu đọc năm ' + year + '.'
      : 'Còn ' + remaining + ' cuốn để đạt mục tiêu ' + year + '.';

    goalPillEl.textContent = reached ? 'Hoàn thành thử thách ' + year : (pct + '% mục tiêu năm');
    goalPillEl.hidden = false;

    var targetOffset = RING_CIRCUMFERENCE * (1 - ratio);
    goalCircleEl.style.strokeDasharray = String(RING_CIRCUMFERENCE);
    if (prefersReducedMotion()) {
      goalCircleEl.style.strokeDashoffset = String(targetOffset);
    } else if (!hasRenderedOnce && !instant) {
      goalCircleEl.style.strokeDashoffset = String(RING_CIRCUMFERENCE);
      window.requestAnimationFrame(function () {
        window.requestAnimationFrame(function () {
          goalCircleEl.style.strokeDashoffset = String(targetOffset);
        });
      });
    } else {
      goalCircleEl.style.strokeDashoffset = String(targetOffset);
    }
  }

  // =========================================================================
  // Bìa sách & Gáy sách + Living Hover
  // =========================================================================
  function createFallbackCover3D(book, colorHex, isMini) {
    var cover = document.createElement('div');
    cover.className = 'book-standing-3d';
    cover.style.setProperty('--book-color', colorHex);

    var kicker = document.createElement('span');
    kicker.className = 'book-kicker';
    kicker.textContent = book.isConsigned ? 'SÁCH CŨ' : 'BOOKS';
    cover.appendChild(kicker);

    if (isMini) {
      var emblem = document.createElement('span');
      emblem.className = 'vbs-mini-emblem';
      emblem.setAttribute('aria-hidden', 'true');
      var firstChar = (book.name && book.name.trim()) ? book.name.trim().charAt(0).toUpperCase() : 'B';
      emblem.textContent = firstChar;
      cover.appendChild(emblem);

      var band = document.createElement('span');
      band.className = 'vbs-mini-band';
      band.setAttribute('aria-hidden', 'true');
      cover.appendChild(band);
    } else {
      var title = document.createElement('span');
      title.className = 'book-title';
      title.textContent = book.name || 'Chưa có tiêu đề';
      var author = document.createElement('span');
      author.className = 'book-author';
      author.textContent = book.author || '';
      cover.appendChild(title);
      cover.appendChild(author);
    }
    return cover;
  }

  function createBookCoverVisual(book, imgClassName, isMini) {
    var metrics = getBookVisualMetrics(book.barcode);
    var safeUrl = sanitizeImageUrl(book.imageUrl);
    if (!safeUrl) {
      return createFallbackCover3D(book, metrics.color, isMini);
    }
    var img = document.createElement('img');
    img.className = imgClassName;
    img.setAttribute('src', safeUrl);
    img.setAttribute('alt', 'Bìa sách ' + (book.name || ''));
    img.setAttribute('loading', 'lazy');
    img.setAttribute('decoding', 'async');
    img.addEventListener('error', function () {
      if (img.parentNode) {
        img.parentNode.replaceChild(createFallbackCover3D(book, metrics.color, isMini), img);
      }
    });
    return img;
  }

  function bindLivingRowHover(booksRowEl) {
    if (!canUseGsap() || !isFinePointer || isLiteMode) return;

    var activeHoverSpine = null;
    var activeShiftedSpines = [];

    function resetRowHover() {
      if (activeHoverSpine) activeHoverSpine.classList.remove('is-hovered');
      for (var i = 0; i < activeShiftedSpines.length; i++) {
        var el = activeShiftedSpines[i];
        if (el.classList.contains('is-pulled')) continue;
        var restTilt = parseFloat(el.dataset.restTilt || '0') || 0;
        gsapLib.to(el, {
          x: 0, y: 0, scale: 1, rotation: restTilt,
          duration: 0.36, ease: 'back.out(1.4)', overwrite: 'auto',
          onComplete: clearWillChange(el)
        });
      }
      activeHoverSpine = null;
      activeShiftedSpines = [];
    }

    function applyHoverToSpine(spineEl) {
      if (isDraggingBook || !spineEl || spineEl === activeHoverSpine || spineEl.classList.contains('is-pulled')) {
        return;
      }
      var allSpines = Array.prototype.slice.call(booksRowEl.querySelectorAll('.vbs-spine'));
      var idx = allSpines.indexOf(spineEl);
      if (idx === -1) return;

      for (var p = 0; p < activeShiftedSpines.length; p++) {
        var prev = activeShiftedSpines[p];
        var prevIdx = allSpines.indexOf(prev);
        if (Math.abs(prevIdx - idx) > 3 && !prev.classList.contains('is-pulled')) {
          prev.classList.remove('is-hovered');
          var prevTilt = parseFloat(prev.dataset.restTilt || '0') || 0;
          gsapLib.to(prev, {
            x: 0, y: 0, scale: 1, rotation: prevTilt,
            duration: 0.32, ease: 'power2.out', overwrite: 'auto',
            onComplete: clearWillChange(prev)
          });
        }
      }

      if (activeHoverSpine) activeHoverSpine.classList.remove('is-hovered');
      activeHoverSpine = spineEl;
      spineEl.classList.add('is-hovered');

      var nextShifted = [spineEl];
      spineEl.style.willChange = 'transform';
      gsapLib.to(spineEl, {
        x: 0, y: -16, scale: 1.04, rotation: -2.4,
        duration: 0.32, ease: 'back.out(1.85)', overwrite: 'auto'
      });

      var spreadOffsets = [6, 3.6, 1.6];
      for (var dist = 1; dist <= 3; dist++) {
        var offset = spreadOffsets[dist - 1];
        var leftEl = allSpines[idx - dist];
        var rightEl = allSpines[idx + dist];
        if (leftEl && !leftEl.classList.contains('is-pulled')) {
          leftEl.style.willChange = 'transform';
          gsapLib.to(leftEl, {
            x: -offset, y: 0, scale: 1, rotation: parseFloat(leftEl.dataset.restTilt || '0') || 0,
            duration: 0.42, ease: 'elastic.out(1, 0.58)', overwrite: 'auto'
          });
          nextShifted.push(leftEl);
        }
        if (rightEl && !rightEl.classList.contains('is-pulled')) {
          rightEl.style.willChange = 'transform';
          gsapLib.to(rightEl, {
            x: offset, y: 0, scale: 1, rotation: parseFloat(rightEl.dataset.restTilt || '0') || 0,
            duration: 0.42, ease: 'elastic.out(1, 0.58)', overwrite: 'auto'
          });
          nextShifted.push(rightEl);
        }
      }
      activeShiftedSpines = nextShifted;
    }

    booksRowEl.addEventListener('pointerover', function (ev) {
      var spine = ev.target && ev.target.closest ? ev.target.closest('.vbs-spine') : null;
      if (spine && booksRowEl.contains(spine)) applyHoverToSpine(spine);
    });
    booksRowEl.addEventListener('pointerleave', resetRowHover);
    booksRowEl.addEventListener('focusin', function (ev) {
      var spine = ev.target && ev.target.closest ? ev.target.closest('.vbs-spine') : null;
      if (spine && booksRowEl.contains(spine)) applyHoverToSpine(spine);
    });
    booksRowEl.addEventListener('focusout', function (ev) {
      if (!ev.relatedTarget || !booksRowEl.contains(ev.relatedTarget)) resetRowHover();
    });
  }

  function createSpineButton(book, shelfName, indexInTier, totalInTier) {
    var metrics = getBookVisualMetrics(book.barcode);
    var pct = clampPercent(book.progressPercent);
    var status = deriveStatus(book);
    var restTilt = (indexInTier > 0 && indexInTier < totalInTier - 1) ? metrics.restTilt : 0;

    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'vbs-spine'
      + (status === 'FINISHED' ? ' is-finished' : '')
      + (restTilt !== 0 ? ' is-leaning' : '')
      + (savingBarcodes[book.barcode] ? ' is-saving' : '');
    btn.dataset.barcode = book.barcode || '';
    btn.dataset.restTilt = String(restTilt);
    btn.style.width = metrics.width + 'px';
    btn.style.height = metrics.height + 'px';
    btn.style.setProperty('--spine-bg', metrics.color);
    btn.style.setProperty('--vbs-progress-ratio', String(pct / 100));
    btn.style.setProperty('--vbs-rest-tilt', restTilt + 'deg');
    btn.style.setProperty('--vbs-spine-delay', Math.min(indexInTier * 22, 620) + 'ms');

    var ariaParts = [
      book.name || 'Sách',
      'tác giả ' + (book.author || 'chưa rõ'),
      'đã đọc ' + pct + '% (' + (STATUS_LABELS[status] || status) + ')'
    ];
    if (book.isConsigned) ariaParts.push('Sách cũ');
    btn.setAttribute('aria-label', ariaParts.join(', '));
    btn.setAttribute('title', (book.name || '') + ' — ' + pct + '%');

    var sheenClip = document.createElement('span');
    sheenClip.className = 'vbs-spine-sheen-clip';
    sheenClip.setAttribute('aria-hidden', 'true');
    var sheen = document.createElement('span');
    sheen.className = 'vbs-spine-sheen';
    sheenClip.appendChild(sheen);
    btn.appendChild(sheenClip);

    if (status === 'FINISHED') {
      var ribbon = document.createElement('span');
      ribbon.className = 'vbs-spine-ribbon'
        + (pendingRibbonAnim.barcode === book.barcode && pendingRibbonAnim.mode === 'drop' ? ' is-dropping' : '');
      ribbon.setAttribute('aria-hidden', 'true');
      btn.appendChild(ribbon);
    } else if (pendingRibbonAnim.barcode === book.barcode && pendingRibbonAnim.mode === 'retract') {
      var retractRibbon = document.createElement('span');
      retractRibbon.className = 'vbs-spine-ribbon is-retracting';
      retractRibbon.setAttribute('aria-hidden', 'true');
      btn.appendChild(retractRibbon);
      window.setTimeout(function () {
        if (retractRibbon.parentNode) retractRibbon.parentNode.removeChild(retractRibbon);
      }, prefersReducedMotion() ? 160 : 340);
    }

    if (book.isConsigned) {
      var usedTag = document.createElement('span');
      usedTag.className = 'vbs-spine-used-tag';
      usedTag.setAttribute('aria-hidden', 'true');
      usedTag.textContent = 'Cũ';
      btn.appendChild(usedTag);
    }

    var titleSpan = document.createElement('span');
    titleSpan.className = 'vbs-spine-title';
    titleSpan.textContent = book.name || '';
    btn.appendChild(titleSpan);

    if (status === 'READING') {
      var progTrack = document.createElement('span');
      progTrack.className = 'vbs-spine-progress';
      progTrack.setAttribute('aria-hidden', 'true');
      var progFill = document.createElement('span');
      progFill.className = 'vbs-spine-progress-fill';
      progTrack.appendChild(progFill);
      btn.appendChild(progTrack);
    }

    btn.addEventListener('click', function () {
      if (isDraggingBook) return;
      openBookDetailModal(book.barcode, btn, true);
    });

    return btn;
  }

  // =========================================================================
  // Tầng kệ gỗ + Đổi tên trên bảng đồng + Đổi tông gỗ + Lên/Xuống + Xóa kệ
  // =========================================================================
  function createShelfTier(shelf, tierIndex, totalShelves) {
    var tier = document.createElement('section');
    tier.className = 'vbs-shelf-tier' + (savingShelfIds[shelf.id] ? ' is-saving' : '');
    tier.dataset.shelfId = String(shelf.id);
    tier.setAttribute('aria-label', 'Kệ ' + (shelf.name || ''));

    var themeKey = (typeof shelf.woodTheme === 'string' && WOOD_THEME_LABELS[shelf.woodTheme])
      ? shelf.woodTheme : 'oak';
    tier.setAttribute('data-wood-theme', themeKey);
    tier.style.setProperty('--vbs-tier-delay', Math.min(tierIndex * 90, 320) + 'ms');

    // Lớp crossfade khi đổi tông gỗ
    var crossfade = document.createElement('div');
    crossfade.className = 'vbs-theme-crossfade';
    crossfade.setAttribute('aria-hidden', 'true');
    tier.appendChild(crossfade);

    var cavity = document.createElement('div');
    cavity.className = 'vbs-shelf-cavity';

    var lampGlow = document.createElement('div');
    lampGlow.className = 'vbs-lamp-glow';
    lampGlow.setAttribute('aria-hidden', 'true');
    cavity.appendChild(lampGlow);

    var booksRow = document.createElement('div');
    booksRow.className = 'vbs-books-row';
    booksRow.dataset.shelfId = String(shelf.id);

    var books = Array.isArray(shelf.books) ? shelf.books : [];
    if (books.length === 0) {
      var dropHint = document.createElement('div');
      dropHint.className = 'vbs-empty-drop-hint';
      dropHint.textContent = 'Thả sách vào đây';
      booksRow.appendChild(dropHint);
    } else {
      for (var i = 0; i < books.length; i++) {
        booksRow.appendChild(createSpineButton(books[i], shelf.name || '', i, books.length));
      }
      bindLivingRowHover(booksRow);
    }

    cavity.appendChild(booksRow);
    tier.appendChild(cavity);

    // Tầng ván kệ ngang: bảng tên đồng (có sửa inline) + bộ nút điều khiển kệ
    var plank = document.createElement('div');
    plank.className = 'vbs-shelf-plank';

    var brassPlate = document.createElement('div');
    brassPlate.className = 'vbs-brass-plate';

    var brassName = document.createElement('span');
    brassName.className = 'vbs-brass-name';
    brassName.textContent = shelf.name || 'Kệ chưa đặt tên';

    var brassCount = document.createElement('span');
    brassCount.className = 'vbs-brass-count';
    brassCount.textContent = books.length + ' cuốn';

    var editBtn = document.createElement('button');
    editBtn.type = 'button';
    editBtn.className = 'vbs-brass-edit-btn';
    editBtn.setAttribute('aria-label', 'Đổi tên kệ ' + (shelf.name || ''));
    editBtn.setAttribute('title', 'Đổi tên kệ');
    var editSvg = createSvgElement('svg', { viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', 'stroke-width': '2.2', 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true' });
    editSvg.appendChild(createSvgElement('path', { d: 'M12 20h9' }));
    editSvg.appendChild(createSvgElement('path', { d: 'M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z' }));
    editBtn.appendChild(editSvg);

    function startInlineRename() {
      if (shelf._optimistic || savingShelfIds[shelf.id]) return;
      var input = document.createElement('input');
      input.type = 'text';
      input.id = 'vbsRenameShelfInput-' + shelf.id;
      input.name = 'renameShelfName';
      input.className = 'vbs-brass-input';
      input.maxLength = (state.limits && state.limits.maxShelfNameLength) || 60;
      input.value = shelf.name || '';
      input.setAttribute('aria-label', 'Tên mới của kệ sách');

      brassPlate.replaceChild(input, brassName);
      editBtn.hidden = true;
      input.focus();
      input.select();

      var done = false;
      function commitRename() {
        if (done) return;
        done = true;
        submitRenameShelf(shelf.id, input.value);
      }
      function cancelRename() {
        if (done) return;
        done = true;
        if (input.parentNode === brassPlate) {
          brassPlate.replaceChild(brassName, input);
        }
        editBtn.hidden = false;
        editBtn.focus();
      }

      input.addEventListener('keydown', function (ev) {
        if (ev.key === 'Enter') {
          ev.preventDefault();
          commitRename();
        } else if (ev.key === 'Escape') {
          ev.preventDefault();
          cancelRename();
        }
      });
      input.addEventListener('blur', commitRename);
    }

    editBtn.addEventListener('click', startInlineRename);
    brassName.addEventListener('dblclick', startInlineRename);

    brassPlate.appendChild(brassName);
    brassPlate.appendChild(brassCount);
    brassPlate.appendChild(editBtn);
    plank.appendChild(brassPlate);

    // Thanh nút bên phải ván kệ: đang lưu + chọn tông gỗ + lên/xuống + xóa
    var controls = document.createElement('div');
    controls.className = 'vbs-plank-controls';

    var savingPill = document.createElement('span');
    savingPill.className = 'vbs-saving-pill';
    savingPill.textContent = 'Đang lưu…';
    savingPill.hidden = !savingShelfIds[shelf.id];
    controls.appendChild(savingPill);

    // Popover chọn 5 tông gỗ
    var themePopover = document.createElement('div');
    themePopover.className = 'vbs-theme-popover';
    themePopover.setAttribute('role', 'group');
    themePopover.setAttribute('aria-label', 'Chọn tông gỗ cho kệ ' + (shelf.name || ''));
    themePopover.hidden = true;

    for (var t = 0; t < WOOD_THEMES.length; t++) {
      (function (tk) {
        var dotBtn = document.createElement('button');
        dotBtn.type = 'button';
        dotBtn.className = 'vbs-theme-dot-btn' + (tk === themeKey ? ' is-selected' : '');
        dotBtn.setAttribute('aria-label', WOOD_THEME_LABELS[tk]);
        dotBtn.setAttribute('title', WOOD_THEME_LABELS[tk]);
        var d = document.createElement('span');
        d.className = 'vbs-swatch-dot';
        d.setAttribute('data-theme', tk);
        dotBtn.appendChild(d);
        dotBtn.addEventListener('click', function (ev) {
          ev.stopPropagation();
          themePopover.hidden = true;
          submitSetShelfTheme(shelf.id, tk);
        });
        themePopover.appendChild(dotBtn);
      })(WOOD_THEMES[t]);
    }
    controls.appendChild(themePopover);

    var themeBtn = document.createElement('button');
    themeBtn.type = 'button';
    themeBtn.className = 'vbs-plank-btn';
    themeBtn.disabled = Boolean(shelf._optimistic || savingShelfIds[shelf.id]);
    themeBtn.setAttribute('aria-label', 'Đổi tông gỗ kệ ' + (shelf.name || ''));
    themeBtn.setAttribute('title', 'Tông gỗ: ' + (WOOD_THEME_LABELS[themeKey] || themeKey));
    var themeDotIcon = document.createElement('span');
    themeDotIcon.className = 'vbs-swatch-dot';
    themeDotIcon.setAttribute('data-theme', themeKey);
    themeBtn.appendChild(themeDotIcon);
    themeBtn.addEventListener('click', function (ev) {
      ev.stopPropagation();
      var willOpen = themePopover.hidden;
      var allPop = document.querySelectorAll('.vbs-theme-popover');
      for (var p = 0; p < allPop.length; p++) allPop[p].hidden = true;
      themePopover.hidden = !willOpen;
    });
    controls.appendChild(themeBtn);

    // Nút đẩy kệ lên
    var upBtn = document.createElement('button');
    upBtn.type = 'button';
    upBtn.className = 'vbs-plank-btn';
    upBtn.disabled = (tierIndex === 0) || Boolean(shelf._optimistic || savingShelfIds[shelf.id]);
    upBtn.setAttribute('aria-label', 'Đưa kệ ' + (shelf.name || '') + ' lên trên');
    upBtn.setAttribute('title', 'Đưa kệ lên');
    var upSvg = createSvgElement('svg', { viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', 'stroke-width': '2.3', 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true' });
    upSvg.appendChild(createSvgElement('polyline', { points: '18 15 12 9 6 15' }));
    upBtn.appendChild(upSvg);
    upBtn.addEventListener('click', function () {
      submitShiftShelfOrder(shelf.id, -1);
    });
    controls.appendChild(upBtn);

    // Nút đẩy kệ xuống
    var downBtn = document.createElement('button');
    downBtn.type = 'button';
    downBtn.className = 'vbs-plank-btn';
    downBtn.disabled = (tierIndex >= totalShelves - 1) || Boolean(shelf._optimistic || savingShelfIds[shelf.id]);
    downBtn.setAttribute('aria-label', 'Đưa kệ ' + (shelf.name || '') + ' xuống dưới');
    downBtn.setAttribute('title', 'Đưa kệ xuống');
    var downSvg = createSvgElement('svg', { viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', 'stroke-width': '2.3', 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true' });
    downSvg.appendChild(createSvgElement('polyline', { points: '6 9 12 15 18 9' }));
    downBtn.appendChild(downSvg);
    downBtn.addEventListener('click', function () {
      submitShiftShelfOrder(shelf.id, 1);
    });
    controls.appendChild(downBtn);

    // Nút xóa kệ
    var delBtn = document.createElement('button');
    delBtn.type = 'button';
    delBtn.className = 'vbs-plank-btn vbs-plank-btn-danger';
    delBtn.disabled = Boolean(shelf._optimistic || savingShelfIds[shelf.id]);
    delBtn.setAttribute('aria-label', 'Xóa kệ ' + (shelf.name || ''));
    delBtn.setAttribute('title', 'Xóa kệ');
    var delSvg = createSvgElement('svg', { viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', 'stroke-width': '2.1', 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true' });
    delSvg.appendChild(createSvgElement('polyline', { points: '3 6 5 6 21 6' }));
    delSvg.appendChild(createSvgElement('path', { d: 'M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6' }));
    delSvg.appendChild(createSvgElement('path', { d: 'M10 11v6' }));
    delSvg.appendChild(createSvgElement('path', { d: 'M14 11v6' }));
    delBtn.appendChild(delSvg);
    delBtn.addEventListener('click', function () {
      openConfirmDeleteModal(shelf, delBtn);
    });
    controls.appendChild(delBtn);

    plank.appendChild(controls);
    tier.appendChild(plank);
    return tier;
  }

  // =========================================================================
  // Hiệu ứng vào trang từng tầng (chỉ chạy lần đầu, không lặp lại khi re-render)
  // =========================================================================
  function setupTierEntryAnimations(cabinetEl, tierEls) {
    if (tierObserver) {
      tierObserver.disconnect();
      tierObserver = null;
    }
    if (!canUseGsap() || hasRenderedOnce) {
      return;
    }

    cabinetEl.style.willChange = 'transform, opacity';
    gsapLib.fromTo(
      cabinetEl,
      { opacity: 0, scale: 0.98 },
      { opacity: 1, scale: 1, duration: 0.46, ease: 'power2.out', clearProps: 'transform,opacity,willChange' }
    );

    function animateTier(tierEl, immediate) {
      if (tierEl.dataset.vbsAnimated === '1') return;
      tierEl.dataset.vbsAnimated = '1';

      var plank = tierEl.querySelector('.vbs-shelf-plank');
      var spines = Array.prototype.slice.call(tierEl.querySelectorAll('.vbs-spine'));
      var tl = gsapLib.timeline({ delay: immediate ? 0.08 : 0.02 });

      if (plank) {
        plank.style.willChange = 'transform, opacity';
        tl.fromTo(
          plank,
          { opacity: 0, y: -14 },
          { opacity: 1, y: 0, duration: 0.4, ease: 'back.out(1.4)', clearProps: 'transform,opacity,willChange' },
          0
        );
      }

      if (spines.length > 0) {
        var animatedBatch = spines.slice(0, MAX_CONCURRENT_BOOK_ANIM);
        var restBatch = spines.slice(MAX_CONCURRENT_BOOK_ANIM);
        var maxSpread = 0.62;
        var staggerStep = animatedBatch.length > 1 ? Math.min(0.022, maxSpread / (animatedBatch.length - 1)) : 0;

        for (var i = 0; i < animatedBatch.length; i++) {
          var sp = animatedBatch[i];
          var restTilt = parseFloat(sp.dataset.restTilt || '0') || 0;
          sp.style.willChange = 'transform, opacity';
          tl.fromTo(
            sp,
            { opacity: 0, y: -22, rotation: restTilt - 4 },
            { opacity: 1, y: 0, rotation: restTilt, duration: 0.44, ease: 'back.out(1.5)', onComplete: clearWillChange(sp) },
            0.12 + (i * staggerStep)
          );
        }
        if (restBatch.length > 0) {
          tl.fromTo(restBatch, { opacity: 0 }, { opacity: 1, duration: 0.28, ease: 'power1.out' }, 0.35);
        }
      }
    }

    for (var i = 0; i < tierEls.length; i++) {
      var tier = tierEls[i];
      if (i === 0) {
        animateTier(tier, true);
      } else {
        var p = tier.querySelector('.vbs-shelf-plank');
        var spList = tier.querySelectorAll('.vbs-spine');
        if (p) gsapLib.set(p, { opacity: 0, y: -14 });
        if (spList.length) gsapLib.set(spList, { opacity: 0 });
      }
    }

    if (tierEls.length > 1 && 'IntersectionObserver' in window) {
      tierObserver = new IntersectionObserver(function (entries) {
        for (var j = 0; j < entries.length; j++) {
          if (entries[j].isIntersecting) {
            var targetTier = entries[j].target;
            tierObserver.unobserve(targetTier);
            animateTier(targetTier, false);
          }
        }
      }, { rootMargin: '60px 0px', threshold: 0.08 });
      for (var k = 1; k < tierEls.length; k++) {
        tierObserver.observe(tierEls[k]);
      }
    } else {
      for (var m = 1; m < tierEls.length; m++) {
        animateTier(tierEls[m], false);
      }
    }
  }

  // =========================================================================
  // Atmosphere: 10 hạt bụi sáng CSS + đèn tủ parallax nhẹ (<= 12px)
  // =========================================================================
  function createDustLayer() {
    var layer = document.createElement('div');
    layer.className = 'vbs-dust-layer';
    layer.setAttribute('aria-hidden', 'true');
    var presets = [
      { left: '9%',  top: '22%', size: 3, dur: 13, delay: -2,  dx: 18,  dy: -34 },
      { left: '19%', top: '64%', size: 2, dur: 16, delay: -6,  dx: -14, dy: -42 },
      { left: '28%', top: '36%', size: 3, dur: 12, delay: -1,  dx: 22,  dy: -28 },
      { left: '41%', top: '72%', size: 2, dur: 18, delay: -9,  dx: 16,  dy: -48 },
      { left: '52%', top: '28%', size: 4, dur: 15, delay: -4,  dx: -18, dy: -32 },
      { left: '63%', top: '58%', size: 2, dur: 14, delay: -7,  dx: 20,  dy: -40 },
      { left: '74%', top: '24%', size: 3, dur: 17, delay: -11, dx: -16, dy: -36 },
      { left: '83%', top: '68%', size: 2, dur: 13, delay: -3,  dx: 14,  dy: -44 },
      { left: '34%', top: '16%', size: 2, dur: 19, delay: -8,  dx: -12, dy: -26 },
      { left: '91%', top: '42%', size: 3, dur: 15, delay: -5,  dx: -20, dy: -38 }
    ];
    for (var i = 0; i < DUST_MOTE_COUNT; i++) {
      var cfg = presets[i];
      var mote = document.createElement('span');
      mote.className = 'vbs-dust-mote';
      mote.style.setProperty('--mote-left', cfg.left);
      mote.style.setProperty('--mote-top', cfg.top);
      mote.style.setProperty('--mote-size', cfg.size + 'px');
      mote.style.setProperty('--mote-dur', cfg.dur + 's');
      mote.style.setProperty('--mote-delay', cfg.delay + 's');
      mote.style.setProperty('--mote-dx', cfg.dx + 'px');
      mote.style.setProperty('--mote-dy', cfg.dy + 'px');
      layer.appendChild(mote);
    }
    return layer;
  }

  function cleanupCabinetLampParallax() {
    if (typeof lampParallaxCleanup === 'function') {
      lampParallaxCleanup();
      lampParallaxCleanup = null;
    }
  }

  function bindCabinetLampParallax(cabinetEl) {
    cleanupCabinetLampParallax();
    if (!isFinePointer || isLiteMode || prefersReducedMotion()) return;
    var cachedRect = null;
    var rafId = null;
    var targetX = 0;
    var targetY = 0;

    function updateRect() { cachedRect = cabinetEl.getBoundingClientRect(); }
    function onResize() { cachedRect = null; }
    function commitLamp() {
      rafId = null;
      appEl.style.setProperty('--vbs-lamp-x', targetX.toFixed(1) + 'px');
      appEl.style.setProperty('--vbs-lamp-y', targetY.toFixed(1) + 'px');
    }

    cabinetEl.addEventListener('pointerenter', updateRect);
    window.addEventListener('resize', onResize, { passive: true });
    cabinetEl.addEventListener('pointermove', function (ev) {
      if (isDraggingBook) return;
      if (!cachedRect) updateRect();
      if (!cachedRect || cachedRect.width <= 0 || cachedRect.height <= 0) return;
      var nx = ((ev.clientX - cachedRect.left) / cachedRect.width) - 0.5;
      var ny = ((ev.clientY - cachedRect.top) / cachedRect.height) - 0.5;
      targetX = Math.max(-10, Math.min(10, nx * 20));
      targetY = Math.max(-7, Math.min(7, ny * 14));
      if (rafId === null) rafId = window.requestAnimationFrame(commitLamp);
    }, { passive: true });
    cabinetEl.addEventListener('pointerleave', function () {
      targetX = 0; targetY = 0;
      if (rafId === null) rafId = window.requestAnimationFrame(commitLamp);
    });

    lampParallaxCleanup = function () {
      window.removeEventListener('resize', onResize);
      if (rafId !== null) {
        window.cancelAnimationFrame(rafId);
        rafId = null;
      }
      cachedRect = null;
    };
  }

  // =========================================================================
  // Ngăn kéo kho sách đã mua + hỗ trợ tự mở khi rê sách lên tay nắm ~500ms
  // =========================================================================
  function createWarehouseCard(book) {
    var pct = clampPercent(book.progressPercent);
    var status = deriveStatus(book);

    var card = document.createElement('button');
    card.type = 'button';
    card.className = 'vbs-warehouse-card'
      + (status === 'FINISHED' ? ' is-finished' : '')
      + (savingBarcodes[book.barcode] ? ' is-saving' : '');
    card.dataset.barcode = book.barcode || '';
    card.style.setProperty('--vbs-progress-ratio', String(pct / 100));

    var ariaParts = [
      book.name || 'Sách',
      'tác giả ' + (book.author || 'chưa rõ'),
      'trong kho sách đã mua',
      'đã đọc ' + pct + '%'
    ];
    if (book.isConsigned) ariaParts.push('Sách cũ');
    card.setAttribute('aria-label', ariaParts.join(', '));

    var coverWrap = document.createElement('div');
    coverWrap.className = 'vbs-mini-cover-wrap';
    coverWrap.appendChild(createBookCoverVisual(book, 'vbs-mini-cover-img', true));

    if (book.isConsigned) {
      var usedBadge = document.createElement('span');
      usedBadge.className = 'vbs-mini-used-pill';
      usedBadge.textContent = 'Sách cũ';
      coverWrap.appendChild(usedBadge);
    }
    card.appendChild(coverWrap);

    var title = document.createElement('span');
    title.className = 'vbs-warehouse-title';
    title.textContent = book.name || '';
    card.appendChild(title);

    var author = document.createElement('span');
    author.className = 'vbs-warehouse-author';
    author.textContent = book.author || '';
    card.appendChild(author);

    var bar = document.createElement('span');
    bar.className = 'vbs-warehouse-bar';
    bar.setAttribute('aria-hidden', 'true');
    var barFill = document.createElement('span');
    barFill.className = 'vbs-warehouse-bar-fill';
    bar.appendChild(barFill);
    card.appendChild(bar);

    card.addEventListener('click', function () {
      if (isDraggingBook) return;
      openBookDetailModal(book.barcode, card, false);
    });

    return card;
  }

  function createWarehouseDrawer(warehouseBooks, openInitial) {
    var books = Array.isArray(warehouseBooks) ? warehouseBooks : [];
    isDrawerOpen = Boolean(openInitial);

    var drawer = document.createElement('div');
    drawer.className = 'vbs-drawer' + (isDrawerOpen ? ' is-open' : '');

    var toggleBtn = document.createElement('button');
    toggleBtn.type = 'button';
    toggleBtn.className = 'vbs-drawer-toggle';
    toggleBtn.setAttribute('aria-expanded', isDrawerOpen ? 'true' : 'false');
    toggleBtn.setAttribute('aria-controls', 'vbsWarehousePanel');

    var left = document.createElement('div');
    left.className = 'vbs-drawer-left';
    var copyWrap = document.createElement('div');
    var titleEl = document.createElement('div');
    titleEl.className = 'vbs-drawer-title';
    titleEl.textContent = 'Ngăn kéo kho sách đã mua';
    var subEl = document.createElement('div');
    subEl.className = 'vbs-drawer-sub';
    subEl.textContent = books.length > 0
      ? 'Kéo sách từ kho lên kệ hoặc thả sách từ kệ vào đây'
      : 'Tất cả sách đã mua đều đã được xếp lên kệ (vẫn có thể kéo sách vào đây)';
    copyWrap.appendChild(titleEl);
    copyWrap.appendChild(subEl);
    left.appendChild(copyWrap);

    var pull = document.createElement('span');
    pull.className = 'vbs-drawer-pull';
    var pullText = document.createElement('span');
    pullText.textContent = isDrawerOpen ? 'Đóng ngăn kéo' : 'Mở ngăn kéo';
    var badge = document.createElement('span');
    badge.className = 'vbs-drawer-badge';
    badge.textContent = String(books.length);

    var chevron = createSvgElement('svg', {
      class: 'vbs-drawer-chevron', viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor',
      'stroke-width': '2.4', 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true'
    });
    chevron.appendChild(createSvgElement('polyline', { points: '6 9 12 15 18 9' }));

    pull.appendChild(pullText);
    pull.appendChild(badge);
    pull.appendChild(chevron);
    toggleBtn.appendChild(left);
    toggleBtn.appendChild(pull);
    drawer.appendChild(toggleBtn);

    var panel = document.createElement('div');
    panel.className = 'vbs-drawer-panel';
    panel.id = 'vbsWarehousePanel';
    panel.hidden = !isDrawerOpen;

    var tray = document.createElement('div');
    tray.className = 'vbs-drawer-tray';

    var grid = document.createElement('div');
    grid.className = 'vbs-warehouse-grid';
    grid.dataset.shelfId = 'warehouse';

    if (books.length === 0) {
      var emptyMsg = document.createElement('div');
      emptyMsg.className = 'vbs-empty-drop-hint';
      emptyMsg.textContent = 'Thả sách vào đây để đưa về kho';
      grid.appendChild(emptyMsg);
    } else {
      for (var i = 0; i < books.length; i++) {
        grid.appendChild(createWarehouseCard(books[i]));
      }
    }

    tray.appendChild(grid);
    panel.appendChild(tray);
    drawer.appendChild(panel);

    var isDrawerAnimating = false;

    function bounceBadge() {
      if (prefersReducedMotion()) return;
      if (canUseGsap()) {
        gsapLib.fromTo(badge, { scale: 1 }, {
          scale: 1.26, duration: 0.16, yoyo: true, repeat: 1, ease: 'power2.out', clearProps: 'transform'
        });
      } else {
        badge.classList.remove('is-bouncing');
        void badge.offsetWidth;
        badge.classList.add('is-bouncing');
      }
    }

    function setDrawerOpenState(willOpen) {
      if (isDrawerAnimating || willOpen === isDrawerOpen) return;
      isDrawerOpen = willOpen;
      drawer.classList.toggle('is-open', willOpen);
      toggleBtn.setAttribute('aria-expanded', willOpen ? 'true' : 'false');
      pullText.textContent = willOpen ? 'Đóng ngăn kéo' : 'Mở ngăn kéo';
      bounceBadge();

      var cards = Array.prototype.slice.call(tray.querySelectorAll('.vbs-warehouse-card')).slice(0, 24);
      if (prefersReducedMotion()) {
        panel.hidden = !willOpen;
        return;
      }

      if (canUseGsap()) {
        isDrawerAnimating = true;
        tray.style.willChange = 'transform, opacity, clip-path';
        if (willOpen) {
          panel.hidden = false;
          var openTl = gsapLib.timeline({
            onComplete: function () {
              isDrawerAnimating = false;
              tray.style.willChange = '';
            }
          });
          openTl.fromTo(
            tray,
            { opacity: 0, y: -14, clipPath: 'inset(0 0 100% 0 round 14px)' },
            { opacity: 1, y: 0, clipPath: 'inset(0 0 0% 0 round 14px)', duration: 0.36, ease: 'power3.out' },
            0
          );
          if (cards.length > 0) {
            openTl.fromTo(
              cards,
              { opacity: 0, y: 16, scale: 0.94 },
              {
                opacity: 1, y: 0, scale: 1, duration: 0.32,
                stagger: Math.min(0.028, 0.36 / Math.max(cards.length, 1)),
                ease: 'back.out(1.4)', clearProps: 'transform,opacity'
              },
              0.08
            );
          }
        } else {
          var closeTl = gsapLib.timeline({
            onComplete: function () {
              panel.hidden = true;
              isDrawerAnimating = false;
              tray.style.willChange = '';
              gsapLib.set(tray, { clearProps: 'transform,opacity,clipPath' });
              if (cards.length > 0) gsapLib.set(cards, { clearProps: 'transform,opacity' });
            }
          });
          if (cards.length > 0) {
            closeTl.to(cards, {
              opacity: 0, y: 10, scale: 0.95, duration: 0.16,
              stagger: Math.min(0.014, 0.12 / Math.max(cards.length, 1)),
              ease: 'power2.in'
            }, 0);
          }
          closeTl.to(tray, {
            opacity: 0, y: -12, clipPath: 'inset(0 0 100% 0 round 14px)',
            duration: 0.26, ease: 'power2.in'
          }, cards.length > 0 ? 0.08 : 0);
        }
      } else {
        if (willOpen) {
          tray.classList.remove('is-closing');
          panel.hidden = false;
        } else {
          isDrawerAnimating = true;
          tray.classList.add('is-closing');
          window.setTimeout(function () {
            panel.hidden = true;
            tray.classList.remove('is-closing');
            isDrawerAnimating = false;
          }, 240);
        }
      }
    }

    toggleBtn.addEventListener('click', function () {
      setDrawerOpenState(!isDrawerOpen);
    });

    currentDrawerController = {
      toggleBtn: toggleBtn,
      open: function () { setDrawerOpenState(true); },
      isOpen: function () { return isDrawerOpen; },
      bounceBadge: bounceBadge
    };

    return drawer;
  }

  // =========================================================================
  // SortableJS Drag-and-Drop (Kệ <-> Kệ <-> Ngăn kéo kho, tự mở ngăn kéo 500ms)
  // =========================================================================
  function destroySortables() {
    for (var i = 0; i < activeSortables.length; i++) {
      try {
        activeSortables[i].destroy();
      } catch (_) {
        // ignore
      }
    }
    activeSortables = [];
  }

  function clearDrawerHoverAutoOpen() {
    if (drawerHoverTimerId !== null) {
      window.clearTimeout(drawerHoverTimerId);
      drawerHoverTimerId = null;
    }
    if (currentDrawerController && currentDrawerController.toggleBtn) {
      currentDrawerController.toggleBtn.classList.remove('is-drag-hover');
    }
  }

  function handlePointerOverClosedDrawer(clientX, clientY) {
    if (!isDraggingBook || !currentDrawerController || currentDrawerController.isOpen()) {
      clearDrawerHoverAutoOpen();
      return;
    }
    var btn = currentDrawerController.toggleBtn;
    if (!btn) return;
    var rect = btn.getBoundingClientRect();
    var inside = clientX >= rect.left && clientX <= rect.right && clientY >= rect.top && clientY <= rect.bottom;
    if (inside) {
      btn.classList.add('is-drag-hover');
      if (drawerHoverTimerId === null) {
        drawerHoverTimerId = window.setTimeout(function () {
          drawerHoverTimerId = null;
          if (isDraggingBook && currentDrawerController && !currentDrawerController.isOpen()) {
            btn.classList.remove('is-drag-hover');
            currentDrawerController.open();
          }
        }, 500);
      }
    } else {
      clearDrawerHoverAutoOpen();
    }
  }

  document.addEventListener('dragover', function (ev) {
    if (isDraggingBook) {
      handlePointerOverClosedDrawer(ev.clientX, ev.clientY);
    }
  });
  document.addEventListener('pointermove', function (ev) {
    if (isDraggingBook) {
      handlePointerOverClosedDrawer(ev.clientX, ev.clientY);
    }
  }, { passive: true });
  document.addEventListener('touchmove', function (ev) {
    if (isDraggingBook) {
      ev.preventDefault();
      if (ev.touches && ev.touches[0]) {
        handlePointerOverClosedDrawer(ev.touches[0].clientX, ev.touches[0].clientY);
      }
    }
  }, { passive: false });

  function parseContainerShelfId(el) {
    if (!el || !el.dataset) return null;
    var raw = el.dataset.shelfId;
    if (!raw || raw === 'warehouse') return null;
    var n = Number(raw);
    return isNaN(n) ? null : n;
  }

  function bindSortableContainers(cabinetEl) {
    destroySortables();
    if (!sortableLib || !cabinetEl) return;

    var containers = Array.prototype.slice.call(
      cabinetEl.querySelectorAll('.vbs-books-row, .vbs-warehouse-grid')
    );

    for (var i = 0; i < containers.length; i++) {
      var containerEl = containers[i];
      var instance = sortableLib.create(containerEl, {
        group: 'vbs-books',
        draggable: '.vbs-spine, .vbs-warehouse-card',
        animation: prefersReducedMotion() ? 0 : 220,
        easing: 'cubic-bezier(0.22, 1, 0.36, 1)',
        ghostClass: 'vbs-drag-ghost',
        chosenClass: 'vbs-drag-chosen',
        dragClass: 'vbs-drag-active',
        fallbackOnBody: true,
        swapThreshold: 0.65,
        delay: 180,
        delayOnTouchOnly: true,
        touchStartThreshold: 6,
        onStart: function () {
          isDraggingBook = true;
          document.body.classList.add('vbs-dragging');
        },
        onMove: function (evt) {
          var nextTier = evt.to && evt.to.closest ? evt.to.closest('.vbs-shelf-tier') : null;
          if (activeDropTierEl && activeDropTierEl !== nextTier) {
            activeDropTierEl.classList.remove('is-drop-target');
          }
          activeDropTierEl = nextTier;
          if (activeDropTierEl) {
            activeDropTierEl.classList.add('is-drop-target');
          }
          return true;
        },
        onEnd: function (evt) {
          isDraggingBook = false;
          document.body.classList.remove('vbs-dragging');
          clearDrawerHoverAutoOpen();
          if (activeDropTierEl) {
            activeDropTierEl.classList.remove('is-drop-target');
            activeDropTierEl = null;
          }

          var itemEl = evt.item;
          var barcode = itemEl && itemEl.dataset ? itemEl.dataset.barcode : null;
          if (!barcode) return;

          var fromShelfId = parseContainerShelfId(evt.from);
          var toShelfId = parseContainerShelfId(evt.to);

          // Tính chỉ số đích chính xác theo các phần tử sách thực (bỏ qua placeholder rỗng nếu có)
          var destBookEls = Array.prototype.slice.call(
            evt.to.querySelectorAll('.vbs-spine, .vbs-warehouse-card')
          );
          var orderedBarcodes = [];
          var newIndex = -1;
          for (var j = 0; j < destBookEls.length; j++) {
            var code = destBookEls[j].dataset.barcode;
            if (code) {
              if (code === barcode) newIndex = orderedBarcodes.length;
              orderedBarcodes.push(code);
            }
          }
          if (newIndex < 0) newIndex = 0;

          if (fromShelfId === toShelfId) {
            var oldList = toShelfId === null
              ? state.warehouse
              : (findShelfById(toShelfId) ? findShelfById(toShelfId).books : []);
            var changed = oldList.length !== orderedBarcodes.length;
            if (!changed) {
              for (var k = 0; k < oldList.length; k++) {
                if (oldList[k].barcode !== orderedBarcodes[k]) {
                  changed = true;
                  break;
                }
              }
            }
            if (!changed) return;
            submitReorderBooksInContainer(toShelfId, orderedBarcodes, barcode);
          } else {
            // Khác nơi chứa: dựng lại đúng hình dạng (gáy trên kệ / bìa trong kho) qua state + render
            submitMoveBook(barcode, toShelfId, newIndex);
          }
        }
      });
      activeSortables.push(instance);
    }
  }

  // =========================================================================
  // Render toàn bộ sân khấu tủ sách
  // =========================================================================
  function renderNoBooksState() {
    var card = document.createElement('div');
    card.className = 'vbs-state-card';

    var iconWrap = document.createElement('div');
    iconWrap.className = 'vbs-state-icon';
    var svg = createSvgElement('svg', {
      viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor',
      'stroke-width': '1.8', 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true'
    });
    svg.appendChild(createSvgElement('path', { d: 'M4 19.5A2.5 2.5 0 0 1 6.5 17H20' }));
    svg.appendChild(createSvgElement('path', { d: 'M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15A2.5 2.5 0 0 1 6.5 2z' }));
    iconWrap.appendChild(svg);

    var h2 = document.createElement('h2');
    h2.textContent = 'Tủ sách của bạn đang chờ những cuốn sách đầu tiên';
    var p = document.createElement('p');
    p.textContent = 'Tủ sách ảo sẽ tự động đầy dần mỗi khi đơn hàng của bạn chuyển sang trạng thái hoàn tất. Hãy chọn cho mình một cuốn sách hay để bắt đầu!';

    var link = document.createElement('a');
    link.className = 'vbs-action-btn';
    link.setAttribute('href', storeUrl);
    link.textContent = 'Khám phá Cửa hàng';

    card.appendChild(iconWrap);
    card.appendChild(h2);
    card.appendChild(p);
    card.appendChild(link);
    return card;
  }

  function renderErrorState(message) {
    destroySortables();
    cleanupCabinetLampParallax();
    stageEl.textContent = '';
    stageEl.setAttribute('aria-busy', 'false');
    if (toolbarWrapEl) toolbarWrapEl.hidden = true;

    var card = document.createElement('div');
    card.className = 'vbs-state-card';

    var iconWrap = document.createElement('div');
    iconWrap.className = 'vbs-state-icon';
    var svg = createSvgElement('svg', {
      viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor',
      'stroke-width': '1.8', 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true'
    });
    svg.appendChild(createSvgElement('circle', { cx: '12', cy: '12', r: '10' }));
    svg.appendChild(createSvgElement('line', { x1: '12', y1: '8', x2: '12', y2: '12' }));
    svg.appendChild(createSvgElement('line', { x1: '12', y1: '16', x2: '12.01', y2: '16' }));
    iconWrap.appendChild(svg);

    var h2 = document.createElement('h2');
    h2.textContent = 'Không thể tải tủ sách lúc này';
    var p = document.createElement('p');
    p.textContent = message || 'Đã xảy ra lỗi khi kết nối tới máy chủ. Vui lòng thử lại sau giây lát.';

    var retryBtn = document.createElement('button');
    retryBtn.type = 'button';
    retryBtn.className = 'vbs-action-btn';
    retryBtn.textContent = 'Thử lại';
    retryBtn.addEventListener('click', loadBookshelf);

    card.appendChild(iconWrap);
    card.appendChild(h2);
    card.appendChild(p);
    card.appendChild(retryBtn);
    stageEl.appendChild(card);
  }

  function renderAfterStateChange(animateHeader) {
    renderBookshelf(state, !animateHeader);
    pendingRibbonAnim = { barcode: null, mode: null };
    if (!modalEl.hidden && activeModalBarcode) {
      var updatedLoc = findBookLocation(activeModalBarcode);
      if (updatedLoc) {
        syncModalProgressAndMeta(updatedLoc, true);
      }
      syncModalOrganizeControls(activeModalBarcode);
    }
  }

  function renderBookshelf(data, isUpdate) {
    renderHeader(data, Boolean(isUpdate));
    updateToolbarUI();

    var shelves = Array.isArray(data.shelves) ? data.shelves : [];
    var warehouse = Array.isArray(data.warehouse) ? data.warehouse : [];
    var totalBooks = Number(data.summary && data.summary.totalBooks) || 0;

    destroySortables();
    cleanupCabinetLampParallax();
    stageEl.textContent = '';
    stageEl.setAttribute('aria-busy', 'false');

    if (totalBooks === 0 && shelves.length === 0 && warehouse.length === 0) {
      stageEl.appendChild(renderNoBooksState());
      hasRenderedOnce = true;
      return;
    }

    var cabinet = document.createElement('div');
    cabinet.className = 'vbs-cabinet';

    var crown = document.createElement('div');
    crown.className = 'vbs-cabinet-crown';
    crown.setAttribute('aria-hidden', 'true');
    cabinet.appendChild(crown);

    if (!isLiteMode && !prefersReducedMotion()) {
      cabinet.appendChild(createDustLayer());
    }

    var stack = document.createElement('div');
    stack.className = 'vbs-shelves-stack';

    var tierEls = [];
    if (shelves.length === 0) {
      var noShelfBanner = document.createElement('div');
      noShelfBanner.className = 'vbs-no-shelves-banner';

      var h3 = document.createElement('h3');
      h3.textContent = 'Bạn chưa tạo kệ sách nào';
      var p = document.createElement('p');
      p.textContent = 'Tất cả sách bạn đã mua đang nằm gọn trong ngăn kéo kho bên dưới. Hãy tạo kệ đầu tiên để bày sách lên tủ gỗ.';

      var createBtn = document.createElement('button');
      createBtn.type = 'button';
      createBtn.className = 'vbs-preview-cta';
      createBtn.textContent = '+ Tạo kệ đầu tiên';
      createBtn.addEventListener('click', function () {
        toggleCreateShelfPanel(true);
        if (createShelfPanelEl && typeof createShelfPanelEl.scrollIntoView === 'function') {
          createShelfPanelEl.scrollIntoView({ behavior: prefersReducedMotion() ? 'auto' : 'smooth', block: 'nearest' });
        }
      });

      noShelfBanner.appendChild(h3);
      noShelfBanner.appendChild(p);
      noShelfBanner.appendChild(createBtn);
      stack.appendChild(noShelfBanner);
    } else {
      for (var i = 0; i < shelves.length; i++) {
        var tierEl = createShelfTier(shelves[i], i, shelves.length);
        tierEls.push(tierEl);
        stack.appendChild(tierEl);
      }
    }

    cabinet.appendChild(stack);
    var drawerOpenNow = hasRenderedOnce ? isDrawerOpen : (shelves.length === 0 && warehouse.length > 0);
    cabinet.appendChild(createWarehouseDrawer(warehouse, drawerOpenNow));
    stageEl.appendChild(cabinet);

    bindCabinetLampParallax(cabinet);
    bindSortableContainers(cabinet);
    setupTierEntryAnimations(cabinet, tierEls);
    hasRenderedOnce = true;
  }

  // =========================================================================
  // Modal 3D Pointer Tilt + FLIP Flight + Điều khiển chuyển kệ không cần kéo-thả
  // =========================================================================
  function enableModalCoverTilt() {
    disableModalCoverTilt();
    if (!isFinePointer || prefersReducedMotion() || !modalCoverTiltEl || !modalCoverStageEl) return;

    var cachedRect = null;
    var quickRotX = canUseGsap() ? gsapLib.quickTo(modalCoverStageEl, 'rotationX', { duration: 0.28, ease: 'power3.out' }) : null;
    var quickRotY = canUseGsap() ? gsapLib.quickTo(modalCoverStageEl, 'rotationY', { duration: 0.28, ease: 'power3.out' }) : null;
    var quickShadowX = (canUseGsap() && coverShadowEl) ? gsapLib.quickTo(coverShadowEl, 'x', { duration: 0.3, ease: 'power3.out' }) : null;
    var quickShadowScale = (canUseGsap() && coverShadowEl) ? gsapLib.quickTo(coverShadowEl, 'scaleX', { duration: 0.3, ease: 'power3.out' }) : null;

    function onEnter() {
      cachedRect = modalCoverTiltEl.getBoundingClientRect();
      modalCoverStageEl.style.willChange = 'transform';
      if (coverGlareEl && canUseGsap()) gsapLib.to(coverGlareEl, { opacity: 0.85, duration: 0.22, overwrite: 'auto' });
      else if (coverGlareEl) coverGlareEl.style.opacity = '0.85';
    }
    function onMove(ev) {
      if (!cachedRect) cachedRect = modalCoverTiltEl.getBoundingClientRect();
      if (!cachedRect || cachedRect.width <= 0 || cachedRect.height <= 0) return;
      var rx = ((ev.clientX - cachedRect.left) / cachedRect.width) - 0.5;
      var ry = ((ev.clientY - cachedRect.top) / cachedRect.height) - 0.5;
      var degY = Math.max(-10, Math.min(10, rx * 20));
      var degX = Math.max(-10, Math.min(10, -ry * 20));

      if (quickRotX && quickRotY) { quickRotY(degY); quickRotX(degX); }
      else modalCoverStageEl.style.transform = 'rotateY(' + degY.toFixed(2) + 'deg) rotateX(' + degX.toFixed(2) + 'deg)';

      if (coverGlareEl) {
        coverGlareEl.style.setProperty('--glare-x', (rx * 70).toFixed(1) + 'px');
        coverGlareEl.style.setProperty('--glare-y', (ry * 90).toFixed(1) + 'px');
      }
      if (quickShadowX && quickShadowScale) {
        quickShadowX(-degY * 1.15);
        quickShadowScale(1 + Math.abs(degY) * 0.016);
      } else if (coverShadowEl) {
        coverShadowEl.style.transform = 'translate3d(' + (-degY * 1.15).toFixed(1) + 'px, 0, 0) scaleX(' + (1 + Math.abs(degY) * 0.016).toFixed(3) + ')';
      }
    }
    function onLeave() {
      cachedRect = null;
      if (quickRotX && quickRotY) { quickRotY(-8); quickRotX(0); }
      else modalCoverStageEl.style.transform = 'rotateY(-8deg) rotateX(0deg)';
      if (coverGlareEl && canUseGsap()) gsapLib.to(coverGlareEl, { opacity: 0, duration: 0.28, overwrite: 'auto' });
      else if (coverGlareEl) coverGlareEl.style.opacity = '0';
      if (quickShadowX && quickShadowScale) { quickShadowX(0); quickShadowScale(1); }
      else if (coverShadowEl) coverShadowEl.style.transform = 'translate3d(0, 0, 0) scaleX(1)';
      window.setTimeout(function () { if (modalCoverStageEl) modalCoverStageEl.style.willChange = ''; }, 320);
    }

    modalCoverTiltEl.addEventListener('pointerenter', onEnter);
    modalCoverTiltEl.addEventListener('pointermove', onMove);
    modalCoverTiltEl.addEventListener('pointerleave', onLeave);

    tiltCleanup = function () {
      modalCoverTiltEl.removeEventListener('pointerenter', onEnter);
      modalCoverTiltEl.removeEventListener('pointermove', onMove);
      modalCoverTiltEl.removeEventListener('pointerleave', onLeave);
      if (coverGlareEl) coverGlareEl.style.opacity = '0';
      if (modalCoverStageEl) modalCoverStageEl.style.willChange = '';
    };
  }

  function disableModalCoverTilt() {
    if (tiltCleanup) { tiltCleanup(); tiltCleanup = null; }
  }

  function removeFlyProxy() {
    if (activeFlyEl && activeFlyEl.parentNode) activeFlyEl.parentNode.removeChild(activeFlyEl);
    activeFlyEl = null;
  }

  function createFlyingBookProxy(book, destRect) {
    removeFlyProxy();
    var metrics = getBookVisualMetrics(book.barcode);

    var flyEl = document.createElement('div');
    flyEl.className = 'vbs-fly-book';
    flyEl.style.width = destRect.width + 'px';
    flyEl.style.height = destRect.height + 'px';
    flyEl.style.left = destRect.left + 'px';
    flyEl.style.top = destRect.top + 'px';
    flyEl.style.willChange = 'transform, opacity';

    var rotator = document.createElement('div');
    rotator.className = 'vbs-fly-rotator';
    rotator.style.willChange = 'transform';

    var spineFace = document.createElement('div');
    spineFace.className = 'vbs-fly-face vbs-fly-face-spine';
    spineFace.style.setProperty('--fly-color', metrics.color);
    var spineTitle = document.createElement('span');
    spineTitle.className = 'vbs-spine-title';
    spineTitle.textContent = book.name || '';
    spineFace.appendChild(spineTitle);

    var coverFace = document.createElement('div');
    coverFace.className = 'vbs-fly-face vbs-fly-face-cover';
    coverFace.appendChild(createBookCoverVisual(book, 'vbs-modal-cover-img', false));

    rotator.appendChild(spineFace);
    rotator.appendChild(coverFace);
    flyEl.appendChild(rotator);
    document.body.appendChild(flyEl);

    activeFlyEl = flyEl;
    return { flyEl: flyEl, rotator: rotator };
  }

  function syncModalOrganizeControls(barcode) {
    var loc = findBookLocation(barcode);
    if (!loc || !moveSelectEl) return;

    moveSelectEl.textContent = '';
    var warehouseOpt = document.createElement('option');
    warehouseOpt.value = 'warehouse';
    warehouseOpt.textContent = 'Kho sách đã mua';
    if (loc.shelfId === null) warehouseOpt.selected = true;
    moveSelectEl.appendChild(warehouseOpt);

    for (var i = 0; i < state.shelves.length; i++) {
      var s = state.shelves[i];
      if (s._optimistic) continue;
      var opt = document.createElement('option');
      opt.value = String(s.id);
      opt.textContent = s.name;
      if (loc.shelfId === s.id) opt.selected = true;
      moveSelectEl.appendChild(opt);
    }

    var isBusy = Boolean(savingBarcodes[barcode]);
    if (moveSubmitBtnEl) moveSubmitBtnEl.disabled = isBusy;
    if (shiftLeftBtnEl) shiftLeftBtnEl.disabled = isBusy || loc.index <= 0;
    if (shiftRightBtnEl) shiftRightBtnEl.disabled = isBusy || loc.index >= loc.list.length - 1;

    // Cập nhật vị trí hiện tại trong danh sách metadata
    var shelfLabel = loc.shelf ? loc.shelf.name : 'Kho sách đã mua (chưa xếp kệ)';
    var firstDd = modalMetaEl ? modalMetaEl.querySelector('dd') : null;
    if (firstDd) firstDd.textContent = shelfLabel;
  }

  if (moveSubmitBtnEl) {
    moveSubmitBtnEl.addEventListener('click', function () {
      if (!activeModalBarcode || !moveSelectEl) return;
      var loc = findBookLocation(activeModalBarcode);
      if (!loc) return;
      var val = moveSelectEl.value;
      var targetShelfId = (val === 'warehouse') ? null : Number(val);
      if (targetShelfId === loc.shelfId) {
        showToast('Sách đã nằm sẵn tại vị trí này.', 'info');
        return;
      }
      moveSubmitBtnEl.disabled = true;
      submitMoveBook(activeModalBarcode, targetShelfId, null, function () {
        syncModalOrganizeControls(activeModalBarcode);
      });
    });
  }

  function handleModalShift(delta) {
    if (!activeModalBarcode) return;
    var loc = findBookLocation(activeModalBarcode);
    if (!loc) return;
    var nextIdx = loc.index + delta;
    if (nextIdx < 0 || nextIdx >= loc.list.length) return;

    var barcodes = [];
    for (var i = 0; i < loc.list.length; i++) {
      barcodes.push(loc.list[i].barcode);
    }
    var temp = barcodes[loc.index];
    barcodes[loc.index] = barcodes[nextIdx];
    barcodes[nextIdx] = temp;

    submitReorderBooksInContainer(loc.shelfId, barcodes, activeModalBarcode, function () {
      syncModalOrganizeControls(activeModalBarcode);
    });
  }

  if (shiftLeftBtnEl) shiftLeftBtnEl.addEventListener('click', function () { handleModalShift(-1); });
  if (shiftRightBtnEl) shiftRightBtnEl.addEventListener('click', function () { handleModalShift(1); });

  // =========================================================================
  // Cập nhật tiến độ đọc (UC10.2): xem trước tức thì, debounce bàn phím, gộp yêu cầu
  // =========================================================================
  function syncModalBadgesForBook(book, previewPct) {
    if (!modalBadgesEl) return;
    var pct = clampPercent(previewPct !== undefined ? previewPct : book.progressPercent);
    var status = pct === 0 ? 'NOT_STARTED' : (pct === 100 ? 'FINISHED' : 'READING');

    modalBadgesEl.textContent = '';
    var statusPill = document.createElement('span');
    statusPill.className = 'vbs-pill ' + (
      status === 'FINISHED' ? 'vbs-pill-finished'
        : (status === 'READING' ? 'vbs-pill-reading' : 'vbs-pill-not-started')
    );
    statusPill.textContent = STATUS_LABELS[status] || status;
    modalBadgesEl.appendChild(statusPill);

    if (book.isConsigned) {
      var usedPill = document.createElement('span');
      usedPill.className = 'vbs-pill vbs-pill-used';
      usedPill.textContent = 'Sách cũ';
      modalBadgesEl.appendChild(usedPill);
    }
  }

  function syncModalMetaDates(loc) {
    if (!modalMetaEl || !loc) return;
    var book = loc.book;
    var shelfLabel = loc.shelf ? loc.shelf.name : 'Kho sách đã mua (chưa xếp kệ)';
    modalMetaEl.textContent = '';
    var metaEntries = [
      { label: 'Vị trí hiện tại', value: shelfLabel },
      { label: 'Mã sách', value: book.barcode || '—' },
      { label: 'Ngày bắt đầu đọc', value: formatVietnamDate(book.startedAt) },
      { label: 'Ngày hoàn thành', value: formatVietnamDate(book.finishedAt) }
    ];
    for (var i = 0; i < metaEntries.length; i++) {
      var box = document.createElement('div');
      box.className = 'vbs-modal-meta-item';
      var dt = document.createElement('dt');
      dt.textContent = metaEntries[i].label;
      var dd = document.createElement('dd');
      dd.textContent = metaEntries[i].value;
      box.appendChild(dt);
      box.appendChild(dd);
      modalMetaEl.appendChild(box);
    }
  }

  function previewBookProgressOnShelfDom(barcode, pct) {
    if (!barcode) return;
    var el = stageEl.querySelector('[data-barcode="' + cssEscapeAttr(barcode) + '"]');
    if (!el) return;
    el.style.setProperty('--vbs-progress-ratio', String(pct / 100));
    if (el.classList.contains('vbs-spine')) {
      var track = el.querySelector('.vbs-spine-progress');
      if (pct > 0 && pct < 100) {
        if (!track) {
          track = document.createElement('span');
          track.className = 'vbs-spine-progress';
          track.setAttribute('aria-hidden', 'true');
          var fill = document.createElement('span');
          fill.className = 'vbs-spine-progress-fill';
          track.appendChild(fill);
          el.appendChild(track);
        }
        track.style.opacity = '1';
      } else if (track) {
        track.style.opacity = '0';
      }
    }
  }

  function applyProgressVisualUI(pct, book, animateBar) {
    var cleanPct = clampPercent(pct);
    var valueText = cleanPct + ' phần trăm';
    if (modalPercentEl) modalPercentEl.textContent = cleanPct + '%';
    if (modalProgressBoxEl) modalProgressBoxEl.classList.toggle('is-finished', cleanPct === 100);
    if (modalProgressBarEl) {
      modalProgressBarEl.setAttribute('aria-valuenow', String(cleanPct));
      modalProgressBarEl.setAttribute('aria-valuetext', valueText);
    }
    if (modalProgressFillEl) {
      modalProgressFillEl.classList.toggle('is-finished', cleanPct === 100);
      if (animateBar !== false) {
        modalProgressFillEl.style.transform = 'scaleX(' + (cleanPct / 100) + ')';
      }
    }
    if (progressSliderEl) {
      progressSliderEl.value = String(cleanPct);
      progressSliderEl.setAttribute('aria-valuetext', valueText);
      progressSliderEl.style.setProperty('--vbs-slider-pct', cleanPct + '%');
    }
    if (progressDecBtnEl) progressDecBtnEl.disabled = cleanPct <= 0;
    if (progressIncBtnEl) progressIncBtnEl.disabled = cleanPct >= 100;

    if (modalProgressBoxEl) {
      var presetBtns = modalProgressBoxEl.querySelectorAll('[data-progress-preset]');
      for (var i = 0; i < presetBtns.length; i++) {
        var pv = parseInt(presetBtns[i].getAttribute('data-progress-preset'), 10);
        presetBtns[i].classList.toggle('is-active', pv === cleanPct);
      }
    }
    if (book) {
      syncModalBadgesForBook(book, cleanPct);
    }
  }

  function syncModalProgressAndMeta(loc, updateBarTransform) {
    if (!loc) return;
    var book = loc.book;
    var pct = clampPercent(book.progressPercent);
    applyProgressVisualUI(pct, book, updateBarTransform);
    syncModalMetaDates(loc);
    if (progressSavingNoteEl) {
      progressSavingNoteEl.hidden = !Boolean(savingBarcodes[book.barcode]);
    }
  }

  function clearProgressDebounce() {
    if (progressDebounceTimerId !== null) {
      window.clearTimeout(progressDebounceTimerId);
      progressDebounceTimerId = null;
    }
    pendingDebouncedProgress = null;
  }

  function flushPendingProgressDebounce() {
    if (!pendingDebouncedProgress) return;
    var pending = pendingDebouncedProgress;
    clearProgressDebounce();
    commitProgressChange(pending.barcode, pending.percent);
  }

  function scheduleDebouncedProgressCommit(barcode, percent) {
    if (progressDebounceTimerId !== null) {
      window.clearTimeout(progressDebounceTimerId);
    }
    pendingDebouncedProgress = { barcode: barcode, percent: percent };
    progressDebounceTimerId = window.setTimeout(function () {
      var pending = pendingDebouncedProgress;
      clearProgressDebounce();
      if (pending) {
        commitProgressChange(pending.barcode, pending.percent);
      }
    }, 400);
  }

  function commitProgressChange(barcode, rawPercent) {
    if (!barcode) return;
    var targetPercent = clampPercent(rawPercent);
    var loc = findBookLocation(barcode);
    if (!loc) return;

    // Tránh gửi yêu cầu thừa nếu giá trị đã khớp với dữ liệu đã lưu và không có lệnh chờ
    var savedPct = clampPercent(loc.book.progressPercent);
    var hasPendingForBook = Boolean(savingBarcodes[barcode]);
    if (targetPercent === savedPct && !hasPendingForBook) {
      applyProgressVisualUI(savedPct, loc.book, true);
      return;
    }

    // Gộp yêu cầu trên cùng 1 cuốn: chỉ giá trị mới nhất thực sự gửi lên máy chủ
    var mySeq = ++progressSeqCounter;
    latestProgressSeqByBarcode[barcode] = mySeq;

    enqueueWrite({
      animateHeaderOnSuccess: true,
      skipOptimisticRender: true,
      shouldSkip: function () {
        return latestProgressSeqByBarcode[barcode] !== mySeq;
      },
      markSaving: function (saving) {
        if (saving) savingBarcodes[barcode] = true;
        else delete savingBarcodes[barcode];
        if (progressSavingNoteEl && activeModalBarcode === barcode) {
          progressSavingNoteEl.hidden = !saving;
        }
      },
      optimistic: function () {
        var curLoc = findBookLocation(barcode);
        if (curLoc) {
          curLoc.book.progressPercent = targetPercent;
          curLoc.book.status = targetPercent === 0 ? 'NOT_STARTED' : (targetPercent === 100 ? 'FINISHED' : 'READING');
        }
      },
      execute: function (prevSnap) {
        return postJsonApi('/api/bookshelf/progress', {
          action: 'update',
          barcode: barcode,
          percent: targetPercent
        }, 0, prevSnap);
      },
      reconcile: function (res, prevSnap) {
        if (!res || !res.item) return;
        var prevBook = null;
        if (prevSnap) {
          for (var s = 0; s < prevSnap.shelves.length && !prevBook; s++) {
            var sb = prevSnap.shelves[s].books || [];
            for (var i = 0; i < sb.length; i++) {
              if (sb[i].barcode === barcode) { prevBook = sb[i]; break; }
            }
          }
          if (!prevBook && Array.isArray(prevSnap.warehouse)) {
            for (var w = 0; w < prevSnap.warehouse.length; w++) {
              if (prevSnap.warehouse[w].barcode === barcode) { prevBook = prevSnap.warehouse[w]; break; }
            }
          }
        }

        var prevPct = prevBook ? clampPercent(prevBook.progressPercent) : 0;
        var nextPct = clampPercent(res.item.progressPercent);
        if (prevPct < 100 && nextPct === 100) {
          pendingRibbonAnim = { barcode: barcode, mode: 'drop' };
        } else if (prevPct === 100 && nextPct < 100) {
          pendingRibbonAnim = { barcode: barcode, mode: 'retract' };
        } else {
          pendingRibbonAnim = { barcode: null, mode: null };
        }

        var curLoc = findBookLocation(barcode);
        if (curLoc) {
          curLoc.list[curLoc.index] = res.item;
        }
        if (res.goal) {
          state.goal = res.goal;
          if (!res.goal.reached && goalCelebrationBannerEl) {
            goalCelebrationBannerEl.hidden = true;
          }
        }
        recomputeSummaryFromState();
      },
      afterSuccess: function (res) {
        var savedItem = (res && res.item) ? res.item : null;
        var savedValue = savedItem ? clampPercent(savedItem.progressPercent) : targetPercent;

        if (progressLiveStatusEl) {
          progressLiveStatusEl.textContent = 'Đã lưu tiến độ ' + savedValue + '%';
        }

        var celebratedBookNow = false;
        if (res && res.justFinished === true && savedItem && savedItem.barcode) {
          if (!celebratedFinishedBarcodes[savedItem.barcode]) {
            celebratedFinishedBarcodes[savedItem.barcode] = true;
            persistCelebrationMap('books', celebratedFinishedBarcodes);
            celebratedBookNow = true;
            fireJustFinishedCelebration(savedItem);
          }
        }

        var celebratedGoalNow = false;
        if (res && res.goalReached === true && res.goal && res.goal.targetBooks > 0) {
          var gKey = res.goal.year + ':' + res.goal.targetBooks;
          if (!celebratedGoalKeys[gKey]) {
            celebratedGoalKeys[gKey] = true;
            persistCelebrationMap('goals', celebratedGoalKeys);
            celebratedGoalNow = true;
            fireGoalReachedCelebration(res.goal);
          }
        }

        if (!celebratedBookNow && !celebratedGoalNow) {
          showToast('Đã lưu tiến độ ' + savedValue + '%.', 'success');
        }
      },
      onError: function (err, msg) {
        showToast(msg, 'error');
        if (progressLiveStatusEl) {
          progressLiveStatusEl.textContent = 'Không thể lưu tiến độ đọc.';
        }
      }
    });
  }

  function initProgressControls() {
    if (!progressSliderEl) return;

    function onSliderPreview(isFromKeyboard) {
      if (!activeModalBarcode) return;
      var loc = findBookLocation(activeModalBarcode);
      if (!loc) return;
      var val = clampPercent(progressSliderEl.value);
      applyProgressVisualUI(val, loc.book, true);
      previewBookProgressOnShelfDom(activeModalBarcode, val);
      if (isFromKeyboard) {
        scheduleDebouncedProgressCommit(activeModalBarcode, val);
      }
    }

    progressSliderEl.addEventListener('pointerdown', function () { sliderPointerDown = true; });
    progressSliderEl.addEventListener('mousedown', function () { sliderPointerDown = true; });
    progressSliderEl.addEventListener('touchstart', function () { sliderPointerDown = true; }, { passive: true });
    progressSliderEl.addEventListener('pointerup', function () {
      window.setTimeout(function () { sliderPointerDown = false; }, 0);
    });
    progressSliderEl.addEventListener('touchend', function () {
      window.setTimeout(function () { sliderPointerDown = false; }, 0);
    }, { passive: true });
    progressSliderEl.addEventListener('blur', function () { sliderPointerDown = false; });

    progressSliderEl.addEventListener('input', function () {
      onSliderPreview(!sliderPointerDown);
    });

    progressSliderEl.addEventListener('change', function () {
      sliderPointerDown = false;
      if (!activeModalBarcode) return;
      var val = clampPercent(progressSliderEl.value);
      clearProgressDebounce();
      commitProgressChange(activeModalBarcode, val);
    });

    function stepProgress(delta) {
      if (!activeModalBarcode) return;
      var loc = findBookLocation(activeModalBarcode);
      if (!loc) return;
      var nextVal = clampPercent(Number(progressSliderEl.value) + delta);
      applyProgressVisualUI(nextVal, loc.book, true);
      previewBookProgressOnShelfDom(activeModalBarcode, nextVal);
      scheduleDebouncedProgressCommit(activeModalBarcode, nextVal);
    }

    if (progressDecBtnEl) {
      progressDecBtnEl.addEventListener('click', function () { stepProgress(-5); });
    }
    if (progressIncBtnEl) {
      progressIncBtnEl.addEventListener('click', function () { stepProgress(5); });
    }

    if (modalProgressBoxEl) {
      var presets = modalProgressBoxEl.querySelectorAll('[data-progress-preset]');
      for (var i = 0; i < presets.length; i++) {
        presets[i].addEventListener('click', function (ev) {
          if (!activeModalBarcode) return;
          var loc = findBookLocation(activeModalBarcode);
          if (!loc) return;
          var pv = clampPercent(ev.currentTarget.getAttribute('data-progress-preset'));
          applyProgressVisualUI(pv, loc.book, true);
          previewBookProgressOnShelfDom(activeModalBarcode, pv);
          clearProgressDebounce();
          commitProgressChange(activeModalBarcode, pv);
        });
      }
    }
  }

  function populateModalContent(loc) {
    var book = loc.book;
    var pct = clampPercent(book.progressPercent);

    modalCoverStageEl.textContent = '';
    modalCoverStageEl.appendChild(createBookCoverVisual(book, 'vbs-modal-cover-img', false));

    modalTitleEl.textContent = book.name || 'Chưa có tiêu đề';
    modalAuthorEl.textContent = 'Tác giả: ' + (book.author || 'Đang cập nhật');

    syncModalProgressAndMeta(loc, false);
    modalProgressFillEl.style.transform = 'scaleX(0)';
    syncModalOrganizeControls(book.barcode);
    return pct;
  }

  function getFlightOriginElement(triggerEl, isSpine) {
    if (!triggerEl) return null;
    if (!isSpine) {
      var miniWrap = triggerEl.querySelector('.vbs-mini-cover-wrap');
      if (miniWrap) return miniWrap;
    }
    return triggerEl;
  }

  function openBookDetailModal(barcode, triggerEl, isSpine) {
    if (isModalTransitioning) return;
    var loc = findBookLocation(barcode);
    if (!loc) return;

    if (closeTimerId !== null) {
      window.clearTimeout(closeTimerId);
      closeTimerId = null;
    }
    if (activePulledEl && activePulledEl !== triggerEl) {
      activePulledEl.classList.remove('is-pulled');
      activePulledEl = null;
    }

    activeTriggerEl = triggerEl || null;
    activePulledEl = triggerEl || null;
    activeModalBarcode = barcode;

    var pct = populateModalContent(loc);
    var originEl = getFlightOriginElement(triggerEl, isSpine);
    var sourceRect = originEl ? originEl.getBoundingClientRect() : null;

    if (canUseFlip() && originEl && sourceRect && sourceRect.width > 0 && sourceRect.height > 0) {
      isModalTransitioning = true;
      var reveals = Array.prototype.slice.call(modalEl.querySelectorAll('.vbs-modal-reveal'));

      modalEl.hidden = false;
      modalEl.classList.add('is-visible');
      gsapLib.set(modalBackdropEl, { opacity: 0 });
      gsapLib.set(modalDialogEl, { opacity: 0, y: 0, scale: 1 });
      gsapLib.set(modalCoverStageEl, { opacity: 0, rotationY: -8, rotationX: 0 });
      gsapLib.set(reveals, { opacity: 0, x: 18 });

      var destRect = modalCoverStageEl.getBoundingClientRect();
      document.body.style.overflow = 'hidden';

      var proxy = createFlyingBookProxy(loc.book, destRect);
      flipLib.fit(proxy.flyEl, originEl, { scale: true });

      var startY = Number(gsapLib.getProperty(proxy.flyEl, 'y')) || 0;
      var startRotY = isSpine ? 0 : 158;
      gsapLib.set(proxy.rotator, { rotationY: startRotY });

      if (activePulledEl) activePulledEl.classList.add('is-pulled');

      var arcMidY = Math.min(startY, 0) - 42;
      var tl = gsapLib.timeline({
        onComplete: function () {
          gsapLib.set(modalCoverStageEl, { opacity: 1, rotationY: -8, rotationX: 0 });
          removeFlyProxy();
          isModalTransitioning = false;
          modalCloseEl.focus();
          enableModalCoverTilt();
        }
      });

      tl.to(proxy.flyEl, { y: startY - 18, rotation: isSpine ? -4 : -2, duration: 0.14, ease: 'power2.out' }, 0);
      tl.to(modalBackdropEl, { opacity: 1, duration: 0.34, ease: 'power2.out' }, 0.04);
      tl.to(proxy.flyEl, { x: 0, scaleX: 1, scaleY: 1, rotation: 0, duration: 0.58, ease: 'back.out(1.16)' }, 0.12);
      tl.to(proxy.flyEl, {
        keyframes: [
          { y: arcMidY, duration: 0.24, ease: 'power2.out' },
          { y: 0, duration: 0.34, ease: 'back.out(1.3)' }
        ]
      }, 0.12);
      tl.to(proxy.rotator, { rotationY: 172, duration: 0.54, ease: 'power3.inOut' }, 0.14);
      tl.fromTo(modalDialogEl, { opacity: 0, y: 16, scale: 0.96 }, {
        opacity: 1, y: 0, scale: 1, duration: 0.34, ease: 'power3.out', clearProps: 'willChange'
      }, 0.2);
      tl.to(reveals, { opacity: 1, x: 0, duration: 0.32, stagger: 0.06, ease: 'power2.out', clearProps: 'transform' }, 0.28);
      tl.to(modalProgressFillEl, { scaleX: pct / 100, duration: 0.44, ease: 'power3.out' }, 0.38);
      return;
    }

    if (activePulledEl) activePulledEl.classList.add('is-pulled');
    modalEl.hidden = false;
    document.body.style.overflow = 'hidden';

    if (canUseGsap()) {
      gsapLib.set(modalBackdropEl, { opacity: 1 });
      gsapLib.set(modalDialogEl, { opacity: 1, y: 0, scale: 1 });
      gsapLib.set(modalCoverStageEl, { opacity: 1, rotationY: -8, rotationX: 0 });
      gsapLib.set(modalEl.querySelectorAll('.vbs-modal-reveal'), { opacity: 1, x: 0 });
    }

    window.requestAnimationFrame(function () {
      window.requestAnimationFrame(function () {
        modalEl.classList.add('is-visible');
        modalProgressFillEl.style.transform = 'scaleX(' + (pct / 100) + ')';
        modalCloseEl.focus();
        enableModalCoverTilt();
      });
    });
  }

  function closeBookDetailModal() {
    if (modalEl.hidden || isModalTransitioning) return;
    flushPendingProgressDebounce();
    sliderPointerDown = false;
    disableModalCoverTilt();

    var barcode = activeModalBarcode;
    var loc = barcode ? findBookLocation(barcode) : null;
    // Tìm lại phần tử hiện tại trên DOM (phòng trường hợp sách vừa được chuyển sang kệ khác trong modal!)
    var currentBookEl = barcode ? stageEl.querySelector('[data-barcode="' + cssEscapeAttr(barcode) + '"]') : null;
    var targetBtn = currentBookEl || activeTriggerEl;
    var isTargetSpine = Boolean(targetBtn && targetBtn.classList && targetBtn.classList.contains('vbs-spine'));
    var originEl = getFlightOriginElement(targetBtn, isTargetSpine);
    var targetRect = (originEl && document.body.contains(originEl)) ? originEl.getBoundingClientRect() : null;
    var isTargetOnScreen = Boolean(
      targetRect && targetRect.width > 0 && targetRect.height > 0
      && targetRect.bottom > 0 && targetRect.top < window.innerHeight
    );

    if (canUseFlip() && loc && originEl && isTargetOnScreen) {
      isModalTransitioning = true;
      var restTiltVal = isTargetSpine ? (parseFloat(targetBtn.dataset.restTilt || '0') || 0) : 0;
      if (targetBtn) gsapLib.set(targetBtn, { x: 0, y: 0, scale: 1, rotation: restTiltVal });

      var currentCoverRect = modalCoverStageEl.getBoundingClientRect();
      var proxy = createFlyingBookProxy(loc.book, currentCoverRect);
      gsapLib.set(proxy.rotator, { rotationY: 172 });
      gsapLib.set(modalCoverStageEl, { opacity: 0 });

      var fitVars = flipLib.fit(proxy.flyEl, originEl, { scale: true, getVars: true });
      var endX = Number(fitVars.x) || 0;
      var endY = Number(fitVars.y) || 0;
      var endScaleX = fitVars.scaleX !== undefined ? fitVars.scaleX : 1;
      var endScaleY = fitVars.scaleY !== undefined ? fitVars.scaleY : 1;
      var endRot = fitVars.rotation !== undefined ? fitVars.rotation : restTiltVal;
      var arcMidY = Math.min(0, endY) - 36;

      var tl = gsapLib.timeline({
        onComplete: function () {
          removeFlyProxy();
          modalEl.classList.remove('is-visible');
          modalEl.hidden = true;
          document.body.style.overflow = '';
          gsapLib.set([modalBackdropEl, modalDialogEl, modalCoverStageEl], { clearProps: 'transform,opacity' });
          gsapLib.set(modalEl.querySelectorAll('.vbs-modal-reveal'), { clearProps: 'transform,opacity' });

          if (activePulledEl) activePulledEl.classList.remove('is-pulled');
          if (targetBtn) {
            targetBtn.classList.remove('is-pulled');
            gsapLib.fromTo(
              targetBtn,
              { y: -7, scale: 1.03, rotation: restTiltVal },
              { y: 0, scale: 1, rotation: restTiltVal, duration: 0.22, ease: 'back.out(2.4)', onComplete: clearWillChange(targetBtn) }
            );
            if (typeof targetBtn.focus === 'function') targetBtn.focus();
          }

          activePulledEl = null;
          activeModalBarcode = null;
          activeTriggerEl = null;
          isModalTransitioning = false;
        }
      });

      tl.to(modalDialogEl, { opacity: 0, y: 12, scale: 0.96, duration: 0.24, ease: 'power2.in' }, 0);
      tl.to(modalBackdropEl, { opacity: 0, duration: 0.34, ease: 'power2.inOut' }, 0.06);
      tl.to(proxy.flyEl, { x: endX, scaleX: endScaleX, scaleY: endScaleY, rotation: endRot, duration: 0.5, ease: 'power3.inOut' }, 0.04);
      tl.to(proxy.flyEl, {
        keyframes: [
          { y: arcMidY, duration: 0.2, ease: 'power2.out' },
          { y: endY, duration: 0.3, ease: 'power3.in' }
        ]
      }, 0.04);
      tl.to(proxy.rotator, { rotationY: isTargetSpine ? 0 : 164, duration: 0.46, ease: 'power3.inOut' }, 0.05);
      return;
    }

    modalEl.classList.remove('is-visible');
    document.body.style.overflow = '';
    if (activePulledEl) activePulledEl.classList.remove('is-pulled');
    activePulledEl = null;
    activeModalBarcode = null;

    var finishClose = function () {
      modalEl.hidden = true;
      closeTimerId = null;
      if (targetBtn && typeof targetBtn.focus === 'function') targetBtn.focus();
      activeTriggerEl = null;
    };

    if (prefersReducedMotion()) finishClose();
    else closeTimerId = window.setTimeout(finishClose, 240);
  }

  function getFocusableElements(container) {
    return Array.prototype.slice.call(
      container.querySelectorAll('a[href], button:not([disabled]), select:not([disabled]), input:not([disabled]), [tabindex]:not([tabindex="-1"])')
    ).filter(function (el) { return el.offsetParent !== null; });
  }

  modalCloseEl.addEventListener('click', closeBookDetailModal);
  modalBackdropEl.addEventListener('click', closeBookDetailModal);

  function trapFocusInDialog(ev, dialogEl) {
    var focusables = getFocusableElements(dialogEl);
    if (focusables.length === 0) {
      ev.preventDefault();
      dialogEl.focus();
      return;
    }
    var first = focusables[0];
    var last = focusables[focusables.length - 1];
    if (ev.shiftKey) {
      if (document.activeElement === first || !dialogEl.contains(document.activeElement)) {
        ev.preventDefault();
        last.focus();
      }
    } else {
      if (document.activeElement === last || !dialogEl.contains(document.activeElement)) {
        ev.preventDefault();
        first.focus();
      }
    }
  }

  document.addEventListener('keydown', function (ev) {
    if (!confirmModalEl.hidden) {
      if (ev.key === 'Escape') {
        ev.preventDefault();
        closeConfirmDeleteModal();
      } else if (ev.key === 'Tab') {
        trapFocusInDialog(ev, confirmDialogEl);
      }
      return;
    }
    if (modalEl.hidden) return;
    if (ev.key === 'Escape') {
      ev.preventDefault();
      closeBookDetailModal();
      return;
    }
    if (ev.key === 'Tab') {
      trapFocusInDialog(ev, modalDialogEl);
    }
  });

  // =========================================================================
  // Bộ dữ liệu minh họa (?mock=1, ?mock=1&n=200, ?mock=1&fail=1)
  // =========================================================================
  function buildDefaultMockData() {
    var shelves = [
      {
        id: 1, name: 'Văn học & Kinh điển', sortOrder: 0, woodTheme: 'walnut',
        books: [
          { barcode: 'MOCK-VH-001', name: 'Nhà Giả Kim — Phiên Bản Kỷ Niệm Đặc Biệt Có Minh Họa Màu', author: 'Paulo Coelho', imageUrl: '', isConsigned: false, progressPercent: 100, status: 'FINISHED', shelfId: 1, position: 0, startedAt: '2026-01-08T20:15:00+07:00', finishedAt: '2026-01-19T22:10:00+07:00' },
          { barcode: 'MOCK-VH-002', name: 'Đất Rừng Phương Nam — Tuyển Tập Văn Học Thiếu Nhi Kinh Điển', author: 'Đoàn Giỏi', imageUrl: '', isConsigned: false, progressPercent: 100, status: 'FINISHED', shelfId: 1, position: 1, startedAt: '2026-02-02T19:00:00+07:00', finishedAt: '2026-02-14T21:45:00+07:00' },
          { barcode: 'MOCK-VH-003', name: 'Số Đỏ', author: 'Vũ Trọng Phụng', imageUrl: '', isConsigned: false, progressPercent: 72, status: 'READING', shelfId: 1, position: 2, startedAt: '2026-05-11T08:30:00+07:00', finishedAt: null },
          { barcode: 'MOCK-VH-004', name: 'Cho Tôi Xin Một Vé Đi Tuổi Thơ', author: 'Nguyễn Nhật Ánh', imageUrl: '', isConsigned: false, progressPercent: 100, status: 'FINISHED', shelfId: 1, position: 3, startedAt: '2026-03-03T14:00:00+07:00', finishedAt: '2026-03-11T23:05:00+07:00' },
          { barcode: 'MOCK-VH-005', name: 'Hoàng Tử Bé', author: 'Antoine de Saint-Exupéry', imageUrl: '', isConsigned: false, progressPercent: 40, status: 'READING', shelfId: 1, position: 4, startedAt: '2026-06-01T21:00:00+07:00', finishedAt: null },
          { barcode: 'MOCK-VH-006', name: 'Rừng Na Uy', author: 'Haruki Murakami', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: 1, position: 5, startedAt: null, finishedAt: null },
          { barcode: 'MOCK-VH-007', name: 'Trăm Năm Cô Đơn', author: 'Gabriel García Márquez', imageUrl: '', isConsigned: false, progressPercent: 18, status: 'READING', shelfId: 1, position: 6, startedAt: '2026-06-10T19:40:00+07:00', finishedAt: null },
          { barcode: 'MOCK-VH-008', name: 'Bắt Trẻ Đồng Xanh', author: 'J. D. Salinger', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: 1, position: 7, startedAt: null, finishedAt: null },
          { barcode: 'MOCK-VH-009', name: 'Kiêu Hãnh Và Định Kiến', author: 'Jane Austen', imageUrl: '', isConsigned: false, progressPercent: 64, status: 'READING', shelfId: 1, position: 8, startedAt: '2026-05-22T20:20:00+07:00', finishedAt: null }
        ]
      },
      {
        id: 2, name: 'Tư duy, Kỹ năng & Công nghệ', sortOrder: 1, woodTheme: 'oak',
        books: [
          { barcode: 'MOCK-TD-001', name: 'Tư Duy Nhanh Và Chậm: Hành Trình Khám Phá Hai Hệ Thống Nhận Thức', author: 'Daniel Kahneman', imageUrl: '', isConsigned: false, progressPercent: 55, status: 'READING', shelfId: 2, position: 0, startedAt: '2026-04-04T09:15:00+07:00', finishedAt: null },
          { barcode: 'MOCK-TD-002', name: 'Atomic Habits — Thay Đổi Tí Hon Hiệu Quả Bất Ngờ', author: 'James Clear', imageUrl: '', isConsigned: false, progressPercent: 100, status: 'FINISHED', shelfId: 2, position: 1, startedAt: '2026-03-20T07:45:00+07:00', finishedAt: '2026-04-02T22:00:00+07:00' },
          { barcode: 'MOCK-TD-003', name: 'Clean Code — Mã Sạch Và Con Đường Trở Thành Lập Trình Viên Giỏi', author: 'Robert C. Martin', imageUrl: '', isConsigned: false, progressPercent: 85, status: 'READING', shelfId: 2, position: 2, startedAt: '2026-04-18T21:10:00+07:00', finishedAt: null },
          { barcode: 'MOCK-TD-004', name: 'Designing Data-Intensive Applications', author: 'Martin Kleppmann', imageUrl: '', isConsigned: false, progressPercent: 32, status: 'READING', shelfId: 2, position: 3, startedAt: '2026-05-29T20:00:00+07:00', finishedAt: null },
          { barcode: 'MOCK-TD-005', name: 'Đắc Nhân Tâm', author: 'Dale Carnegie', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: 2, position: 4, startedAt: null, finishedAt: null },
          { barcode: 'MOCK-TD-006', name: 'Lược Sử Loài Người — Sapiens', author: 'Yuval Noah Harari', imageUrl: '', isConsigned: false, progressPercent: 100, status: 'FINISHED', shelfId: 2, position: 5, startedAt: '2026-05-01T10:00:00+07:00', finishedAt: '2026-05-28T21:30:00+07:00' },
          { barcode: 'MOCK-TD-007', name: 'Tâm Lý Học Về Tiền', author: 'Morgan Housel', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: 2, position: 6, startedAt: null, finishedAt: null },
          { barcode: 'MOCK-TD-008', name: 'Deep Work — Làm Ra Làm, Chơi Ra Chơi', author: 'Cal Newport', imageUrl: '', isConsigned: false, progressPercent: 25, status: 'READING', shelfId: 2, position: 7, startedAt: '2026-06-09T06:50:00+07:00', finishedAt: null }
        ]
      },
      {
        id: 3, name: 'Sách cũ sưu tầm & Đọc chậm', sortOrder: 2, woodTheme: 'mahogany',
        books: [
          { barcode: 'UB-101', name: 'Dế Mèn Phiêu Lưu Ký (Ấn Bản Cũ 2016)', author: 'Tô Hoài', imageUrl: '', isConsigned: true, progressPercent: 90, status: 'READING', shelfId: 3, position: 0, startedAt: '2026-06-02T15:30:00+07:00', finishedAt: null },
          { barcode: 'UB-204', name: 'Cà Phê Cùng Tony — Bản Ký Gửi Giữ Gìn Như Mới', author: 'Tony Buổi Sáng', imageUrl: '', isConsigned: true, progressPercent: 45, status: 'READING', shelfId: 3, position: 1, startedAt: '2026-06-06T08:00:00+07:00', finishedAt: null },
          { barcode: 'MOCK-SC-003', name: 'Cây Cam Ngọt Của Tôi', author: 'José Mauro de Vasconcelos', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: 3, position: 2, startedAt: null, finishedAt: null },
          { barcode: 'MOCK-SC-004', name: 'Những Tấm Lòng Cao Cả', author: 'Edmondo De Amicis', imageUrl: '', isConsigned: false, progressPercent: 12, status: 'READING', shelfId: 3, position: 3, startedAt: '2026-06-12T22:15:00+07:00', finishedAt: null },
          { barcode: 'MOCK-SC-005', name: 'Muôn Kiếp Nhân Sinh', author: 'Nguyên Phong', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: 3, position: 4, startedAt: null, finishedAt: null },
          { barcode: 'MOCK-SC-006', name: 'Trên Đường Băng', author: 'Tony Buổi Sáng', imageUrl: '', isConsigned: false, progressPercent: 60, status: 'READING', shelfId: 3, position: 5, startedAt: '2026-05-19T18:20:00+07:00', finishedAt: null },
          { barcode: 'MOCK-SC-007', name: 'Bố Già', author: 'Mario Puzo', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: 3, position: 6, startedAt: null, finishedAt: null }
        ]
      }
    ];
    var warehouse = [
      { barcode: 'MOCK-KH-001', name: 'Dune — Xứ Cát (Tập 1)', author: 'Frank Herbert', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: null, position: 0, startedAt: null, finishedAt: null },
      { barcode: 'MOCK-KH-002', name: 'Tội Ác Và Hình Phạt', author: 'Fyodor Dostoevsky', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: null, position: 1, startedAt: null, finishedAt: null },
      { barcode: 'UB-309', name: 'Mắt Biếc — Bản Sách Cũ Sưu Tầm', author: 'Nguyễn Nhật Ánh', imageUrl: '', isConsigned: true, progressPercent: 30, status: 'READING', shelfId: null, position: 2, startedAt: '2026-06-11T16:40:00+07:00', finishedAt: null },
      { barcode: 'MOCK-KH-004', name: 'Refactoring — Cải Tiến Thiết Kế Mã Nguồn Hiện Có', author: 'Martin Fowler', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: null, position: 3, startedAt: null, finishedAt: null },
      { barcode: 'MOCK-KH-005', name: 'Ông Già Và Biển Cả', author: 'Ernest Hemingway', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: null, position: 4, startedAt: null, finishedAt: null },
      { barcode: 'MOCK-KH-006', name: 'Nghệ Thuật Tinh Tế Của Việc Đếch Quan Tâm', author: 'Mark Manson', imageUrl: '', isConsigned: false, progressPercent: 0, status: 'NOT_STARTED', shelfId: null, position: 5, startedAt: null, finishedAt: null }
    ];
    return finalizeMockPayload(shelves, warehouse, 12);
  }

  function buildScaledMockData(totalCount) {
    var shelfNames = [
      'Văn học Việt Nam & Thế giới', 'Tư duy & Tâm lý học', 'Kỹ thuật Phần mềm & Khoa học',
      'Lịch sử & Triết học', 'Sách cũ ký gửi sưu tầm', 'Kinh tế & Tài chính cá nhân',
      'Tiểu thuyết Trinh thám', 'Nghệ thuật Sống', 'Tiểu sử & Hồi ký', 'Góc đọc cuối tuần'
    ];
    var titleSamples = [
      'Nhà Giả Kim — Bản Đặc Biệt', 'Đất Rừng Phương Nam', 'Tư Duy Nhanh Và Chậm',
      'Đắc Nhân Tâm', 'Sapiens: Lược Sử Loài Người', 'Mã Sạch Và Nghệ Thuật Lập Trình',
      'Cây Cam Ngọt Của Tôi', 'Rừng Na Uy', 'Cho Tôi Xin Một Vé Đi Tuổi Thơ',
      'Trăm Năm Cô Đơn', 'Hoàng Tử Bé', 'Mắt Biếc — Ký Ức Mùa Hè',
      'Dế Mèn Phiêu Lưu Ký', 'Tội Ác Và Hình Phạt', 'Bố Già', 'Dune — Xứ Cát'
    ];
    var authorSamples = [
      'Paulo Coelho', 'Đoàn Giỏi', 'Daniel Kahneman', 'Dale Carnegie',
      'Yuval Noah Harari', 'Robert C. Martin', 'Nguyễn Nhật Ánh',
      'Haruki Murakami', 'Tô Hoài', 'Fyodor Dostoevsky', 'Frank Herbert'
    ];
    var progressPool = [0, 0, 0, 15, 32, 48, 65, 84, 100, 100];

    var warehouseCount = Math.max(1, Math.min(24, Math.round(totalCount * 0.12)));
    var onShelvesCount = Math.max(0, totalCount - warehouseCount);
    var shelfCount = Math.max(1, Math.min(10, Math.ceil(onShelvesCount / 22)));
    var themesCycle = ['walnut', 'oak', 'mahogany', 'maple', 'espresso'];

    var shelves = [];
    for (var s = 0; s < shelfCount; s++) {
      shelves.push({ id: s + 1, name: shelfNames[s % shelfNames.length], sortOrder: s, woodTheme: themesCycle[s % themesCycle.length], books: [] });
    }
    for (var i = 0; i < onShelvesCount; i++) {
      var targetShelf = shelves[i % shelfCount];
      var isUsed = (i % 9 === 0);
      var pct = progressPool[i % progressPool.length];
      var st = pct === 0 ? 'NOT_STARTED' : (pct === 100 ? 'FINISHED' : 'READING');
      targetShelf.books.push({
        barcode: (isUsed ? 'UB-M-' : 'MOCK-N-') + (i + 1),
        name: titleSamples[i % titleSamples.length] + ' #' + (i + 1),
        author: authorSamples[i % authorSamples.length],
        imageUrl: '', isConsigned: isUsed, progressPercent: pct, status: st,
        shelfId: targetShelf.id, position: targetShelf.books.length,
        startedAt: pct > 0 ? '2026-03-10T09:00:00+07:00' : null,
        finishedAt: pct === 100 ? '2026-05-18T21:15:00+07:00' : null
      });
    }
    var warehouse = [];
    for (var w = 0; w < warehouseCount; w++) {
      var wUsed = (w % 5 === 0);
      var wPct = w % 4 === 0 ? 25 : 0;
      warehouse.push({
        barcode: (wUsed ? 'UB-KW-' : 'MOCK-KW-') + (w + 1),
        name: titleSamples[(w + 3) % titleSamples.length] + ' (Kho #' + (w + 1) + ')',
        author: authorSamples[(w + 2) % authorSamples.length],
        imageUrl: '', isConsigned: wUsed, progressPercent: wPct,
        status: wPct > 0 ? 'READING' : 'NOT_STARTED', shelfId: null, position: w,
        startedAt: wPct > 0 ? '2026-06-05T14:20:00+07:00' : null, finishedAt: null
      });
    }
    var goalTarget = Math.min(200, Math.max(12, Math.round(totalCount * 0.25)));
    return finalizeMockPayload(shelves, warehouse, goalTarget);
  }

  function finalizeMockPayload(shelves, warehouse, targetBooks) {
    var total = warehouse.length;
    var finished = 0;
    var reading = 0;
    var notStarted = 0;
    function tally(list) {
      for (var i = 0; i < list.length; i++) {
        var st = deriveStatus(list[i]);
        if (st === 'FINISHED') finished++;
        else if (st === 'READING') reading++;
        else notStarted++;
      }
    }
    for (var s = 0; s < shelves.length; s++) {
      total += shelves[s].books.length;
      tally(shelves[s].books);
    }
    tally(warehouse);

    var currentYear = getNowVietnamParts().year;
    return {
      csrfToken: '',
      shelves: shelves,
      warehouse: warehouse,
      goal: { year: currentYear, targetBooks: targetBooks, completedBooks: finished, reached: finished >= targetBooks },
      summary: { totalBooks: total, finishedBooks: finished, readingBooks: reading, notStartedBooks: notStarted },
      limits: {
        maxShelves: 12,
        maxShelfNameLength: 60,
        minGoalTarget: 1,
        maxGoalTarget: 200,
        allowedWoodThemes: WOOD_THEMES.slice()
      }
    };
  }

  function applyIncomingPayload(data) {
    state = {
      csrfToken: (data && data.csrfToken) || '',
      shelves: Array.isArray(data && data.shelves) ? data.shelves : [],
      warehouse: Array.isArray(data && data.warehouse) ? data.warehouse : [],
      goal: (data && data.goal) || { year: getNowVietnamParts().year, targetBooks: null, completedBooks: 0, reached: false },
      summary: (data && data.summary) || { totalBooks: 0, finishedBooks: 0, readingBooks: 0, notStartedBooks: 0 },
      limits: (data && data.limits) || {
        maxShelves: 12,
        maxShelfNameLength: 60,
        minGoalTarget: 1,
        maxGoalTarget: 200,
        allowedWoodThemes: WOOD_THEMES.slice()
      }
    };
    seedCelebrationMemoryFromState();
  }

  function refreshFromServerSilent() {
    if (isMockMode) return;
    fetch(contextPath + '/api/bookshelf/init', {
      method: 'GET',
      credentials: 'same-origin',
      headers: { Accept: 'application/json' }
    })
      .then(function (res) { return res.ok ? res.json() : null; })
      .then(function (data) {
        if (data) {
          applyIncomingPayload(data);
          renderAfterStateChange();
        }
      })
      .catch(function () { /* silent */ });
  }

  function loadBookshelf() {
    stageEl.setAttribute('aria-busy', 'true');

    if (isMockMode) {
      if (mockBannerEl) {
        mockBannerEl.hidden = false;
        var descEl = mockBannerEl.querySelector('.vbs-mock-desc');
        if (descEl) {
          var parts = [
            mockCountParam
              ? ('Đang xem trước giao diện tủ sách với ' + mockCountParam + ' sách minh họa')
              : 'Đang xem trước giao diện tủ sách bằng bộ dữ liệu mẫu'
          ];
          parts.push(isMockFailMode
            ? '(chế độ fail=1: mọi thao tác ghi sẽ giả lập lỗi để kiểm tra hoàn tác).'
            : '(mọi thao tác ghi được mô phỏng cục bộ, không gọi API/CSDL).');
          descEl.textContent = parts.join(' ');
        }
      }
      var mockPayload = mockCountParam ? buildScaledMockData(mockCountParam) : buildDefaultMockData();
      applyIncomingPayload(mockPayload);
      renderBookshelf(state, false);
      return;
    }

    if (mockBannerEl) mockBannerEl.hidden = true;

    fetch(contextPath + '/api/bookshelf/init', {
      method: 'GET',
      credentials: 'same-origin',
      headers: { Accept: 'application/json' }
    })
      .then(function (res) {
        if (res.status === 403) {
          window.location.href = contextPath + '/userlog';
          return null;
        }
        return res.json().then(function (body) {
          if (!res.ok) throw new Error((body && body.message) || 'Không thể tải dữ liệu tủ sách.');
          return body;
        });
      })
      .then(function (data) {
        if (data) {
          applyIncomingPayload(data);
          renderBookshelf(state, false);
        }
      })
      .catch(function (err) {
        renderErrorState(err && err.message ? err.message : 'Không thể kết nối tới máy chủ.');
      });
  }

  initCreateShelfForm();
  initGoalControls();
  initProgressControls();
  loadBookshelf();
})();
