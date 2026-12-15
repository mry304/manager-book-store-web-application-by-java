(function () {
  'use strict';

  // Câu hỏi gợi ý nhanh cho quản trị viên (có thể tùy chỉnh theo nhu cầu kinh doanh)
  var ADMIN_QUICK_QUESTIONS = [
    'Nên ưu tiên nhập bổ sung đầu sách nào trước?',
    'Những sách tồn chậm nào đang giam vốn nhiều nhất?',
    'Phân tích tỷ lệ hủy đơn và cơ cấu thanh toán kỳ này',
    'Những việc vận hành nào cần xử lý ngay hôm nay?'
  ];

  var DEFAULT_MAX_QUESTION_LENGTH = 500;
  var DEFAULT_MAX_HISTORY_TURNS = 6;
  var REQUEST_TIMEOUT_MS = 45000;
  var SVG_NS = 'http://www.w3.org/2000/svg';

  var APP_BASE_URL = resolveAppBaseUrl(document.currentScript);

  // CSRF token chỉ lưu trong biến bộ nhớ JS (không lưu vào storage)
  var csrfToken = '';
  var aiReady = false;
  var mockMode = false;
  var maxQuestionLength = DEFAULT_MAX_QUESTION_LENGTH;
  var maxHistoryTurns = DEFAULT_MAX_HISTORY_TURNS;

  var currentPeriod = {
    type: 'all',
    value: '',
    label: 'Toàn bộ thời gian'
  };

  var lastReportData = null;
  var qaHistory = [];
  var isGenerating = false;
  var isAsking = false;
  var cooldownRemaining = 0;
  var cooldownTimerId = null;
  var cooldownBaseMsg = '';
  var priceFormatter = createPriceFormatter();
  var ui = {};

  function resolveAppBaseUrl(currentScriptEl) {
    var src = '';
    if (currentScriptEl && currentScriptEl.src) {
      src = currentScriptEl.src;
    } else if (document.scripts) {
      for (var i = document.scripts.length - 1; i >= 0; i--) {
        var candidate = document.scripts[i] && document.scripts[i].src ? document.scripts[i].src : '';
        if (/(?:^|\/)js\/admin-ai-report\.js(?:[?#].*)?$/i.test(candidate)) {
          src = candidate;
          break;
        }
      }
    }
    if (!src) {
      return window.location.origin + '/';
    }
    try {
      var parsed = new URL(src, window.location.href);
      var cleanPath = parsed.pathname.replace(/\/js\/admin-ai-report\.js$/i, '/');
      if (cleanPath.charAt(cleanPath.length - 1) !== '/') {
        cleanPath += '/';
      }
      return parsed.origin + cleanPath;
    } catch (_) {
      return window.location.origin + '/';
    }
  }

  function buildUrl(path) {
    return APP_BASE_URL + path.replace(/^\/+/, '');
  }

  function createPriceFormatter() {
    try {
      if (typeof Intl !== 'undefined' && typeof Intl.NumberFormat === 'function') {
        return new Intl.NumberFormat('vi-VN');
      }
    } catch (_) {
    }
    return null;
  }

  function formatVnd(amount) {
    var num = Number(amount);
    if (!isFinite(num)) {
      return '0 đ';
    }
    var rounded = Math.round(num);
    return (priceFormatter ? priceFormatter.format(rounded) : String(rounded)) + ' đ';
  }

  function formatGeneratedTime(iso) {
    if (!iso) {
      return '';
    }
    var d = new Date(iso);
    if (isNaN(d.getTime())) {
      return '';
    }
    var hh = String(d.getHours()).padStart(2, '0');
    var mm = String(d.getMinutes()).padStart(2, '0');
    var dd = String(d.getDate()).padStart(2, '0');
    var mo = String(d.getMonth() + 1).padStart(2, '0');
    return hh + ':' + mm + ' ngày ' + dd + '/' + mo + '/' + d.getFullYear();
  }

  function createSvgIcon(paths) {
    var svg = document.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    svg.setAttribute('aria-hidden', 'true');
    for (var i = 0; i < paths.length; i++) {
      var def = paths[i];
      var el = document.createElementNS(SVG_NS, def.tag || 'path');
      var attrs = def.attrs || {};
      for (var k in attrs) {
        if (Object.prototype.hasOwnProperty.call(attrs, k)) {
          el.setAttribute(k, attrs[k]);
        }
      }
      svg.appendChild(el);
    }
    return svg;
  }

  function clearNode(node) {
    while (node.firstChild) {
      node.removeChild(node.firstChild);
    }
  }

  function parseJsonSafe(res) {
    return res.text().then(function (txt) {
      if (!txt) {
        return null;
      }
      try {
        return JSON.parse(txt);
      } catch (_) {
        return null;
      }
    });
  }

  function fetchWithTimeout(url, options, timeoutMs) {
    var controller = typeof AbortController === 'function' ? new AbortController() : null;
    var timer = null;
    var opts = {};
    for (var k in options) {
      if (Object.prototype.hasOwnProperty.call(options, k)) {
        opts[k] = options[k];
      }
    }
    if (controller) {
      opts.signal = controller.signal;
      timer = window.setTimeout(function () {
        controller.abort();
      }, timeoutMs);
    }
    return fetch(url, opts).finally(function () {
      if (timer !== null) {
        window.clearTimeout(timer);
      }
    });
  }

  function fetchInit() {
    return fetchWithTimeout(buildUrl('api/admin/ai-report/init'), {
      method: 'GET',
      credentials: 'same-origin',
      headers: { 'Accept': 'application/json' }
    }, 15000).then(function (res) {
      return parseJsonSafe(res).then(function (data) {
        return { status: res.status, data: data };
      });
    });
  }

  function postWithCsrfRetry(apiPath, payload, timeoutMs) {
    function sendOnce() {
      return fetchWithTimeout(buildUrl(apiPath), {
        method: 'POST',
        credentials: 'same-origin',
        headers: {
          'Content-Type': 'application/json; charset=UTF-8',
          'Accept': 'application/json',
          'X-CSRF-Token': csrfToken
        },
        body: JSON.stringify(payload)
      }, timeoutMs).then(function (res) {
        return parseJsonSafe(res).then(function (data) {
          return {
            status: res.status,
            data: data,
            retryAfter: res.headers ? res.headers.get('Retry-After') : null
          };
        });
      });
    }

    return sendOnce().then(function (res) {
      if (res.status !== 403) {
        return res;
      }
      return fetchInit().then(function (initRes) {
        if (initRes.status === 200 && initRes.data && typeof initRes.data.csrfToken === 'string' && initRes.data.csrfToken) {
          csrfToken = initRes.data.csrfToken;
          return sendOnce();
        }
        return { status: 403, data: initRes.data, retryAfter: null };
      }).catch(function () {
        return { status: 403, data: res.data, retryAfter: null };
      });
    });
  }

  function buildSectionDom(mount) {
    clearNode(mount);

    var card = document.createElement('section');
    card.className = 'ai-admin-card';
    card.setAttribute('aria-labelledby', 'ai-admin-section-title');

    // Header
    var header = document.createElement('div');
    header.className = 'ai-admin-header';

    var headerLeft = document.createElement('div');
    headerLeft.className = 'ai-admin-header-left';

    var iconBadge = document.createElement('div');
    iconBadge.className = 'ai-admin-icon-badge';
    iconBadge.appendChild(createSvgIcon([
      { tag: 'path', attrs: { d: 'M12 2L15.09 8.26L22 9.27L17 14.14L18.18 21.02L12 17.77L5.82 21.02L7 14.14L2 9.27L8.91 8.26L12 2Z' } }
    ]));

    var titleWrap = document.createElement('div');
    var titleEl = document.createElement('h3');
    titleEl.id = 'ai-admin-section-title';
    titleEl.className = 'ai-admin-title';
    titleEl.textContent = 'Báo cáo thông minh AI & Hỏi-đáp phân tích';

    var metaRow = document.createElement('div');
    metaRow.className = 'ai-admin-meta-row';

    var periodBadge = document.createElement('span');
    periodBadge.className = 'ai-admin-badge ai-admin-badge-period';
    periodBadge.textContent = 'Kỳ: ' + currentPeriod.label;

    var modeBadge = document.createElement('span');
    modeBadge.className = 'ai-admin-badge ai-admin-hidden';

    var cacheBadge = document.createElement('span');
    cacheBadge.className = 'ai-admin-badge ai-admin-badge-cached ai-admin-hidden';
    cacheBadge.textContent = 'Từ bộ nhớ đệm (10 phút)';

    metaRow.appendChild(periodBadge);
    metaRow.appendChild(modeBadge);
    metaRow.appendChild(cacheBadge);

    titleWrap.appendChild(titleEl);
    titleWrap.appendChild(metaRow);
    headerLeft.appendChild(iconBadge);
    headerLeft.appendChild(titleWrap);

    var headerActions = document.createElement('div');
    headerActions.className = 'ai-admin-header-actions';

    var generateBtn = document.createElement('button');
    generateBtn.type = 'button';
    generateBtn.className = 'ai-admin-btn ai-admin-btn-primary';
    generateBtn.textContent = 'Tạo báo cáo AI';

    var refreshBtn = document.createElement('button');
    refreshBtn.type = 'button';
    refreshBtn.className = 'ai-admin-btn ai-admin-btn-ghost ai-admin-hidden';
    refreshBtn.textContent = 'Phân tích lại';

    var copyBtn = document.createElement('button');
    copyBtn.type = 'button';
    copyBtn.className = 'ai-admin-btn ai-admin-btn-ghost ai-admin-hidden';
    copyBtn.textContent = 'Sao chép';

    var downloadBtn = document.createElement('button');
    downloadBtn.type = 'button';
    downloadBtn.className = 'ai-admin-btn ai-admin-btn-ghost ai-admin-hidden';
    downloadBtn.textContent = 'Tải báo cáo';

    var printBtn = document.createElement('button');
    printBtn.type = 'button';
    printBtn.className = 'ai-admin-btn ai-admin-btn-ghost ai-admin-hidden';
    printBtn.textContent = 'In / Lưu PDF';

    headerActions.appendChild(generateBtn);
    headerActions.appendChild(refreshBtn);
    headerActions.appendChild(copyBtn);
    headerActions.appendChild(downloadBtn);
    headerActions.appendChild(printBtn);

    header.appendChild(headerLeft);
    header.appendChild(headerActions);

    // Body
    var body = document.createElement('div');
    body.className = 'ai-admin-body';

    var statusBar = document.createElement('div');
    statusBar.className = 'ai-admin-status ai-admin-hidden';
    statusBar.setAttribute('role', 'status');
    statusBar.setAttribute('aria-live', 'polite');

    var spinner = document.createElement('span');
    spinner.className = 'ai-admin-spinner';
    spinner.setAttribute('aria-hidden', 'true');

    var statusText = document.createElement('span');
    statusText.textContent = 'Đang tổng hợp số liệu và phân tích...';
    statusBar.appendChild(spinner);
    statusBar.appendChild(statusText);

    var errorBar = document.createElement('div');
    errorBar.className = 'ai-admin-error ai-admin-hidden';
    errorBar.setAttribute('role', 'alert');

    var errorTextWrap = document.createElement('div');
    var errorCloseBtn = document.createElement('button');
    errorCloseBtn.type = 'button';
    errorCloseBtn.className = 'ai-admin-error-close';
    errorCloseBtn.setAttribute('aria-label', 'Đóng thông báo lỗi');
    errorCloseBtn.textContent = '\u00D7';
    errorBar.appendChild(errorTextWrap);
    errorBar.appendChild(errorCloseBtn);

    var grid = document.createElement('div');
    grid.className = 'ai-admin-grid';

    // Left: Report pane
    var reportPane = document.createElement('div');
    reportPane.className = 'ai-admin-report-pane';

    var placeholder = document.createElement('div');
    placeholder.className = 'ai-admin-placeholder';

    var phTitle = document.createElement('p');
    phTitle.className = 'ai-admin-placeholder-title';
    phTitle.textContent = 'Phân tích nhanh hiệu quả kinh doanh & cảnh báo vận hành';

    var phDesc = document.createElement('p');
    phDesc.className = 'ai-admin-placeholder-desc';
    phDesc.textContent = 'Nhấn "Tạo báo cáo AI" để tổng hợp nhận định tăng trưởng, cảnh báo đơn hàng/tồn kho/ký gửi và đề xuất hành động theo đúng kỳ đang lọc. Kết quả được lưu đệm 10 phút để tiết kiệm hạn mức AI.';

    placeholder.appendChild(phTitle);
    placeholder.appendChild(phDesc);

    var kpiStrip = document.createElement('div');
    kpiStrip.className = 'ai-admin-kpi-strip ai-admin-hidden';

    var alertsRow = document.createElement('div');
    alertsRow.className = 'ai-admin-alerts-row ai-admin-hidden';

    var reportOutput = document.createElement('div');
    reportOutput.className = 'ai-admin-report-output ai-admin-hidden';
    reportOutput.setAttribute('aria-live', 'polite');

    var reportFooter = document.createElement('div');
    reportFooter.className = 'ai-admin-report-footer ai-admin-hidden';

    reportPane.appendChild(placeholder);
    reportPane.appendChild(kpiStrip);
    reportPane.appendChild(alertsRow);
    reportPane.appendChild(reportOutput);
    reportPane.appendChild(reportFooter);

    // Right: Q&A pane
    var qaPane = document.createElement('div');
    qaPane.className = 'ai-admin-qa-pane';

    var qaHeader = document.createElement('div');
    qaHeader.className = 'ai-admin-qa-header';

    var qaTitle = document.createElement('h4');
    qaTitle.className = 'ai-admin-qa-title';
    qaTitle.textContent = 'Hỏi-đáp phân tích số liệu';

    var qaClearBtn = document.createElement('button');
    qaClearBtn.type = 'button';
    qaClearBtn.className = 'ai-admin-qa-clear';
    qaClearBtn.textContent = 'Làm mới Q&A';

    qaHeader.appendChild(qaTitle);
    qaHeader.appendChild(qaClearBtn);

    var qaLog = document.createElement('div');
    qaLog.className = 'ai-admin-qa-log';
    qaLog.setAttribute('aria-live', 'polite');

    var qaComposer = document.createElement('div');
    qaComposer.className = 'ai-admin-qa-composer';

    var qaInputRow = document.createElement('div');
    qaInputRow.className = 'ai-admin-qa-input-row';

    var qaInput = document.createElement('textarea');
    qaInput.className = 'ai-admin-qa-input';
    qaInput.setAttribute('rows', '1');
    qaInput.setAttribute('maxlength', String(maxQuestionLength));
    qaInput.setAttribute('placeholder', 'Hỏi AI về doanh thu, tồn kho, đơn hủy...');
    qaInput.setAttribute('aria-label', 'Nhập câu hỏi phân tích số liệu');

    var qaSendBtn = document.createElement('button');
    qaSendBtn.type = 'button';
    qaSendBtn.className = 'ai-admin-qa-send';
    qaSendBtn.textContent = 'Hỏi';

    qaInputRow.appendChild(qaInput);
    qaInputRow.appendChild(qaSendBtn);

    var qaMeta = document.createElement('div');
    qaMeta.className = 'ai-admin-qa-meta';

    var qaHint = document.createElement('span');
    qaHint.textContent = 'Enter gửi \u2022 Shift+Enter xuống dòng';

    var qaCounter = document.createElement('span');
    qaCounter.textContent = '0 / ' + maxQuestionLength;

    qaMeta.appendChild(qaHint);
    qaMeta.appendChild(qaCounter);
    qaComposer.appendChild(qaInputRow);
    qaComposer.appendChild(qaMeta);

    qaPane.appendChild(qaHeader);
    qaPane.appendChild(qaLog);
    qaPane.appendChild(qaComposer);

    grid.appendChild(reportPane);
    grid.appendChild(qaPane);

    body.appendChild(statusBar);
    body.appendChild(errorBar);
    body.appendChild(grid);

    var disclaimer = document.createElement('div');
    disclaimer.className = 'ai-admin-disclaimer';
    disclaimer.textContent = 'Báo cáo chỉ phân tích số liệu tổng hợp (không gửi thông tin cá nhân khách hàng). Các con số quyết toán chính thức đối chiếu theo bảng KPI và báo cáo đơn hàng.';

    card.appendChild(header);
    card.appendChild(body);
    card.appendChild(disclaimer);
    mount.appendChild(card);

    ui = {
      periodBadge: periodBadge,
      modeBadge: modeBadge,
      cacheBadge: cacheBadge,
      generateBtn: generateBtn,
      refreshBtn: refreshBtn,
      copyBtn: copyBtn,
      downloadBtn: downloadBtn,
      printBtn: printBtn,
      statusBar: statusBar,
      statusText: statusText,
      errorBar: errorBar,
      errorTextWrap: errorTextWrap,
      errorCloseBtn: errorCloseBtn,
      placeholder: placeholder,
      kpiStrip: kpiStrip,
      alertsRow: alertsRow,
      reportOutput: reportOutput,
      reportFooter: reportFooter,
      qaClearBtn: qaClearBtn,
      qaLog: qaLog,
      qaInput: qaInput,
      qaSendBtn: qaSendBtn,
      qaCounter: qaCounter
    };

    updateModeBadge();
    bindEvents();
    renderQaLog();
    updateControls();
  }

  function updateModeBadge() {
    if (!ui.modeBadge) {
      return;
    }
    ui.modeBadge.className = 'ai-admin-badge';
    if (mockMode) {
      ui.modeBadge.classList.add('ai-admin-badge-mock');
      ui.modeBadge.textContent = 'Chế độ giả lập';
    } else if (!aiReady) {
      ui.modeBadge.classList.add('ai-admin-badge-warn');
      ui.modeBadge.textContent = 'Chưa cấu hình AI';
    } else {
      ui.modeBadge.classList.add('ai-admin-hidden');
    }
  }

  function bindEvents() {
    ui.generateBtn.addEventListener('click', function () {
      requestReport(false);
    });

    ui.refreshBtn.addEventListener('click', function () {
      requestReport(true);
    });

    ui.copyBtn.addEventListener('click', copyReportToClipboard);
    ui.downloadBtn.addEventListener('click', downloadReportFile);
    ui.printBtn.addEventListener('click', printReportPdf);

    ui.errorCloseBtn.addEventListener('click', clearError);

    ui.qaClearBtn.addEventListener('click', function () {
      qaHistory = [];
      clearError();
      renderQaLog();
    });

    ui.qaSendBtn.addEventListener('click', function () {
      askQuestion(ui.qaInput.value, true);
    });

    ui.qaInput.addEventListener('input', function () {
      autoResizeQaInput();
      updateControls();
    });

    ui.qaInput.addEventListener('keydown', function (event) {
      if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
        event.preventDefault();
        askQuestion(ui.qaInput.value, true);
      }
    });

    window.addEventListener('adminPeriodChanged', function (event) {
      var detail = event && event.detail ? event.detail : null;
      if (!detail) {
        return;
      }
      currentPeriod = {
        type: detail.type || 'all',
        value: detail.value || '',
        label: detail.label || 'Toàn bộ thời gian'
      };
      ui.periodBadge.textContent = 'Kỳ: ' + currentPeriod.label;
      qaHistory = [];
      renderQaLog();
      // Đổi kỳ lọc -> giữ báo cáo cũ kèm chú thích hoặc để admin chủ động bấm Tạo báo cáo AI (không tự gọi tốn quota)
      ui.cacheBadge.classList.add('ai-admin-hidden');
    });

    window.addEventListener('afterprint', function () {
      document.body.classList.remove('ai-admin-printing');
    });
  }

  function autoResizeQaInput() {
    if (!ui.qaInput) {
      return;
    }
    ui.qaInput.style.height = 'auto';
    ui.qaInput.style.height = Math.max(38, Math.min(ui.qaInput.scrollHeight, 92)) + 'px';
  }

  function updateControls() {
    if (!ui.generateBtn) {
      return;
    }
    var busy = isGenerating || isAsking;
    var blocked = cooldownRemaining > 0;
    var disabledAction = !aiReady || busy || blocked;

    ui.generateBtn.disabled = disabledAction;
    ui.refreshBtn.disabled = disabledAction;

    if (blocked) {
      ui.generateBtn.textContent = 'Chờ ' + cooldownRemaining + 's';
    } else if (isGenerating) {
      ui.generateBtn.textContent = 'Đang tạo...';
    } else {
      ui.generateBtn.textContent = 'Tạo báo cáo AI';
    }

    var qVal = ui.qaInput.value || '';
    ui.qaCounter.textContent = qVal.length + ' / ' + maxQuestionLength;
    ui.qaSendBtn.disabled = disabledAction || qVal.trim().length === 0 || qVal.length > maxQuestionLength;
    ui.qaSendBtn.textContent = blocked ? (cooldownRemaining + 's') : (isAsking ? '...' : 'Hỏi');

    var chips = ui.qaLog.querySelectorAll('.ai-admin-qa-chip');
    for (var i = 0; i < chips.length; i++) {
      chips[i].disabled = disabledAction;
    }
  }

  function showStatus(text) {
    ui.statusText.textContent = text;
    ui.statusBar.classList.remove('ai-admin-hidden');
  }

  function hideStatus() {
    ui.statusBar.classList.add('ai-admin-hidden');
  }

  function showError(message, showLoginLink) {
    clearNode(ui.errorTextWrap);
    var span = document.createElement('span');
    span.textContent = message || 'Đã xảy ra lỗi. Vui lòng thử lại.';
    ui.errorTextWrap.appendChild(span);

    if (showLoginLink) {
      var link = document.createElement('a');
      link.className = 'ai-admin-error-link';
      link.setAttribute('href', buildUrl('SellerLogin.html'));
      link.textContent = 'Đăng nhập lại';
      ui.errorTextWrap.appendChild(link);
    }

    ui.errorBar.classList.remove('ai-admin-hidden');
  }

  function clearError() {
    clearNode(ui.errorTextWrap);
    ui.errorBar.classList.add('ai-admin-hidden');
  }

  function startCooldown(retryAfterHeader, baseMessage) {
    stopCooldown();
    var secs = parseInt(retryAfterHeader, 10);
    if (!isFinite(secs) || secs <= 0) {
      showError(baseMessage || 'Yêu cầu đang được xử lý hoặc quá nhanh. Vui lòng thử lại sau ít giây.', false);
      return;
    }
    cooldownRemaining = secs;
    cooldownBaseMsg = baseMessage || 'Đã đạt giới hạn tần suất gọi AI.';
    showError(cooldownBaseMsg + ' Vui lòng chờ ' + cooldownRemaining + ' giây.', false);
    updateControls();

    cooldownTimerId = window.setInterval(function () {
      cooldownRemaining -= 1;
      if (cooldownRemaining <= 0) {
        stopCooldown();
        clearError();
        updateControls();
        return;
      }
      showError(cooldownBaseMsg + ' Vui lòng chờ ' + cooldownRemaining + ' giây.', false);
      updateControls();
    }, 1000);
  }

  function stopCooldown() {
    if (cooldownTimerId !== null) {
      window.clearInterval(cooldownTimerId);
      cooldownTimerId = null;
    }
    cooldownRemaining = 0;
    cooldownBaseMsg = '';
  }

  function handleErrorResult(res) {
    var serverMsg = (res.data && typeof res.data.message === 'string' && res.data.message.trim())
      ? res.data.message.trim()
      : '';
    if (res.status === 429) {
      startCooldown(res.retryAfter, serverMsg || 'Bạn đang gửi yêu cầu quá nhanh.');
      return;
    }
    if (res.status === 403) {
      showError('Phiên quản trị đã hết hạn.', true);
      return;
    }
    if (res.status === 503) {
      showError(serverMsg || 'Dịch vụ AI tạm thời không sẵn sàng. Vui lòng thử lại sau.', false);
      return;
    }
    showError(serverMsg || 'Không thể xử lý yêu cầu phân tích lúc này. Vui lòng thử lại.', false);
  }

  function requestReport(forceRefresh) {
    if (!aiReady || isGenerating || isAsking || cooldownRemaining > 0) {
      return;
    }
    isGenerating = true;
    clearError();
    showStatus('Đang tổng hợp số liệu kỳ ' + currentPeriod.label + ' và phân tích...');
    updateControls();

    postWithCsrfRetry('api/admin/ai-report/generate', {
      filterType: currentPeriod.type,
      filterValue: currentPeriod.value,
      forceRefresh: !!forceRefresh
    }, REQUEST_TIMEOUT_MS).then(function (res) {
      if (res.status === 200 && res.data && typeof res.data.report === 'string') {
        lastReportData = res.data;
        renderReport(res.data);
        return;
      }
      handleErrorResult(res);
    }).catch(function (err) {
      if (err && err.name === 'AbortError') {
        showError('Yêu cầu phân tích quá thời gian chờ (45 giây). Vui lòng thử lại.', false);
      } else {
        showError('Lỗi kết nối tới máy chủ. Vui lòng kiểm tra mạng và thử lại.', false);
      }
    }).finally(function () {
      isGenerating = false;
      hideStatus();
      updateControls();
    });
  }

  function renderReport(data) {
    ui.placeholder.classList.add('ai-admin-hidden');
    ui.refreshBtn.classList.remove('ai-admin-hidden');
    ui.copyBtn.classList.remove('ai-admin-hidden');
    ui.downloadBtn.classList.remove('ai-admin-hidden');
    ui.printBtn.classList.remove('ai-admin-hidden');

    if (data.cached) {
      ui.cacheBadge.classList.remove('ai-admin-hidden');
    } else {
      ui.cacheBadge.classList.add('ai-admin-hidden');
    }

    if (data.periodLabel) {
      ui.periodBadge.textContent = 'Kỳ: ' + data.periodLabel;
    }

    // 1. KPI strip từ số liệu thật (snapshot)
    renderSnapshotStrip(data.snapshot);

    // 2. Nội dung báo cáo AI dựng bằng DOM an toàn (không innerHTML, tách 4 mục, xử lý **đậm** & gạch đầu dòng)
    renderStructuredReport(ui.reportOutput, data.report, !!data.truncated);
    ui.reportOutput.classList.remove('ai-admin-hidden');

    // 3. Chân báo cáo (thời gian tạo + trạng thái)
    clearNode(ui.reportFooter);
    var leftMeta = document.createElement('span');
    var timeLabel = formatGeneratedTime(data.generatedAt);
    leftMeta.textContent = 'Kỳ phân tích: ' + (data.periodLabel || currentPeriod.label)
      + (timeLabel ? ' \u2022 Tạo lúc ' + timeLabel : '');

    var rightMeta = document.createElement('span');
    rightMeta.textContent = data.mockMode
      ? 'Nguồn: Chế độ giả lập (0 token)'
      : (data.cached ? 'Nguồn: Bộ nhớ đệm (0 token)' : 'Nguồn: AI phân tích trực tiếp');

    ui.reportFooter.appendChild(leftMeta);
    ui.reportFooter.appendChild(rightMeta);
    ui.reportFooter.classList.remove('ai-admin-hidden');
  }

  /**
   * Chèn đoạn text có đánh dấu **in đậm** vào phần tử DOM bằng textContent + <strong> (KHÔNG dùng innerHTML).
   */
  function appendInlineBoldText(parent, text) {
    var str = String(text || '');
    var regex = /\*\*([^*]+)\*\*/g;
    var lastIndex = 0;
    var match;
    while ((match = regex.exec(str)) !== null) {
      if (match.index > lastIndex) {
        parent.appendChild(document.createTextNode(str.slice(lastIndex, match.index)));
      }
      var strong = document.createElement('strong');
      strong.className = 'ai-admin-strong';
      strong.textContent = match[1];
      parent.appendChild(strong);
      lastIndex = regex.lastIndex;
    }
    if (lastIndex < str.length) {
      parent.appendChild(document.createTextNode(str.slice(lastIndex)));
    }
  }

  /**
   * Dựng các đoạn văn bản và danh sách gạch đầu dòng bằng DOM thuần (an toàn XSS).
   */
  function appendRichBodyLines(container, lines) {
    var currentList = null;
    for (var i = 0; i < lines.length; i++) {
      var trimmed = lines[i].trim();
      if (!trimmed) {
        currentList = null;
        continue;
      }
      var bulletMatch = trimmed.match(/^(?:[-*\u2022])\s+(.+)$/);
      if (bulletMatch) {
        if (!currentList) {
          currentList = document.createElement('ul');
          currentList.className = 'ai-admin-section-list';
          container.appendChild(currentList);
        }
        var li = document.createElement('li');
        li.className = 'ai-admin-section-item';
        appendInlineBoldText(li, bulletMatch[1]);
        currentList.appendChild(li);
      } else {
        currentList = null;
        var p = document.createElement('p');
        p.className = 'ai-admin-section-para';
        appendInlineBoldText(p, trimmed);
        container.appendChild(p);
      }
    }
  }

  function cleanSectionTitle(rawTitle) {
    return String(rawTitle || '')
      .replace(/^#+\s*/, '')
      .replace(/\*\*/g, '')
      .replace(/:\s*$/, '')
      .trim();
  }

  function matchKnownSectionHeading(trimmedLine) {
    var numberedPattern = /^(?:#+\s*)?(?:\*\*)?(\d+)\.\s*(?:\*\*)?(.+?)(?:\*\*)?$/;
    var match = trimmedLine.match(numberedPattern);
    if (match && Number(match[1]) >= 1 && Number(match[1]) <= 6) {
      return { num: match[1], title: cleanSectionTitle(match[2]) };
    }

    var plain = cleanSectionTitle(trimmedLine);
    var lower = plain.toLowerCase();
    if (lower === 'tóm tắt điều hành') {
      return { num: '1', title: plain };
    }
    if (lower === 'điểm nổi bật & tăng trưởng' || lower === 'điểm nổi bật và tăng trưởng' || lower === 'điểm nổi bật') {
      return { num: '2', title: plain };
    }
    if (lower === 'cảnh báo rủi ro vận hành' || lower === 'cảnh báo rủi ro') {
      return { num: '3', title: plain };
    }
    if (lower === 'đề xuất hành động ưu tiên' || lower === 'đề xuất hành động') {
      return { num: '4', title: plain };
    }
    return null;
  }

  /**
   * Tách báo cáo AI thành các thẻ mục (1..4) dễ đọc; vẫn hoạt động tốt kể cả khi AI sinh tiêu đề dạng markdown hoặc bỏ số thứ tự.
   */
  function renderStructuredReport(container, rawText, truncated) {
    clearNode(container);
    var normalized = String(rawText || '').replace(/\r\n/g, '\n').replace(/\r/g, '\n').trim();
    if (!normalized) {
      return;
    }

    var lines = normalized.split('\n');
    var mockBannerText = '';
    var startIdx = 0;
    if (lines.length > 0 && /^\[Chế độ giả lập/i.test(lines[0].trim())) {
      mockBannerText = lines[0].trim();
      startIdx = 1;
    }

    if (mockBannerText) {
      var mockNote = document.createElement('div');
      mockNote.className = 'ai-admin-mock-note';
      mockNote.textContent = mockBannerText;
      container.appendChild(mockNote);
    }

    var sections = [];
    var current = null;
    var preamble = [];
    var loneNumberPattern = /^\d+\.?$/;

    for (var i = startIdx; i < lines.length; i++) {
      var line = lines[i];
      var trimmed = line.trim();
      if (!trimmed) {
        if (current) {
          current.lines.push('');
        }
        continue;
      }
      // Bỏ qua số mục trơ trọi ở cuối khi phản hồi bị cắt ngang (ví dụ chỉ có "2")
      if (loneNumberPattern.test(trimmed) && i >= lines.length - 2) {
        truncated = true;
        continue;
      }
      var heading = matchKnownSectionHeading(trimmed);
      if (heading) {
        current = { num: heading.num, title: heading.title, lines: [] };
        sections.push(current);
      } else if (current) {
        current.lines.push(line);
      } else {
        preamble.push(line);
      }
    }

    if (sections.length === 0) {
      var fallbackCard = document.createElement('div');
      fallbackCard.className = 'ai-admin-section-card';
      var fallbackBody = document.createElement('div');
      fallbackBody.className = 'ai-admin-section-body';
      appendRichBodyLines(fallbackBody, preamble.length > 0 ? preamble : lines.slice(startIdx));
      fallbackCard.appendChild(fallbackBody);
      container.appendChild(fallbackCard);
    } else {
      if (preamble.length > 0) {
        var preCard = document.createElement('div');
        preCard.className = 'ai-admin-section-card';
        var preBody = document.createElement('div');
        preBody.className = 'ai-admin-section-body';
        appendRichBodyLines(preBody, preamble);
        preCard.appendChild(preBody);
        container.appendChild(preCard);
      }

      for (var s = 0; s < sections.length; s++) {
        var sec = sections[s];
        var card = document.createElement('article');
        card.className = 'ai-admin-section-card';
        var lowerTitle = sec.title.toLowerCase();
        if (sec.num === '3' || lowerTitle.indexOf('cảnh báo') !== -1 || lowerTitle.indexOf('rủi ro') !== -1) {
          card.classList.add('ai-admin-section-risk');
        } else if (sec.num === '4' || lowerTitle.indexOf('đề xuất') !== -1 || lowerTitle.indexOf('hành động') !== -1) {
          card.classList.add('ai-admin-section-action');
        }

        var head = document.createElement('div');
        head.className = 'ai-admin-section-head';

        var numBadge = document.createElement('span');
        numBadge.className = 'ai-admin-section-num';
        numBadge.textContent = sec.num;

        var titleH = document.createElement('h4');
        titleH.className = 'ai-admin-section-title';
        titleH.textContent = sec.title;

        head.appendChild(numBadge);
        head.appendChild(titleH);
        card.appendChild(head);

        if (sec.lines.length > 0) {
          var secBody = document.createElement('div');
          secBody.className = 'ai-admin-section-body';
          appendRichBodyLines(secBody, sec.lines);
          card.appendChild(secBody);
        }

        container.appendChild(card);
      }
    }

    if (truncated) {
      var note = document.createElement('div');
      note.className = 'ai-admin-truncated-note';
      note.textContent = 'Lưu ý: Báo cáo có thể đã bị rút gọn do chạm giới hạn độ dài phản hồi của mô hình AI. Bạn có thể bấm "Phân tích lại" để tạo bản đầy đủ.';
      container.appendChild(note);
    }
  }

  function renderSnapshotStrip(snap) {
    clearNode(ui.kpiStrip);
    clearNode(ui.alertsRow);

    if (!snap || typeof snap !== 'object') {
      ui.kpiStrip.classList.add('ai-admin-hidden');
      ui.alertsRow.classList.add('ai-admin-hidden');
      return;
    }

    var growthText = 'Kỳ tổng hợp';
    var growthClass = '';
    if (snap.previousLabel) {
      if (typeof snap.revenueGrowthPercent === 'number') {
        var sign = snap.revenueGrowthPercent > 0 ? '+' : '';
        growthText = sign + snap.revenueGrowthPercent + '% vs ' + snap.previousLabel;
        growthClass = snap.revenueGrowthPercent >= 0 ? 'ai-admin-kpi-up' : 'ai-admin-kpi-down';
      } else {
        growthText = 'Kỳ trước (' + snap.previousLabel + '): 0 đ';
      }
    }

    ui.kpiStrip.appendChild(createKpiBox('Doanh thu hợp lệ', formatVnd(snap.periodRevenue), growthText, growthClass));
    ui.kpiStrip.appendChild(createKpiBox('Đơn hợp lệ / AOV', String(snap.validOrders || 0) + ' đơn',
      'AOV: ' + formatVnd(snap.averageOrderValue), ''));
    ui.kpiStrip.appendChild(createKpiBox('Tỷ lệ hủy / hết hạn',
      (typeof snap.cancelOrExpireRatePercent === 'number' ? snap.cancelOrExpireRatePercent : 0) + '%',
      'Tổng ' + (snap.totalOrders || 0) + ' đơn trong kỳ',
      (snap.cancelOrExpireRatePercent || 0) >= 15 ? 'ai-admin-kpi-down' : ''));
    ui.kpiStrip.appendChild(createKpiBox('Vốn tồn chậm 90 ngày', formatVnd(snap.slowMovingStockValue),
      (snap.slowMovingStockCount || 0) + ' đầu sách chưa bán', ''));
    ui.kpiStrip.classList.remove('ai-admin-hidden');

    // Nút điều hướng nhanh tới các mục vận hành có cảnh báo > 0
    var actionableOrders = (snap.pendingOrders || 0) + (snap.confirmedOrders || 0);
    if (actionableOrders > 0) {
      ui.alertsRow.appendChild(createAlertLink('Đơn cần xử lý: ' + actionableOrders, 'orders?status=PENDING'));
    }
    if ((snap.lowStockTitleCount || 0) > 0) {
      ui.alertsRow.appendChild(createAlertLink('Sách sắp hết hàng: ' + snap.lowStockTitleCount, 'storebooks'));
    }
    var pendingConsign = (snap.consignmentPendingReview || 0) + (snap.consignmentNeedMoreInfo || 0);
    if (pendingConsign > 0) {
      ui.alertsRow.appendChild(createAlertLink('Ký gửi cần xem: ' + pendingConsign, 'admin-consignments'));
    }
    if ((snap.unrepliedReviews || 0) > 0) {
      ui.alertsRow.appendChild(createAlertLink('Đánh giá chưa phản hồi: ' + snap.unrepliedReviews, 'admin-reviews'));
    }

    if (ui.alertsRow.childNodes.length > 0) {
      ui.alertsRow.classList.remove('ai-admin-hidden');
    } else {
      ui.alertsRow.classList.add('ai-admin-hidden');
    }
  }

  function createKpiBox(label, value, sub, subExtraClass) {
    var box = document.createElement('div');
    box.className = 'ai-admin-kpi-box';

    var l = document.createElement('div');
    l.className = 'ai-admin-kpi-label';
    l.textContent = label;

    var v = document.createElement('div');
    v.className = 'ai-admin-kpi-val';
    v.textContent = value;

    var s = document.createElement('div');
    s.className = 'ai-admin-kpi-sub' + (subExtraClass ? ' ' + subExtraClass : '');
    s.textContent = sub;

    box.appendChild(l);
    box.appendChild(v);
    box.appendChild(s);
    return box;
  }

  function createAlertLink(text, relativePath) {
    var a = document.createElement('a');
    a.className = 'ai-admin-alert-link';
    a.setAttribute('href', buildUrl(relativePath));
    a.textContent = text + ' \u2192';
    return a;
  }

  function buildPlainTextReportForExport(data) {
    var lines = [];
    lines.push('================================================================');
    lines.push('BÁO CÁO THỐNG KÊ THÔNG MINH AI — HIỆU SÁCH TRỰC TUYẾN (BOOKS)');
    lines.push('================================================================');
    lines.push('Kỳ phân tích : ' + (data.periodLabel || currentPeriod.label));
    lines.push('Thời gian tạo: ' + (formatGeneratedTime(data.generatedAt) || ''));
    lines.push('Nguồn        : ' + (data.mockMode ? 'Chế độ giả lập' : (data.cached ? 'Bộ nhớ đệm' : 'AI phân tích trực tiếp')));
    lines.push('');

    var snap = data.snapshot;
    if (snap && typeof snap === 'object') {
      lines.push('--- CHỈ SỐ KPI TỔNG HỢP ---');
      lines.push('- Doanh thu hợp lệ        : ' + formatVnd(snap.periodRevenue));
      lines.push('- Đơn hợp lệ / Tổng đơn   : ' + (snap.validOrders || 0) + ' / ' + (snap.totalOrders || 0));
      lines.push('- Số sách đã bán          : ' + (snap.booksSold || 0) + ' cuốn');
      lines.push('- Giá trị đơn TB (AOV)    : ' + formatVnd(snap.averageOrderValue));
      lines.push('- Tỷ lệ hủy / hết hạn     : ' + (snap.cancelOrExpireRatePercent || 0) + '%');
      if (snap.previousLabel) {
        var growthStr = typeof snap.revenueGrowthPercent === 'number'
          ? ((snap.revenueGrowthPercent > 0 ? '+' : '') + snap.revenueGrowthPercent + '%')
          : 'chưa có dữ liệu so sánh';
        lines.push('- So với ' + snap.previousLabel + ' : ' + formatVnd(snap.previousRevenue) + ' (' + growthStr + ')');
      }
      lines.push('- Đơn chờ xử lý           : ' + ((snap.pendingOrders || 0) + (snap.confirmedOrders || 0)));
      lines.push('- Sách sắp hết hàng (<=5) : ' + (snap.lowStockTitleCount || 0) + ' đầu sách');
      lines.push('- Tồn chậm 90 ngày        : ' + (snap.slowMovingStockCount || 0) + ' đầu sách (' + formatVnd(snap.slowMovingStockValue) + ')');
      lines.push('- Ký gửi chờ duyệt/bổ sung: ' + ((snap.consignmentPendingReview || 0) + (snap.consignmentNeedMoreInfo || 0)));
      lines.push('- Đánh giá chưa phản hồi  : ' + (snap.unrepliedReviews || 0));
      lines.push('');
    }

    lines.push('--- PHÂN TÍCH & ĐỀ XUẤT TỪ AI ---');
    var cleanBody = String(data.report || '').replace(/\*\*/g, '').replace(/^#+\s*/gm, '').trim();
    lines.push(cleanBody);
    lines.push('');
    lines.push('----------------------------------------------------------------');
    lines.push('Lưu ý: Báo cáo chỉ dùng số liệu tổng hợp (không chứa dữ liệu cá nhân).');
    return lines.join('\r\n');
  }

  function buildDownloadFilename(data) {
    var now = new Date();
    var stamp = String(now.getFullYear())
      + String(now.getMonth() + 1).padStart(2, '0')
      + String(now.getDate()).padStart(2, '0');
    var rawPeriod = (data.filterType || currentPeriod.type || 'all')
      + (data.filterValue ? '-' + data.filterValue : '');
    var safeSlug = String(rawPeriod).toLowerCase().replace(/[^a-z0-9-]+/g, '-').replace(/^-+|-+$/g, '');
    return 'bao-cao-thong-ke-ai-' + (safeSlug || 'all') + '-' + stamp + '.txt';
  }

  function downloadReportFile() {
    if (!lastReportData || !lastReportData.report) {
      return;
    }
    try {
      var content = '\uFEFF' + buildPlainTextReportForExport(lastReportData);
      var blob = new Blob([content], { type: 'text/plain;charset=utf-8' });
      var url = URL.createObjectURL(blob);
      var a = document.createElement('a');
      a.setAttribute('href', url);
      a.setAttribute('download', buildDownloadFilename(lastReportData));
      a.style.display = 'none';
      document.body.appendChild(a);
      a.click();
      document.body.removeChild(a);
      window.setTimeout(function () {
        URL.revokeObjectURL(url);
      }, 1500);

      var prev = ui.downloadBtn.textContent;
      ui.downloadBtn.textContent = 'Đã tải!';
      window.setTimeout(function () {
        if (ui.downloadBtn) {
          ui.downloadBtn.textContent = prev;
        }
      }, 1800);
    } catch (_) {
      showError('Không thể tạo tệp tải xuống trên trình duyệt này.', false);
    }
  }

  function copyReportToClipboard() {
    if (!lastReportData || !lastReportData.report) {
      return;
    }
    var fullText = buildPlainTextReportForExport(lastReportData);

    function markCopied() {
      var prev = ui.copyBtn.textContent;
      ui.copyBtn.textContent = 'Đã sao chép!';
      window.setTimeout(function () {
        if (ui.copyBtn) {
          ui.copyBtn.textContent = prev;
        }
      }, 1800);
    }

    if (navigator.clipboard && typeof navigator.clipboard.writeText === 'function') {
      navigator.clipboard.writeText(fullText).then(markCopied).catch(function () {
        fallbackCopyText(fullText, markCopied);
      });
    } else {
      fallbackCopyText(fullText, markCopied);
    }
  }

  function fallbackCopyText(text, onDone) {
    var ta = document.createElement('textarea');
    ta.value = text;
    ta.setAttribute('readonly', 'readonly');
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.select();
    try {
      document.execCommand('copy');
      onDone();
    } catch (_) {
      showError('Trình duyệt không cho phép sao chép tự động.', false);
    } finally {
      document.body.removeChild(ta);
    }
  }

  function printReportPdf() {
    if (!lastReportData || !lastReportData.report) {
      return;
    }
    document.body.classList.add('ai-admin-printing');
    window.print();
    // Fallback gỡ class nếu trình duyệt không phát sự kiện afterprint
    window.setTimeout(function () {
      document.body.classList.remove('ai-admin-printing');
    }, 1000);
  }

  function renderQaLog() {
    if (!ui.qaLog) {
      return;
    }
    clearNode(ui.qaLog);

    if (qaHistory.length === 0) {
      var wrap = document.createElement('div');
      wrap.className = 'ai-admin-qa-chips';

      var hint = document.createElement('p');
      hint.className = 'ai-admin-qa-chip-hint';
      hint.textContent = 'Gợi ý câu hỏi nhanh theo kỳ ' + currentPeriod.label + ':';
      wrap.appendChild(hint);

      for (var i = 0; i < ADMIN_QUICK_QUESTIONS.length; i++) {
        (function (qText) {
          var chip = document.createElement('button');
          chip.type = 'button';
          chip.className = 'ai-admin-qa-chip';
          chip.textContent = qText;
          chip.disabled = !aiReady || isGenerating || isAsking || cooldownRemaining > 0;
          chip.addEventListener('click', function () {
            askQuestion(qText, false);
          });
          wrap.appendChild(chip);
        })(ADMIN_QUICK_QUESTIONS[i]);
      }

      ui.qaLog.appendChild(wrap);
      return;
    }

    for (var m = 0; m < qaHistory.length; m++) {
      var turn = qaHistory[m];
      var bubble = document.createElement('div');
      bubble.className = 'ai-admin-qa-bubble '
        + (turn.role === 'user' ? 'ai-admin-qa-bubble-user' : 'ai-admin-qa-bubble-ai');
      if (turn.role === 'user') {
        bubble.textContent = turn.content;
      } else {
        appendRichBodyLines(bubble, String(turn.content || '').replace(/\r\n/g, '\n').split('\n'));
      }
      ui.qaLog.appendChild(bubble);
    }

    window.requestAnimationFrame(function () {
      ui.qaLog.scrollTop = ui.qaLog.scrollHeight;
    });
  }

  function askQuestion(rawText, fromTextarea) {
    if (!aiReady || isGenerating || isAsking || cooldownRemaining > 0) {
      return;
    }
    var trimmed = String(rawText || '').trim();
    if (!trimmed || trimmed.length > maxQuestionLength) {
      return;
    }

    isAsking = true;
    clearError();

    var previousDraft = fromTextarea ? ui.qaInput.value : trimmed;
    if (fromTextarea) {
      ui.qaInput.value = '';
      autoResizeQaInput();
    }

    var historyToSend = qaHistory.slice(-maxHistoryTurns);
    var pendingTurn = { role: 'user', content: trimmed };
    qaHistory.push(pendingTurn);
    renderQaLog();

    showStatus('Đang phân tích câu hỏi theo số liệu kỳ ' + currentPeriod.label + '...');
    updateControls();

    postWithCsrfRetry('api/admin/ai-report/ask', {
      filterType: currentPeriod.type,
      filterValue: currentPeriod.value,
      question: trimmed,
      history: historyToSend
    }, REQUEST_TIMEOUT_MS).then(function (res) {
      if (res.status === 200 && res.data && typeof res.data.answer === 'string') {
        qaHistory.push({ role: 'assistant', content: res.data.answer });
        if (qaHistory.length > maxHistoryTurns * 2) {
          qaHistory = qaHistory.slice(-maxHistoryTurns * 2);
        }
        renderQaLog();
        return;
      }

      rollbackPendingQa(pendingTurn, previousDraft);
      handleErrorResult(res);
    }).catch(function (err) {
      rollbackPendingQa(pendingTurn, previousDraft);
      if (err && err.name === 'AbortError') {
        showError('Yêu cầu phân tích quá thời gian chờ (45 giây). Vui lòng thử lại.', false);
      } else {
        showError('Lỗi kết nối tới máy chủ. Vui lòng thử lại.', false);
      }
    }).finally(function () {
      isAsking = false;
      hideStatus();
      updateControls();
    });
  }

  function rollbackPendingQa(pendingTurn, draftToRestore) {
    var idx = qaHistory.lastIndexOf(pendingTurn);
    if (idx >= 0) {
      qaHistory.splice(idx, 1);
    }
    renderQaLog();
    if (ui.qaInput && !ui.qaInput.value.trim()) {
      ui.qaInput.value = draftToRestore;
      autoResizeQaInput();
    }
  }

  function bootstrap() {
    var mount = document.getElementById('ai-admin-report-mount');
    if (!mount || typeof fetch !== 'function') {
      return;
    }

    fetchInit().then(function (res) {
      if (res.status !== 200 || !res.data || typeof res.data.csrfToken !== 'string') {
        return;
      }
      csrfToken = res.data.csrfToken;
      aiReady = !!res.data.aiReady;
      mockMode = !!res.data.mockMode;
      if (res.data.limits) {
        if (typeof res.data.limits.maxQuestionLength === 'number' && res.data.limits.maxQuestionLength > 0) {
          maxQuestionLength = res.data.limits.maxQuestionLength;
        }
        if (typeof res.data.limits.maxHistoryTurns === 'number' && res.data.limits.maxHistoryTurns > 0) {
          maxHistoryTurns = res.data.limits.maxHistoryTurns;
        }
      }
      buildSectionDom(mount);
    }).catch(function () {
      // Im lặng khi không có quyền hoặc lỗi mạng
    });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', bootstrap);
  } else {
    bootstrap();
  }
})();
