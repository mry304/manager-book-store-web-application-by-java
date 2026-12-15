(function () {
  'use strict';

  // Gợi ý nhanh hiển thị ở hội thoại mới (có thể chỉnh sửa để khớp kho sách thực tế)
  var QUICK_SUGGESTIONS = [
    'Gợi ý giúp mình một cuốn sách hay để đọc cuối tuần',
    'Có sách nào phù hợp cho người mới bắt đầu tìm hiểu lập trình không?',
    'Tư vấn cho mình một cuốn sách phát triển tư duy và kỹ năng'
  ];

  var DEFAULT_MAX_MESSAGE_LENGTH = 500;
  var REQUEST_TIMEOUT_MS = 40000;
  var STORAGE_KEY_OPEN = 'ai_assist_open';
  var STORAGE_KEY_CONV_ID = 'ai_assist_conv_id';
  var SVG_NS = 'http://www.w3.org/2000/svg';

  // Đường dẫn các trang cố ý KHÔNG hiển thị khung chat (thanh toán, đăng nhập/đăng ký, trang đích, quản trị)
  var EXCLUDED_PATHS = {
    'pay': true,
    'checkout': true,
    'create-qr-payment': true,
    'payment.html': true,
    'payment-checkout.jsp': true,
    'payment-success.jsp': true,
    'userlog': true,
    'userreg': true,
    'adminlog': true,
    'customerlogin.html': true,
    'customerregister.html': true,
    'sellerlogin.html': true,
    'login.html': true,
    'index.html': true,
    'buybook': true,
    'buys': true
  };

  // Tính đường dẫn gốc ứng dụng ngay lúc tải script từ chính đường dẫn của file js/ai-assistant.js
  var APP_BASE_URL = resolveAppBaseUrl(document.currentScript);

  // Trạng thái trong bộ nhớ (CSRF token CHỈ giữ trong biến JS này, không bao giờ lưu vào storage)
  var csrfToken = '';
  var maxMessageLength = DEFAULT_MAX_MESSAGE_LENGTH;
  var conversations = [];
  var activeConversationId = null;
  var currentMessages = [];
  var isOpen = false;
  var isHistoryOpen = false;
  var isSending = false;
  var isLoadingMessages = false;
  var pendingDeleteId = null;
  var cooldownRemaining = 0;
  var cooldownTimerId = null;
  var cooldownBaseMessage = '';
  var priceFormatter = createPriceFormatter();

  // Tham chiếu DOM sau khi dựng widget
  var ui = {};

  function resolveAppBaseUrl(currentScriptEl) {
    var src = '';
    if (currentScriptEl && currentScriptEl.src) {
      src = currentScriptEl.src;
    } else if (document.scripts) {
      for (var i = document.scripts.length - 1; i >= 0; i--) {
        var candidate = document.scripts[i] && document.scripts[i].src ? document.scripts[i].src : '';
        if (/(?:^|\/)js\/ai-assistant\.js(?:[?#].*)?$/i.test(candidate)) {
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
      var cleanPath = parsed.pathname.replace(/\/js\/ai-assistant\.js$/i, '/');
      if (cleanPath.charAt(cleanPath.length - 1) !== '/') {
        cleanPath += '/';
      }
      return parsed.origin + cleanPath;
    } catch (_) {
      return window.location.origin + '/';
    }
  }

  function isExcludedPage() {
    try {
      var baseUrlObj = new URL(APP_BASE_URL);
      var basePath = baseUrlObj.pathname;
      var currentPath = window.location.pathname || '';
      var rel = currentPath;
      if (currentPath.toLowerCase().indexOf(basePath.toLowerCase()) === 0) {
        rel = currentPath.slice(basePath.length);
      } else {
        rel = currentPath.replace(/^\/+/, '');
      }
      rel = rel.replace(/^\/+/, '').replace(/\/+$/, '').toLowerCase();
      if (rel === '' || EXCLUDED_PATHS[rel]) {
        return true;
      }
      return false;
    } catch (_) {
      return false;
    }
  }

  function createPriceFormatter() {
    try {
      if (typeof Intl !== 'undefined' && typeof Intl.NumberFormat === 'function') {
        return new Intl.NumberFormat('vi-VN');
      }
    } catch (_) {
      // Fallback bên dưới
    }
    return null;
  }

  function formatPriceVnd(price) {
    var num = Number(price);
    if (!isFinite(num)) {
      return '0 đ';
    }
    var rounded = Math.round(num);
    var formatted = priceFormatter ? priceFormatter.format(rounded) : String(rounded);
    return formatted + ' đ';
  }

  function safeStorageGet(key) {
    try {
      return window.sessionStorage ? window.sessionStorage.getItem(key) : null;
    } catch (_) {
      return null;
    }
  }

  function safeStorageSet(key, value) {
    try {
      if (window.sessionStorage) {
        window.sessionStorage.setItem(key, String(value));
      }
    } catch (_) {
      // Bỏ qua khi storage bị chặn
    }
  }

  function safeStorageRemove(key) {
    try {
      if (window.sessionStorage) {
        window.sessionStorage.removeItem(key);
      }
    } catch (_) {
      // Bỏ qua khi storage bị chặn
    }
  }

  /**
   * Chỉ chấp nhận URL tương đối hợp lệ (không bắt đầu bằng // hoặc scheme lạ) hoặc http/https.
   * Từ chối tuyệt đối javascript:, data:, vbscript:, blob:, file:...
   */
  function resolveSafeUrl(rawUrl) {
    if (typeof rawUrl !== 'string') {
      return null;
    }
    var trimmed = rawUrl.trim();
    if (!trimmed || /[\u0000-\u001F\u007F]/.test(trimmed)) {
      return null;
    }
    if (trimmed.indexOf('//') === 0) {
      return null;
    }
    var schemeMatch = trimmed.match(/^([a-zA-Z][a-zA-Z0-9+.-]*):/);
    if (schemeMatch) {
      var scheme = schemeMatch[1].toLowerCase();
      if (scheme !== 'http' && scheme !== 'https') {
        return null;
      }
      try {
        var absUrl = new URL(trimmed);
        if (absUrl.protocol === 'http:' || absUrl.protocol === 'https:') {
          return absUrl.href;
        }
      } catch (_) {
        return null;
      }
      return null;
    }
    try {
      var baseForRel = trimmed.charAt(0) === '/' ? window.location.origin : APP_BASE_URL;
      var resolved = new URL(trimmed, baseForRel);
      if (resolved.protocol === 'http:' || resolved.protocol === 'https:') {
        return resolved.href;
      }
    } catch (_) {
      return null;
    }
    return null;
  }

  function buildApiUrl(path) {
    return APP_BASE_URL + path.replace(/^\/+/, '');
  }

  function createSvgIcon(paths, className) {
    var svg = document.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    svg.setAttribute('aria-hidden', 'true');
    if (className) {
      svg.setAttribute('class', className);
    }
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

  function parseJsonSafe(response) {
    return response.text().then(function (text) {
      if (!text) {
        return null;
      }
      try {
        return JSON.parse(text);
      } catch (_) {
        return null;
      }
    });
  }

  function fetchWithTimeout(url, options, timeoutMs) {
    var controller = typeof AbortController === 'function' ? new AbortController() : null;
    var timer = null;
    var fetchOptions = {};
    for (var key in options) {
      if (Object.prototype.hasOwnProperty.call(options, key)) {
        fetchOptions[key] = options[key];
      }
    }
    if (controller) {
      fetchOptions.signal = controller.signal;
      timer = window.setTimeout(function () {
        controller.abort();
      }, timeoutMs);
    }
    return fetch(url, fetchOptions).finally(function () {
      if (timer !== null) {
        window.clearTimeout(timer);
      }
    });
  }

  function fetchInitData() {
    return fetchWithTimeout(buildApiUrl('api/assistant/init'), {
      method: 'GET',
      credentials: 'same-origin',
      headers: {
        'Accept': 'application/json'
      }
    }, 15000).then(function (res) {
      return parseJsonSafe(res).then(function (data) {
        return { status: res.status, data: data };
      });
    });
  }

  function postJsonWithCsrfRetry(apiPath, payload, timeoutMs) {
    function sendOnce() {
      return fetchWithTimeout(buildApiUrl(apiPath), {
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

    return sendOnce().then(function (result) {
      if (result.status !== 403) {
        return result;
      }
      // 403: gọi lại init ĐÚNG 1 LẦN để làm mới CSRF token rồi thử lại 1 lần
      return fetchInitData().then(function (initResult) {
        if (initResult.status === 200 && initResult.data && typeof initResult.data.csrfToken === 'string' && initResult.data.csrfToken) {
          csrfToken = initResult.data.csrfToken;
          return sendOnce();
        }
        return {
          status: 403,
          data: initResult.data,
          retryAfter: null,
          sessionExpired: true
        };
      }).catch(function () {
        return {
          status: 403,
          data: result.data,
          retryAfter: null,
          sessionExpired: true
        };
      });
    });
  }

  function formatRelativeTime(isoString) {
    if (!isoString) {
      return '';
    }
    var date = new Date(isoString);
    if (isNaN(date.getTime())) {
      return '';
    }
    var diffSec = Math.floor((Date.now() - date.getTime()) / 1000);
    if (diffSec < 60) {
      return 'Vừa xong';
    }
    var diffMin = Math.floor(diffSec / 60);
    if (diffMin < 60) {
      return diffMin + ' phút trước';
    }
    var diffHour = Math.floor(diffMin / 60);
    if (diffHour < 24) {
      return diffHour + ' giờ trước';
    }
    var diffDay = Math.floor(diffHour / 24);
    if (diffDay === 1) {
      return 'Hôm qua';
    }
    if (diffDay < 7) {
      return diffDay + ' ngày trước';
    }
    var dd = String(date.getDate()).padStart(2, '0');
    var mm = String(date.getMonth() + 1).padStart(2, '0');
    return dd + '/' + mm + '/' + date.getFullYear();
  }

  function truncateTitle(text) {
    var clean = String(text || '').replace(/\s+/g, ' ').trim();
    if (!clean) {
      return 'Cuộc trò chuyện mới';
    }
    if (clean.length <= 60) {
      return clean;
    }
    return clean.slice(0, 57).trim() + '...';
  }

  function clearNode(node) {
    while (node.firstChild) {
      node.removeChild(node.firstChild);
    }
  }

  function buildWidgetDom() {
    if (document.getElementById('ai-assist-root')) {
      return;
    }

    var root = document.createElement('div');
    root.id = 'ai-assist-root';
    root.className = 'ai-assist-root';

    // 1. Nút tròn nổi góc dưới bên phải
    var fab = document.createElement('button');
    fab.type = 'button';
    fab.id = 'ai-assist-fab';
    fab.className = 'ai-assist-fab';
    fab.setAttribute('aria-label', 'Mở Trợ lý tư vấn sách');
    fab.setAttribute('aria-expanded', 'false');
    fab.setAttribute('aria-controls', 'ai-assist-dialog');
    fab.setAttribute('title', 'Trợ lý tư vấn sách');
    fab.appendChild(createSvgIcon([
      { tag: 'path', attrs: { d: 'M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z' } },
      { tag: 'path', attrs: { d: 'M8 9h8' } },
      { tag: 'path', attrs: { d: 'M8 13h5' } }
    ], 'ai-assist-fab-icon'));

    // 2. Khung hộp thoại chat
    var panel = document.createElement('section');
    panel.id = 'ai-assist-dialog';
    panel.className = 'ai-assist-panel ai-assist-hidden';
    panel.setAttribute('role', 'dialog');
    panel.setAttribute('aria-modal', 'false');
    panel.setAttribute('aria-labelledby', 'ai-assist-title');

    // Header
    var header = document.createElement('header');
    header.className = 'ai-assist-header';

    var brand = document.createElement('div');
    brand.className = 'ai-assist-header-brand';

    var badge = document.createElement('span');
    badge.className = 'ai-assist-header-badge';
    badge.appendChild(createSvgIcon([
      { tag: 'path', attrs: { d: 'M4 19.5A2.5 2.5 0 0 1 6.5 17H20' } },
      { tag: 'path', attrs: { d: 'M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15A2.5 2.5 0 0 1 6.5 2z' } }
    ]));

    var title = document.createElement('h2');
    title.id = 'ai-assist-title';
    title.className = 'ai-assist-title';
    title.textContent = 'Trợ lý tư vấn sách';

    brand.appendChild(badge);
    brand.appendChild(title);

    var actions = document.createElement('div');
    actions.className = 'ai-assist-header-actions';

    var historyBtn = document.createElement('button');
    historyBtn.type = 'button';
    historyBtn.className = 'ai-assist-icon-btn';
    historyBtn.setAttribute('aria-label', 'Lịch sử trò chuyện');
    historyBtn.setAttribute('aria-expanded', 'false');
    historyBtn.setAttribute('title', 'Lịch sử trò chuyện');
    historyBtn.appendChild(createSvgIcon([
      { tag: 'circle', attrs: { cx: '12', cy: '12', r: '9' } },
      { tag: 'polyline', attrs: { points: '12 7 12 12 15 14' } }
    ]));

    var newChatBtn = document.createElement('button');
    newChatBtn.type = 'button';
    newChatBtn.className = 'ai-assist-icon-btn';
    newChatBtn.setAttribute('aria-label', 'Cuộc trò chuyện mới');
    newChatBtn.setAttribute('title', 'Cuộc trò chuyện mới');
    newChatBtn.appendChild(createSvgIcon([
      { tag: 'line', attrs: { x1: '12', y1: '5', x2: '12', y2: '19' } },
      { tag: 'line', attrs: { x1: '5', y1: '12', x2: '19', y2: '12' } }
    ]));

    var closeBtn = document.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'ai-assist-icon-btn';
    closeBtn.setAttribute('aria-label', 'Đóng khung chat');
    closeBtn.setAttribute('title', 'Đóng');
    closeBtn.appendChild(createSvgIcon([
      { tag: 'line', attrs: { x1: '18', y1: '6', x2: '6', y2: '18' } },
      { tag: 'line', attrs: { x1: '6', y1: '6', x2: '18', y2: '18' } }
    ]));

    actions.appendChild(historyBtn);
    actions.appendChild(newChatBtn);
    actions.appendChild(closeBtn);
    header.appendChild(brand);
    header.appendChild(actions);

    // Body (vùng tin nhắn + ngăn kéo lịch sử)
    var body = document.createElement('div');
    body.className = 'ai-assist-body';

    var messagesEl = document.createElement('div');
    messagesEl.id = 'ai-assist-messages';
    messagesEl.className = 'ai-assist-messages';
    messagesEl.setAttribute('aria-live', 'polite');
    messagesEl.setAttribute('aria-relevant', 'additions');

    // Ngăn kéo lịch sử
    var historyDrawer = document.createElement('div');
    historyDrawer.id = 'ai-assist-history';
    historyDrawer.className = 'ai-assist-history ai-assist-hidden';
    historyDrawer.setAttribute('aria-label', 'Danh sách cuộc trò chuyện');

    var historyHead = document.createElement('div');
    historyHead.className = 'ai-assist-history-head';

    var historyTitle = document.createElement('h3');
    historyTitle.className = 'ai-assist-history-title';
    historyTitle.textContent = 'Lịch sử trò chuyện';

    var historyCloseBtn = document.createElement('button');
    historyCloseBtn.type = 'button';
    historyCloseBtn.className = 'ai-assist-history-close';
    historyCloseBtn.textContent = 'Quay lại';

    historyHead.appendChild(historyTitle);
    historyHead.appendChild(historyCloseBtn);

    var historyList = document.createElement('div');
    historyList.className = 'ai-assist-history-list';

    historyDrawer.appendChild(historyHead);
    historyDrawer.appendChild(historyList);

    body.appendChild(messagesEl);
    body.appendChild(historyDrawer);

    // Thanh trạng thái tải (aria-live)
    var statusBar = document.createElement('div');
    statusBar.className = 'ai-assist-status-bar ai-assist-hidden';
    statusBar.setAttribute('role', 'status');
    statusBar.setAttribute('aria-live', 'polite');

    var spinner = document.createElement('span');
    spinner.className = 'ai-assist-spinner';
    spinner.setAttribute('aria-hidden', 'true');

    var statusText = document.createElement('span');
    statusText.textContent = 'Đang tìm sách phù hợp...';

    statusBar.appendChild(spinner);
    statusBar.appendChild(statusText);

    // Thanh thông báo lỗi
    var errorBar = document.createElement('div');
    errorBar.className = 'ai-assist-error-bar ai-assist-hidden';
    errorBar.setAttribute('role', 'alert');

    var errorTextWrap = document.createElement('div');
    errorTextWrap.className = 'ai-assist-error-text';

    var errorCloseBtn = document.createElement('button');
    errorCloseBtn.type = 'button';
    errorCloseBtn.className = 'ai-assist-error-close';
    errorCloseBtn.setAttribute('aria-label', 'Đóng thông báo lỗi');
    errorCloseBtn.textContent = '\u00D7';

    errorBar.appendChild(errorTextWrap);
    errorBar.appendChild(errorCloseBtn);

    // Vùng nhập liệu
    var composer = document.createElement('div');
    composer.className = 'ai-assist-composer';

    var inputRow = document.createElement('div');
    inputRow.className = 'ai-assist-input-row';

    var textarea = document.createElement('textarea');
    textarea.id = 'ai-assist-input';
    textarea.className = 'ai-assist-textarea';
    textarea.setAttribute('rows', '1');
    textarea.setAttribute('maxlength', String(maxMessageLength));
    textarea.setAttribute('placeholder', 'Nhập nhu cầu tìm sách của bạn...');
    textarea.setAttribute('aria-label', 'Nhập câu hỏi tư vấn sách');

    var sendBtn = document.createElement('button');
    sendBtn.type = 'button';
    sendBtn.className = 'ai-assist-send-btn';
    sendBtn.textContent = 'Gửi';

    inputRow.appendChild(textarea);
    inputRow.appendChild(sendBtn);

    var metaRow = document.createElement('div');
    metaRow.className = 'ai-assist-composer-meta';

    var hint = document.createElement('span');
    hint.className = 'ai-assist-hint';
    hint.textContent = 'Enter để gửi \u2022 Shift+Enter xuống dòng';

    var counter = document.createElement('span');
    counter.className = 'ai-assist-counter';
    counter.textContent = '0 / ' + maxMessageLength;

    metaRow.appendChild(hint);
    metaRow.appendChild(counter);

    composer.appendChild(inputRow);
    composer.appendChild(metaRow);

    // Dòng lưu ý chân khung chat
    var disclaimer = document.createElement('div');
    disclaimer.className = 'ai-assist-disclaimer';
    disclaimer.textContent = 'Trợ lý AI có thể nhầm lẫn. Giá và tình trạng hàng theo thẻ sách.';

    panel.appendChild(header);
    panel.appendChild(body);
    panel.appendChild(statusBar);
    panel.appendChild(errorBar);
    panel.appendChild(composer);
    panel.appendChild(disclaimer);

    root.appendChild(panel);
    root.appendChild(fab);
    document.body.appendChild(root);

    ui = {
      root: root,
      fab: fab,
      panel: panel,
      historyBtn: historyBtn,
      newChatBtn: newChatBtn,
      closeBtn: closeBtn,
      messagesEl: messagesEl,
      historyDrawer: historyDrawer,
      historyCloseBtn: historyCloseBtn,
      historyList: historyList,
      statusBar: statusBar,
      statusText: statusText,
      errorBar: errorBar,
      errorTextWrap: errorTextWrap,
      errorCloseBtn: errorCloseBtn,
      textarea: textarea,
      sendBtn: sendBtn,
      counter: counter
    };

    bindEvents();
    renderMessages();
    renderHistoryList();
    updateInputControls();
  }

  function bindEvents() {
    ui.fab.addEventListener('click', function () {
      setPanelOpen(!isOpen, true);
    });

    ui.closeBtn.addEventListener('click', function () {
      setPanelOpen(false, true);
    });

    ui.historyBtn.addEventListener('click', function () {
      setHistoryOpen(!isHistoryOpen);
    });

    ui.historyCloseBtn.addEventListener('click', function () {
      setHistoryOpen(false);
    });

    ui.newChatBtn.addEventListener('click', function () {
      startNewConversation(true);
    });

    ui.errorCloseBtn.addEventListener('click', function () {
      clearError();
    });

    ui.sendBtn.addEventListener('click', function () {
      handleSubmitFromInput();
    });

    ui.textarea.addEventListener('input', function () {
      autoResizeTextarea();
      updateInputControls();
    });

    ui.textarea.addEventListener('keydown', function (event) {
      if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
        event.preventDefault();
        handleSubmitFromInput();
      }
    });

    document.addEventListener('keydown', function (event) {
      if (event.key === 'Escape' && isOpen) {
        event.preventDefault();
        if (isHistoryOpen) {
          setHistoryOpen(false);
          ui.historyBtn.focus();
        } else {
          setPanelOpen(false, true);
        }
      }
    });

    if (window.visualViewport) {
      window.visualViewport.addEventListener('resize', syncMobileViewport);
      window.visualViewport.addEventListener('scroll', syncMobileViewport);
    }
    window.addEventListener('resize', syncMobileViewport);
  }

  function syncMobileViewport() {
    if (!ui.panel) {
      return;
    }
    if (!isOpen || window.innerWidth > 600 || !window.visualViewport) {
      ui.panel.style.height = '';
      ui.panel.style.top = '';
      return;
    }
    ui.panel.style.height = Math.round(window.visualViewport.height) + 'px';
    ui.panel.style.top = Math.round(window.visualViewport.offsetTop) + 'px';
  }

  function setPanelOpen(open, manageFocus) {
    isOpen = !!open;
    if (isOpen) {
      ui.panel.classList.remove('ai-assist-hidden');
      ui.fab.setAttribute('aria-expanded', 'true');
      ui.fab.setAttribute('aria-label', 'Đóng Trợ lý tư vấn sách');
      safeStorageSet(STORAGE_KEY_OPEN, '1');
      syncMobileViewport();
      scrollMessagesToBottom();
      if (manageFocus) {
        window.setTimeout(function () {
          if (isOpen && !isHistoryOpen && ui.textarea) {
            ui.textarea.focus();
          }
        }, 0);
      }
    } else {
      ui.panel.classList.add('ai-assist-hidden');
      ui.fab.setAttribute('aria-expanded', 'false');
      ui.fab.setAttribute('aria-label', 'Mở Trợ lý tư vấn sách');
      setHistoryOpen(false);
      safeStorageSet(STORAGE_KEY_OPEN, '0');
      syncMobileViewport();
      if (manageFocus && ui.fab) {
        ui.fab.focus();
      }
    }
  }

  function setHistoryOpen(open) {
    isHistoryOpen = !!open;
    pendingDeleteId = null;
    if (isHistoryOpen) {
      ui.historyDrawer.classList.remove('ai-assist-hidden');
      ui.historyBtn.classList.add('ai-assist-active');
      ui.historyBtn.setAttribute('aria-expanded', 'true');
      renderHistoryList();
    } else {
      ui.historyDrawer.classList.add('ai-assist-hidden');
      ui.historyBtn.classList.remove('ai-assist-active');
      ui.historyBtn.setAttribute('aria-expanded', 'false');
    }
  }

  function startNewConversation(focusInput) {
    activeConversationId = null;
    currentMessages = [];
    safeStorageRemove(STORAGE_KEY_CONV_ID);
    clearError();
    setHistoryOpen(false);
    renderMessages();
    renderHistoryList();
    if (focusInput && ui.textarea) {
      ui.textarea.focus();
    }
  }

  function autoResizeTextarea() {
    if (!ui.textarea) {
      return;
    }
    ui.textarea.style.height = 'auto';
    var nextHeight = Math.min(ui.textarea.scrollHeight, 104);
    ui.textarea.style.height = Math.max(40, nextHeight) + 'px';
  }

  function updateInputControls() {
    if (!ui.textarea || !ui.sendBtn || !ui.counter) {
      return;
    }
    var val = ui.textarea.value || '';
    var len = val.length;
    ui.counter.textContent = len + ' / ' + maxMessageLength;
    ui.counter.classList.remove('ai-assist-counter-warn', 'ai-assist-counter-limit');
    if (len >= maxMessageLength) {
      ui.counter.classList.add('ai-assist-counter-limit');
    } else if (len >= Math.floor(maxMessageLength * 0.85)) {
      ui.counter.classList.add('ai-assist-counter-warn');
    }

    var canSend = !isSending && !isLoadingMessages && cooldownRemaining <= 0
      && val.trim().length > 0 && len <= maxMessageLength;
    ui.sendBtn.disabled = !canSend;

    if (cooldownRemaining > 0) {
      ui.sendBtn.textContent = 'Chờ ' + cooldownRemaining + 's';
    } else if (isSending) {
      ui.sendBtn.textContent = 'Đang gửi...';
    } else {
      ui.sendBtn.textContent = 'Gửi';
    }

    var chips = ui.messagesEl ? ui.messagesEl.querySelectorAll('.ai-assist-chip') : [];
    for (var i = 0; i < chips.length; i++) {
      chips[i].disabled = isSending || isLoadingMessages || cooldownRemaining > 0;
    }
  }

  function showLoading(message) {
    ui.statusText.textContent = message || 'Đang tìm sách phù hợp...';
    ui.statusBar.classList.remove('ai-assist-hidden');
  }

  function hideLoading() {
    ui.statusBar.classList.add('ai-assist-hidden');
  }

  function showError(message, includeLoginLink) {
    clearNode(ui.errorTextWrap);
    var span = document.createElement('span');
    span.textContent = message || 'Đã xảy ra lỗi. Vui lòng thử lại.';
    ui.errorTextWrap.appendChild(span);

    if (includeLoginLink) {
      var link = document.createElement('a');
      link.className = 'ai-assist-login-link';
      link.setAttribute('href', buildApiUrl('userlog'));
      link.textContent = 'Đăng nhập lại';
      ui.errorTextWrap.appendChild(link);
    }

    ui.errorBar.classList.remove('ai-assist-hidden');
  }

  function clearError() {
    if (!ui.errorBar) {
      return;
    }
    clearNode(ui.errorTextWrap);
    ui.errorBar.classList.add('ai-assist-hidden');
  }

  function startCooldown(seconds, baseMessage) {
    stopCooldown();
    var secs = parseInt(seconds, 10);
    if (!isFinite(secs) || secs <= 0) {
      showError(baseMessage || 'Bạn đang gửi yêu cầu quá nhanh. Vui lòng thử lại sau ít giây.', false);
      return;
    }
    cooldownRemaining = secs;
    cooldownBaseMessage = baseMessage || 'Bạn đang gửi yêu cầu quá nhanh.';
    showError(cooldownBaseMessage + ' Vui lòng chờ ' + cooldownRemaining + ' giây.', false);
    updateInputControls();

    cooldownTimerId = window.setInterval(function () {
      cooldownRemaining -= 1;
      if (cooldownRemaining <= 0) {
        stopCooldown();
        clearError();
        updateInputControls();
        return;
      }
      showError(cooldownBaseMessage + ' Vui lòng chờ ' + cooldownRemaining + ' giây.', false);
      updateInputControls();
    }, 1000);
  }

  function stopCooldown() {
    if (cooldownTimerId !== null) {
      window.clearInterval(cooldownTimerId);
      cooldownTimerId = null;
    }
    cooldownRemaining = 0;
    cooldownBaseMessage = '';
  }

  function scrollMessagesToBottom() {
    if (!ui.messagesEl) {
      return;
    }
    window.requestAnimationFrame(function () {
      ui.messagesEl.scrollTop = ui.messagesEl.scrollHeight;
    });
  }

  function renderMessages() {
    if (!ui.messagesEl) {
      return;
    }
    clearNode(ui.messagesEl);

    if (!currentMessages || currentMessages.length === 0) {
      var welcome = document.createElement('div');
      welcome.className = 'ai-assist-welcome';

      var heading = document.createElement('p');
      heading.className = 'ai-assist-welcome-heading';
      heading.textContent = 'Xin chào! Bạn đang tìm sách gì?';

      var sub = document.createElement('p');
      sub.className = 'ai-assist-welcome-sub';
      sub.textContent = 'Hãy mô tả chủ đề, tác giả hoặc chọn một gợi ý nhanh bên dưới.';

      var chipsWrap = document.createElement('div');
      chipsWrap.className = 'ai-assist-chips';

      for (var i = 0; i < QUICK_SUGGESTIONS.length; i++) {
        (function (suggestionText) {
          var chip = document.createElement('button');
          chip.type = 'button';
          chip.className = 'ai-assist-chip';
          chip.textContent = suggestionText;
          chip.disabled = isSending || isLoadingMessages || cooldownRemaining > 0;
          chip.addEventListener('click', function () {
            sendChatMessage(suggestionText, false);
          });
          chipsWrap.appendChild(chip);
        })(QUICK_SUGGESTIONS[i]);
      }

      welcome.appendChild(heading);
      welcome.appendChild(sub);
      welcome.appendChild(chipsWrap);
      ui.messagesEl.appendChild(welcome);
      return;
    }

    for (var m = 0; m < currentMessages.length; m++) {
      ui.messagesEl.appendChild(createMessageRowElement(currentMessages[m]));
    }
    scrollMessagesToBottom();
  }

  function createMessageRowElement(msg) {
    var isUser = String(msg.role || '').toUpperCase() === 'USER';
    var row = document.createElement('div');
    row.className = 'ai-assist-msg-row ' + (isUser ? 'ai-assist-msg-row-user' : 'ai-assist-msg-row-assistant');

    var bubble = document.createElement('div');
    bubble.className = 'ai-assist-bubble ' + (isUser ? 'ai-assist-bubble-user' : 'ai-assist-bubble-assistant');
    bubble.textContent = msg.content != null ? String(msg.content) : '';
    row.appendChild(bubble);

    if (!isUser && Array.isArray(msg.books) && msg.books.length > 0) {
      var cardsWrap = document.createElement('div');
      cardsWrap.className = 'ai-assist-cards';
      for (var i = 0; i < msg.books.length; i++) {
        var cardEl = createBookCardElement(msg.books[i]);
        if (cardEl) {
          cardsWrap.appendChild(cardEl);
        }
      }
      if (cardsWrap.childNodes.length > 0) {
        row.appendChild(cardsWrap);
      }
    }

    return row;
  }

  function createBookPlaceholder() {
    var placeholder = document.createElement('div');
    placeholder.className = 'ai-assist-book-thumb-placeholder';
    placeholder.textContent = 'BOOKS';
    return placeholder;
  }

  function createBookCardElement(book) {
    if (!book || typeof book !== 'object') {
      return null;
    }

    var card = document.createElement('article');
    card.className = 'ai-assist-book-card';

    var thumbWrap = document.createElement('div');
    thumbWrap.className = 'ai-assist-book-thumb-wrap';

    var safeImageUrl = resolveSafeUrl(book.imageUrl);
    if (safeImageUrl) {
      var img = document.createElement('img');
      img.className = 'ai-assist-book-thumb';
      img.setAttribute('src', safeImageUrl);
      img.setAttribute('alt', book.name ? String(book.name) : 'Bìa sách');
      img.setAttribute('loading', 'lazy');
      img.addEventListener('error', function () {
        clearNode(thumbWrap);
        thumbWrap.appendChild(createBookPlaceholder());
      });
      thumbWrap.appendChild(img);
    } else {
      thumbWrap.appendChild(createBookPlaceholder());
    }

    var info = document.createElement('div');
    info.className = 'ai-assist-book-info';

    var nameEl = document.createElement('h4');
    nameEl.className = 'ai-assist-book-name';
    nameEl.textContent = book.name ? String(book.name) : 'Sách chưa rõ tên';

    var authorEl = document.createElement('p');
    authorEl.className = 'ai-assist-book-author';
    authorEl.textContent = book.author ? String(book.author) : '';

    var meta = document.createElement('div');
    meta.className = 'ai-assist-book-meta';

    var priceEl = document.createElement('span');
    priceEl.className = 'ai-assist-book-price';
    priceEl.textContent = formatPriceVnd(book.price);
    meta.appendChild(priceEl);

    var safeDetailUrl = resolveSafeUrl(book.detailUrl);
    if (safeDetailUrl) {
      var link = document.createElement('a');
      link.className = 'ai-assist-book-link';
      link.setAttribute('href', safeDetailUrl);
      link.textContent = 'Xem chi tiết';
      meta.appendChild(link);
    }

    info.appendChild(nameEl);
    if (book.author) {
      info.appendChild(authorEl);
    }
    info.appendChild(meta);

    card.appendChild(thumbWrap);
    card.appendChild(info);
    return card;
  }

  function renderHistoryList() {
    if (!ui.historyList) {
      return;
    }
    clearNode(ui.historyList);

    if (!conversations || conversations.length === 0) {
      var empty = document.createElement('div');
      empty.className = 'ai-assist-history-empty';
      empty.textContent = 'Chưa có cuộc trò chuyện nào được lưu.';
      ui.historyList.appendChild(empty);
      return;
    }

    for (var i = 0; i < conversations.length; i++) {
      (function (conv) {
        var item = document.createElement('div');
        item.className = 'ai-assist-history-item';
        if (activeConversationId !== null && Number(conv.id) === Number(activeConversationId)) {
          item.classList.add('ai-assist-history-item-active');
        }

        var row = document.createElement('div');
        row.className = 'ai-assist-history-row';

        var openBtn = document.createElement('button');
        openBtn.type = 'button';
        openBtn.className = 'ai-assist-history-open';

        var titleSpan = document.createElement('span');
        titleSpan.className = 'ai-assist-history-item-title';
        titleSpan.textContent = conv.title ? String(conv.title) : 'Cuộc trò chuyện mới';

        var timeSpan = document.createElement('span');
        timeSpan.className = 'ai-assist-history-item-time';
        timeSpan.textContent = formatRelativeTime(conv.updatedAt);

        openBtn.appendChild(titleSpan);
        openBtn.appendChild(timeSpan);
        openBtn.addEventListener('click', function () {
          loadConversationMessages(conv.id, true);
        });

        var delBtn = document.createElement('button');
        delBtn.type = 'button';
        delBtn.className = 'ai-assist-history-del-btn';
        delBtn.setAttribute('aria-label', 'Xóa cuộc trò chuyện');
        delBtn.textContent = 'Xóa';
        delBtn.addEventListener('click', function () {
          pendingDeleteId = pendingDeleteId === conv.id ? null : conv.id;
          renderHistoryList();
        });

        row.appendChild(openBtn);
        row.appendChild(delBtn);
        item.appendChild(row);

        // Bước xác nhận xóa ngay trong widget (không dùng window.confirm)
        if (pendingDeleteId !== null && Number(pendingDeleteId) === Number(conv.id)) {
          var confirmBox = document.createElement('div');
          confirmBox.className = 'ai-assist-history-confirm';

          var confirmLabel = document.createElement('span');
          confirmLabel.textContent = 'Xóa hội thoại này?';

          var confirmActions = document.createElement('div');
          confirmActions.className = 'ai-assist-history-confirm-actions';

          var confirmBtn = document.createElement('button');
          confirmBtn.type = 'button';
          confirmBtn.className = 'ai-assist-btn-danger';
          confirmBtn.textContent = 'Xác nhận';
          confirmBtn.addEventListener('click', function () {
            confirmBtn.disabled = true;
            deleteConversation(conv.id);
          });

          var cancelBtn = document.createElement('button');
          cancelBtn.type = 'button';
          cancelBtn.className = 'ai-assist-btn-cancel';
          cancelBtn.textContent = 'Hủy';
          cancelBtn.addEventListener('click', function () {
            pendingDeleteId = null;
            renderHistoryList();
          });

          confirmActions.appendChild(confirmBtn);
          confirmActions.appendChild(cancelBtn);
          confirmBox.appendChild(confirmLabel);
          confirmBox.appendChild(confirmActions);
          item.appendChild(confirmBox);
        }

        ui.historyList.appendChild(item);
      })(conversations[i]);
    }
  }

  function upsertConversationInList(convId, firstMessageTitle) {
    var nowIso = new Date().toISOString();
    var existingIndex = -1;
    for (var i = 0; i < conversations.length; i++) {
      if (Number(conversations[i].id) === Number(convId)) {
        existingIndex = i;
        break;
      }
    }
    if (existingIndex >= 0) {
      var existing = conversations.splice(existingIndex, 1)[0];
      existing.updatedAt = nowIso;
      conversations.unshift(existing);
    } else {
      conversations.unshift({
        id: convId,
        title: truncateTitle(firstMessageTitle),
        updatedAt: nowIso
      });
    }
    renderHistoryList();
  }

  function removeConversationFromList(convId) {
    conversations = conversations.filter(function (c) {
      return Number(c.id) !== Number(convId);
    });
    renderHistoryList();
  }

  function loadConversationMessages(conversationId, closeDrawerOnSuccess) {
    if (!conversationId || isLoadingMessages) {
      return;
    }
    isLoadingMessages = true;
    clearError();
    showLoading('Đang tải lịch sử cuộc trò chuyện...');
    updateInputControls();

    var url = buildApiUrl('api/assistant/messages?conversationId=' + encodeURIComponent(String(conversationId)));
    fetchWithTimeout(url, {
      method: 'GET',
      credentials: 'same-origin',
      headers: {
        'Accept': 'application/json'
      }
    }, 15000).then(function (res) {
      return parseJsonSafe(res).then(function (data) {
        return { status: res.status, data: data };
      });
    }).then(function (result) {
      if (result.status === 200 && result.data) {
        activeConversationId = Number(result.data.conversationId || conversationId);
        currentMessages = Array.isArray(result.data.messages) ? result.data.messages : [];
        safeStorageSet(STORAGE_KEY_CONV_ID, String(activeConversationId));
        if (closeDrawerOnSuccess) {
          setHistoryOpen(false);
        }
        renderMessages();
        renderHistoryList();
        return;
      }
      if (result.status === 404) {
        removeConversationFromList(conversationId);
        if (activeConversationId !== null && Number(activeConversationId) === Number(conversationId)) {
          activeConversationId = null;
          currentMessages = [];
          renderMessages();
        }
        safeStorageRemove(STORAGE_KEY_CONV_ID);
        if (closeDrawerOnSuccess) {
          showError((result.data && result.data.message) || 'Cuộc trò chuyện không còn tồn tại.', false);
        }
        return;
      }
      if (result.status === 403) {
        showError('Phiên đăng nhập đã hết hạn.', true);
        return;
      }
      showError((result.data && result.data.message) || 'Không thể tải lịch sử cuộc trò chuyện lúc này.', false);
    }).catch(function () {
      showError('Không thể kết nối tới máy chủ để tải lịch sử. Vui lòng thử lại.', false);
    }).finally(function () {
      isLoadingMessages = false;
      hideLoading();
      updateInputControls();
    });
  }

  function deleteConversation(conversationId) {
    clearError();
    postJsonWithCsrfRetry('api/assistant/delete-conversation', {
      conversationId: Number(conversationId)
    }, 15000).then(function (result) {
      if (result.status === 200 || result.status === 404) {
        pendingDeleteId = null;
        removeConversationFromList(conversationId);
        if (activeConversationId !== null && Number(activeConversationId) === Number(conversationId)) {
          activeConversationId = null;
          currentMessages = [];
          safeStorageRemove(STORAGE_KEY_CONV_ID);
          renderMessages();
        }
        return;
      }
      if (result.status === 403) {
        pendingDeleteId = null;
        renderHistoryList();
        showError('Phiên đăng nhập đã hết hạn.', true);
        return;
      }
      pendingDeleteId = null;
      renderHistoryList();
      showError((result.data && result.data.message) || 'Không thể xóa cuộc trò chuyện lúc này.', false);
    }).catch(function () {
      pendingDeleteId = null;
      renderHistoryList();
      showError('Lỗi kết nối khi xóa cuộc trò chuyện. Vui lòng thử lại.', false);
    });
  }

  function handleSubmitFromInput() {
    if (!ui.textarea) {
      return;
    }
    var rawText = ui.textarea.value || '';
    sendChatMessage(rawText, true);
  }

  function sendChatMessage(rawText, fromTextarea) {
    if (isSending || isLoadingMessages || cooldownRemaining > 0) {
      return;
    }
    var trimmed = String(rawText || '').trim();
    if (!trimmed) {
      return;
    }
    if (trimmed.length > maxMessageLength) {
      showError('Câu hỏi quá dài (tối đa ' + maxMessageLength + ' ký tự). Vui lòng rút gọn.', false);
      return;
    }

    isSending = true;
    clearError();
    setHistoryOpen(false);

    var previousDraft = fromTextarea ? ui.textarea.value : trimmed;
    if (fromTextarea) {
      ui.textarea.value = '';
      autoResizeTextarea();
    }

    // Hiển thị tạm tin nhắn người dùng; nếu gửi lỗi sẽ hoàn tác để tránh trùng khi gửi lại
    var pendingUserMsg = {
      role: 'USER',
      content: trimmed,
      books: []
    };
    currentMessages.push(pendingUserMsg);
    renderMessages();

    showLoading('Đang tìm sách phù hợp...');
    updateInputControls();

    var payload = { message: trimmed };
    if (activeConversationId !== null) {
      payload.conversationId = activeConversationId;
    }

    postJsonWithCsrfRetry('api/assistant/chat', payload, REQUEST_TIMEOUT_MS).then(function (result) {
      if (result.status === 200 && result.data && result.data.reply) {
        var returnedConvId = Number(result.data.conversationId);
        if (isFinite(returnedConvId) && returnedConvId > 0) {
          activeConversationId = returnedConvId;
          safeStorageSet(STORAGE_KEY_CONV_ID, String(activeConversationId));
          upsertConversationInList(activeConversationId, trimmed);
        }
        currentMessages.push({
          role: 'ASSISTANT',
          content: result.data.reply.text != null ? String(result.data.reply.text) : '',
          books: Array.isArray(result.data.reply.books) ? result.data.reply.books : []
        });
        renderMessages();
        return;
      }

      // Lỗi -> hoàn tác tin nhắn tạm và giữ lại nội dung ô nhập để khách gửi lại
      rollbackPendingUserMessage(pendingUserMsg, previousDraft);
      handleChatErrorResponse(result);
    }).catch(function (err) {
      rollbackPendingUserMessage(pendingUserMsg, previousDraft);
      if (err && err.name === 'AbortError') {
        showError('Trợ lý AI phản hồi quá thời gian chờ (40 giây). Vui lòng thử lại.', false);
      } else {
        showError('Không thể kết nối tới máy chủ. Vui lòng kiểm tra mạng và thử lại.', false);
      }
    }).finally(function () {
      isSending = false;
      hideLoading();
      updateInputControls();
    });
  }

  function rollbackPendingUserMessage(pendingMsg, draftToRestore) {
    var idx = currentMessages.lastIndexOf(pendingMsg);
    if (idx >= 0) {
      currentMessages.splice(idx, 1);
    }
    renderMessages();
    if (ui.textarea && !ui.textarea.value.trim()) {
      ui.textarea.value = draftToRestore;
      autoResizeTextarea();
    }
  }

  function handleChatErrorResponse(result) {
    var status = result.status;
    var serverMsg = (result.data && typeof result.data.message === 'string' && result.data.message.trim())
      ? result.data.message.trim()
      : '';

    if (status === 429) {
      startCooldown(result.retryAfter, serverMsg || 'Bạn đang gửi yêu cầu quá nhanh.');
      return;
    }
    if (status === 403) {
      showError('Phiên đăng nhập đã hết hạn.', true);
      return;
    }
    if (status === 404) {
      if (activeConversationId !== null) {
        removeConversationFromList(activeConversationId);
        activeConversationId = null;
        currentMessages = [];
        safeStorageRemove(STORAGE_KEY_CONV_ID);
        renderMessages();
      }
      showError(serverMsg || 'Cuộc trò chuyện không còn tồn tại. Bạn có thể gửi lại để bắt đầu cuộc trò chuyện mới.', false);
      return;
    }
    if (status === 400) {
      showError(serverMsg || 'Yêu cầu chưa hợp lệ. Vui lòng kiểm tra lại nội dung.', false);
      return;
    }
    if (status === 413) {
      showError(serverMsg || 'Nội dung gửi đi vượt quá kích thước cho phép.', false);
      return;
    }
    if (status === 415) {
      showError(serverMsg || 'Định dạng dữ liệu gửi lên không được hỗ trợ.', false);
      return;
    }
    if (status === 503) {
      showError(serverMsg || 'Trợ lý AI tạm thời không sẵn sàng. Vui lòng thử lại sau ít phút.', false);
      return;
    }
    showError(serverMsg || 'Đã xảy ra lỗi hệ thống. Vui lòng thử lại sau.', false);
  }

  function bootstrap() {
    if (isExcludedPage()) {
      return;
    }
    if (typeof fetch !== 'function') {
      return;
    }

    fetchInitData().then(function (result) {
      // Chỉ dựng widget khi init trả về 200; 403 hoặc lỗi thì im lặng không hiển thị gì
      if (result.status !== 200 || !result.data || typeof result.data.csrfToken !== 'string') {
        return;
      }

      csrfToken = result.data.csrfToken;
      conversations = Array.isArray(result.data.conversations) ? result.data.conversations : [];
      if (result.data.limits && typeof result.data.limits.maxMessageLength === 'number'
          && result.data.limits.maxMessageLength > 0) {
        maxMessageLength = result.data.limits.maxMessageLength;
      }

      buildWidgetDom();

      // Khôi phục trạng thái đóng/mở từ sessionStorage (KHÔNG autofocus khi trang vừa tải)
      if (safeStorageGet(STORAGE_KEY_OPEN) === '1') {
        setPanelOpen(true, false);
      }

      // Khôi phục cuộc trò chuyện đang mở nếu có trong sessionStorage
      var savedConvRaw = safeStorageGet(STORAGE_KEY_CONV_ID);
      if (savedConvRaw) {
        var savedConvId = parseInt(savedConvRaw, 10);
        if (isFinite(savedConvId) && savedConvId > 0) {
          loadConversationMessages(savedConvId, false);
        } else {
          safeStorageRemove(STORAGE_KEY_CONV_ID);
        }
      }
    }).catch(function () {
      // Im lặng khi lỗi mạng
    });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', bootstrap);
  } else {
    bootstrap();
  }
})();
