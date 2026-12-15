(function () {
  'use strict';

  var COVER_TONES = [
    '#233B34', // Deep Forest Cloth
    '#2A364B', // Archival Navy
    '#5C2A2E', // Oxblood Linen
    '#6B4A2B', // Warm Umber
    '#3B3345', // Slate Plum
    '#2F484E', // Petrol Slate
    '#4A3B2F', // Dark Walnut
    '#27272A'  // Charcoal Ink
  ];

  var headerAuthActionsEl = document.getElementById('headerAuthActions');
  var heroSecondaryBtnEl = document.getElementById('heroSecondaryBtn');
  var navUsedBooksBtnEl = document.getElementById('navUsedBooksBtn');
  var navBookshelfLinkEl = document.getElementById('navBookshelfLink');
  var headerSearchInputEl = document.getElementById('headerSearchInput');

  var statTotalOnSaleEl = document.getElementById('statTotalOnSale');
  var statTotalAuthorsEl = document.getElementById('statTotalAuthors');
  var statUsedCountEl = document.getElementById('statUsedCount');
  var heroSpotlightMountEl = document.getElementById('heroSpotlightMount');

  var catalogCountLabelEl = document.getElementById('catalogCountLabel');
  var catalogStatusDotEl = document.getElementById('catalogStatusDot');
  var guestNoticeStripEl = document.getElementById('guestNoticeStrip');
  var catalogSearchInputEl = document.getElementById('catalogSearchInput');
  var catalogSortSelectEl = document.getElementById('catalogSortSelect');
  var catalogGridEl = document.getElementById('catalogGrid');
  var catalogEmptyStateEl = document.getElementById('catalogEmptyState');
  var emptyStateTitleEl = document.getElementById('emptyStateTitle');
  var emptyStateDescEl = document.getElementById('emptyStateDesc');
  var resetFilterBtnEl = document.getElementById('resetFilterBtn');
  var catalogPaginationEl = document.getElementById('catalogPagination');
  var paginationSummaryEl = document.getElementById('paginationSummary');
  var pageIndicatorEl = document.getElementById('pageIndicator');
  var prevPageBtnEl = document.getElementById('prevPageBtn');
  var nextPageBtnEl = document.getElementById('nextPageBtn');
  var tabButtons = Array.prototype.slice.call(document.querySelectorAll('.catalog-tab'));

  var quickAddCartFormEl = document.getElementById('quickAddCartForm');
  var quickAddBarcodeEl = document.getElementById('quickAddBarcode');

  var authDialogEl = document.getElementById('authDialog');
  var authDialogBackdropEl = document.getElementById('authDialogBackdrop');
  var authDialogPanelEl = document.getElementById('authDialogPanel');
  var authDialogCloseBtnEl = document.getElementById('authDialogCloseBtn');
  var authDialogDismissBtnEl = document.getElementById('authDialogDismissBtn');
  var authDialogLoginBtnEl = document.getElementById('authDialogLoginBtn');
  var authDialogTitleEl = document.getElementById('authDialogTitle');
  var authDialogDescEl = document.getElementById('authDialogDesc');
  var authDialogBookPreviewEl = document.getElementById('authDialogBookPreview');
  var authDialogBookThumbEl = document.getElementById('authDialogBookThumb');
  var authDialogBookNameEl = document.getElementById('authDialogBookName');
  var authDialogBookAuthorEl = document.getElementById('authDialogBookAuthor');
  var authDialogBookPriceEl = document.getElementById('authDialogBookPrice');

  var storeState = {
    authenticated: false,
    role: null,
    filter: 'ALL',
    sort: 'default',
    q: '',
    page: 1,
    totalPages: 1,
    totalItems: 0,
    hasLoadedHero: false
  };

  var searchDebounceId = null;
  var activeRequestSeq = 0;
  var dialogTriggerEl = null;

  function hashText(str) {
    var s = String(str || '');
    var h = 2166136261;
    for (var i = 0; i < s.length; i++) {
      h ^= s.charCodeAt(i);
      h = Math.imul(h, 16777619);
    }
    return h >>> 0;
  }

  function pickCoverTone(barcode) {
    return COVER_TONES[hashText(barcode) % COVER_TONES.length];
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

  function formatVnd(price) {
    var num = Math.round(Number(price) || 0);
    try {
      return new Intl.NumberFormat('vi-VN').format(num) + ' \u20AB';
    } catch (_) {
      return String(num) + ' \u20AB';
    }
  }

  function createFallbackCover(book, compact) {
    var box = document.createElement('div');
    box.className = 'editorial-cover';
    box.style.setProperty('--cover-tone', pickCoverTone(book.barcode));

    var topRow = document.createElement('div');
    topRow.className = 'relative z-10 text-[10px] font-semibold uppercase tracking-[0.14em] text-stone-200/75';
    topRow.textContent = book.isUsed ? 'S\u00C1CH C\u0168' : 'BOOKS';

    var titleEl = document.createElement('div');
    titleEl.className = compact
      ? 'relative z-10 font-serif text-xs font-medium leading-tight text-stone-50 line-clamp-3'
      : 'relative z-10 font-serif text-lg font-medium leading-snug text-stone-50 line-clamp-3';
    titleEl.textContent = book.name || '';

    var authorEl = document.createElement('div');
    authorEl.className = 'relative z-10 truncate text-[10px] uppercase tracking-[0.08em] text-stone-200/80';
    authorEl.textContent = book.author || '';

    if (compact) {
      box.style.padding = '0.4rem 0.35rem 0.35rem 0.55rem';
      box.appendChild(titleEl);
    } else {
      box.appendChild(topRow);
      box.appendChild(titleEl);
      box.appendChild(authorEl);
    }
    return box;
  }

  function createCoverVisual(book, imgClassName, compact) {
    var safeUrl = sanitizeImageUrl(book.imageUrl);
    if (!safeUrl) {
      return createFallbackCover(book, compact);
    }
    var img = document.createElement('img');
    img.className = imgClassName;
    img.setAttribute('src', safeUrl);
    img.setAttribute('alt', 'B\u00ECa s\u00E1ch ' + (book.name || ''));
    img.setAttribute('loading', 'lazy');
    img.setAttribute('decoding', 'async');
    img.addEventListener('error', function () {
      if (img.parentNode) {
        img.parentNode.replaceChild(createFallbackCover(book, compact), img);
      }
    });
    return img;
  }

  // =========================================================================
  // Auth Guard: Guests see Login Dialog; Authenticated users proceed directly
  // =========================================================================
  function handleBookAction(book, intent, triggerEl) {
    if (!storeState.authenticated) {
      openAuthDialog(book, intent, triggerEl);
      return;
    }

    var encodedBarcode = encodeURIComponent(book.barcode || '');
    if (intent === 'buy' && storeState.role === 'CUSTOMER' && quickAddCartFormEl && quickAddBarcodeEl) {
      quickAddBarcodeEl.value = book.barcode || '';
      quickAddCartFormEl.submit();
      return;
    }

    window.location.href = 'book-detail?barcode=' + encodedBarcode;
  }

  function openAuthDialog(book, intent, triggerEl) {
    if (!authDialogEl) return;
    dialogTriggerEl = triggerEl || document.activeElement || null;

    if (intent === 'buy') {
      authDialogTitleEl.textContent = '\u0110\u0103ng nh\u1EADp \u0111\u1EC3 mua s\u00E1ch';
      authDialogDescEl.textContent = 'Vui l\u00F2ng \u0111\u0103ng nh\u1EADp t\u00E0i kho\u1EA3n b\u1EA1n \u0111\u1ECDc \u0111\u1EC3 th\u00EAm cu\u1ED1n s\u00E1ch n\u00E0y v\u00E0o gi\u1ECF h\u00E0ng v\u00E0 ti\u1EBFn h\u00E0nh \u0111\u1EB7t mua.';
    } else if (intent === 'bookshelf') {
      authDialogTitleEl.textContent = '\u0110\u0103ng nh\u1EADp \u0111\u1EC3 m\u1EDF T\u1EE7 s\u00E1ch \u1EA3o';
      authDialogDescEl.textContent = 'T\u1EE7 s\u00E1ch \u1EA3o v\u00E0 th\u1EED th\u00E1ch \u0111\u1ECDc l\u01B0u gi\u1EEF nh\u1EEFng cu\u1ED1n s\u00E1ch b\u1EA1n \u0111\u00E3 mua theo t\u00E0i kho\u1EA3n c\u00E1 nh\u00E2n.';
    } else {
      authDialogTitleEl.textContent = '\u0110\u0103ng nh\u1EADp \u0111\u1EC3 xem chi ti\u1EBFt s\u00E1ch';
      authDialogDescEl.textContent = 'Vui l\u00F2ng \u0111\u0103ng nh\u1EADp t\u00E0i kho\u1EA3n b\u1EA1n \u0111\u1ECDc \u0111\u1EC3 xem m\u00F4 t\u1EA3 \u0111\u1EA7y \u0111\u1EE7, \u0111\u00E1nh gi\u00E1 t\u1EEB ng\u01B0\u1EDDi \u0111\u1ECDc v\u00E0 \u0111\u1EB7t mua.';
    }

    if (book && authDialogBookPreviewEl) {
      authDialogBookPreviewEl.hidden = false;
      authDialogBookThumbEl.textContent = '';
      authDialogBookThumbEl.appendChild(createCoverVisual(book, 'h-full w-full object-cover', true));
      authDialogBookNameEl.textContent = book.name || '';
      authDialogBookAuthorEl.textContent = book.author || '\u0110ang c\u1EADp nh\u1EADt';
      authDialogBookPriceEl.textContent = formatVnd(book.price);
    } else if (authDialogBookPreviewEl) {
      authDialogBookPreviewEl.hidden = true;
    }

    authDialogEl.hidden = false;
    document.body.style.overflow = 'hidden';
    if (authDialogLoginBtnEl) {
      authDialogLoginBtnEl.focus();
    } else if (authDialogPanelEl) {
      authDialogPanelEl.focus();
    }
  }

  function closeAuthDialog() {
    if (!authDialogEl || authDialogEl.hidden) return;
    authDialogEl.hidden = true;
    document.body.style.overflow = '';
    if (dialogTriggerEl && typeof dialogTriggerEl.focus === 'function') {
      dialogTriggerEl.focus();
    }
    dialogTriggerEl = null;
  }

  function getFocusableIn(container) {
    return Array.prototype.slice.call(
      container.querySelectorAll('a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])')
    ).filter(function (el) { return el.offsetParent !== null; });
  }

  if (authDialogCloseBtnEl) authDialogCloseBtnEl.addEventListener('click', closeAuthDialog);
  if (authDialogDismissBtnEl) authDialogDismissBtnEl.addEventListener('click', closeAuthDialog);
  if (authDialogBackdropEl) authDialogBackdropEl.addEventListener('click', closeAuthDialog);

  document.addEventListener('keydown', function (ev) {
    if (authDialogEl && !authDialogEl.hidden) {
      if (ev.key === 'Escape') {
        ev.preventDefault();
        closeAuthDialog();
        return;
      }
      if (ev.key === 'Tab') {
        var focusables = getFocusableIn(authDialogPanelEl);
        if (focusables.length === 0) {
          ev.preventDefault();
          authDialogPanelEl.focus();
          return;
        }
        var first = focusables[0];
        var last = focusables[focusables.length - 1];
        if (ev.shiftKey) {
          if (document.activeElement === first || !authDialogPanelEl.contains(document.activeElement)) {
            ev.preventDefault();
            last.focus();
          }
        } else {
          if (document.activeElement === last || !authDialogPanelEl.contains(document.activeElement)) {
            ev.preventDefault();
            first.focus();
          }
        }
      }
      return;
    }

    // "/" keyboard shortcut focuses catalog search (classic shadcn UX)
    if (ev.key === '/' && !ev.ctrlKey && !ev.metaKey && !ev.altKey) {
      var tag = document.activeElement ? document.activeElement.tagName : '';
      if (tag !== 'INPUT' && tag !== 'TEXTAREA' && tag !== 'SELECT') {
        ev.preventDefault();
        var targetInput = (headerSearchInputEl && headerSearchInputEl.offsetParent !== null)
          ? headerSearchInputEl
          : catalogSearchInputEl;
        if (targetInput) {
          targetInput.focus();
          targetInput.select();
        }
      }
    }
  });

  // =========================================================================
  // Sync Header & Hero Auth State
  // =========================================================================
  function syncAuthUI() {
    if (guestNoticeStripEl) {
      guestNoticeStripEl.hidden = Boolean(storeState.authenticated);
    }

    if (!storeState.authenticated) {
      return;
    }

    if (headerAuthActionsEl) {
      headerAuthActionsEl.textContent = '';

      var storeLink = document.createElement('a');
      storeLink.href = storeState.role === 'SELLER' ? 'storebooks' : 'viewbook';
      storeLink.className = 'inline-flex h-9 items-center justify-center rounded-md px-3.5 text-sm font-medium text-foreground transition-colors hover:bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';
      storeLink.textContent = storeState.role === 'SELLER' ? 'Kho qu\u1EA3n tr\u1ECB' : 'C\u1EEDa h\u00E0ng';
      headerAuthActionsEl.appendChild(storeLink);

      var primaryLink = document.createElement('a');
      primaryLink.href = storeState.role === 'SELLER' ? 'orders' : 'my-bookshelf';
      primaryLink.className = 'inline-flex h-9 items-center justify-center rounded-md bg-primary px-4 text-sm font-medium text-primary-foreground shadow-sm transition-colors hover:bg-primary/90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';
      primaryLink.textContent = storeState.role === 'SELLER' ? '\u0110\u01A1n h\u00E0ng' : 'T\u1EE7 s\u00E1ch c\u1EE7a t\u00F4i';
      headerAuthActionsEl.appendChild(primaryLink);
    }

    if (heroSecondaryBtnEl) {
      heroSecondaryBtnEl.href = storeState.role === 'SELLER' ? 'storebooks' : 'my-bookshelf';
      heroSecondaryBtnEl.textContent = storeState.role === 'SELLER' ? 'V\u00E0o trang qu\u1EA3n tr\u1ECB' : 'M\u1EDF T\u1EE7 s\u00E1ch c\u1EE7a t\u00F4i';
    }
  }

  // =========================================================================
  // Render Hero Spotlight (Live Real Books)
  // =========================================================================
  function renderHeroSpotlight(featured) {
    if (!heroSpotlightMountEl) return;
    heroSpotlightMountEl.textContent = '';

    if (!Array.isArray(featured) || featured.length === 0) {
      var emptyNote = document.createElement('p');
      emptyNote.className = 'py-8 text-center text-sm text-muted-foreground';
      emptyNote.textContent = 'Hi\u1EC7n ch\u01B0a c\u00F3 s\u00E1ch n\u00E0o \u0111ang m\u1EDF b\u00E1n.';
      heroSpotlightMountEl.appendChild(emptyNote);
      return;
    }

    var lead = featured[0];
    var leadRow = document.createElement('div');
    leadRow.className = 'flex gap-4';

    var coverBtn = document.createElement('button');
    coverBtn.type = 'button';
    coverBtn.className = 'group relative h-44 w-32 shrink-0 overflow-hidden rounded-lg border border-border bg-stone-100 text-left shadow-sm transition-transform hover:-translate-y-0.5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';
    coverBtn.setAttribute('aria-label', 'Xem chi ti\u1EBFt s\u00E1ch ' + (lead.name || ''));
    coverBtn.appendChild(createCoverVisual(lead, 'h-full w-full object-cover transition-transform duration-300 group-hover:scale-[1.03]', false));
    coverBtn.addEventListener('click', function () {
      handleBookAction(lead, 'detail', coverBtn);
    });
    leadRow.appendChild(coverBtn);

    var info = document.createElement('div');
    info.className = 'flex min-w-0 flex-1 flex-col justify-between py-0.5';

    var topInfo = document.createElement('div');
    var badgeRow = document.createElement('div');
    badgeRow.className = 'flex flex-wrap items-center gap-1.5';
    var tag = document.createElement('span');
    tag.className = lead.isUsed
      ? 'inline-flex items-center rounded-md border border-amber-200 bg-amber-50 px-2 py-0.5 text-[11px] font-medium text-amber-900'
      : 'inline-flex items-center rounded-md bg-muted px-2 py-0.5 text-[11px] font-medium text-foreground';
    tag.textContent = lead.isUsed
      ? ('S\u00E1ch c\u0169' + (lead.conditionPercent ? ' \u00B7 ' + lead.conditionPercent + '%' : ''))
      : (lead.isBestseller ? 'B\u00E1n ch\u1EA1y' : '\u0110ang m\u1EDF b\u00E1n');
    badgeRow.appendChild(tag);
    topInfo.appendChild(badgeRow);

    var leadTitle = document.createElement('button');
    leadTitle.type = 'button';
    leadTitle.className = 'mt-2 block text-left font-serif text-lg font-medium leading-snug text-foreground line-clamp-2 hover:text-editorial transition-colors';
    leadTitle.textContent = lead.name || '';
    leadTitle.addEventListener('click', function () {
      handleBookAction(lead, 'detail', leadTitle);
    });
    topInfo.appendChild(leadTitle);

    var leadAuthor = document.createElement('p');
    leadAuthor.className = 'mt-1 truncate text-xs text-muted-foreground';
    leadAuthor.textContent = lead.author || '\u0110ang c\u1EADp nh\u1EADt';
    topInfo.appendChild(leadAuthor);

    info.appendChild(topInfo);

    var bottomInfo = document.createElement('div');
    bottomInfo.className = 'mt-3 flex items-center justify-between gap-2';
    var priceEl = document.createElement('span');
    priceEl.className = 'text-base font-semibold tabular-nums text-foreground';
    priceEl.textContent = formatVnd(lead.price);
    bottomInfo.appendChild(priceEl);

    var quickBtn = document.createElement('button');
    quickBtn.type = 'button';
    quickBtn.className = 'inline-flex h-8 items-center justify-center rounded-md bg-primary px-3 text-xs font-medium text-primary-foreground transition-colors hover:bg-primary/90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';
    quickBtn.textContent = storeState.role === 'SELLER' ? 'Xem' : 'Mua ngay';
    quickBtn.addEventListener('click', function () {
      handleBookAction(lead, 'buy', quickBtn);
    });
    bottomInfo.appendChild(quickBtn);

    info.appendChild(bottomInfo);
    leadRow.appendChild(info);
    heroSpotlightMountEl.appendChild(leadRow);

    if (featured.length > 1) {
      var listWrap = document.createElement('div');
      listWrap.className = 'mt-4 divide-y divide-border border-t border-border pt-2';

      for (var i = 1; i < featured.length; i++) {
        (function (item) {
          var rowBtn = document.createElement('button');
          rowBtn.type = 'button';
          rowBtn.className = 'flex w-full items-center justify-between gap-3 py-2.5 text-left transition-colors hover:bg-muted/60 rounded-md px-1.5 -mx-1.5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';
          rowBtn.addEventListener('click', function () {
            handleBookAction(item, 'detail', rowBtn);
          });

          var leftSide = document.createElement('div');
          leftSide.className = 'min-w-0 flex-1';
          var nameSpan = document.createElement('div');
          nameSpan.className = 'truncate font-serif text-sm font-medium text-foreground';
          nameSpan.textContent = item.name || '';
          var metaSpan = document.createElement('div');
          metaSpan.className = 'truncate text-xs text-muted-foreground';
          metaSpan.textContent = (item.author || '\u0110ang c\u1EADp nh\u1EADt') + ' \u00B7 C\u00F2n ' + item.quantity + ' cu\u1ED1n';
          leftSide.appendChild(nameSpan);
          leftSide.appendChild(metaSpan);

          var rightPrice = document.createElement('span');
          rightPrice.className = 'shrink-0 text-xs font-semibold tabular-nums text-foreground';
          rightPrice.textContent = formatVnd(item.price);

          rowBtn.appendChild(leftSide);
          rowBtn.appendChild(rightPrice);
          listWrap.appendChild(rowBtn);
        })(featured[i]);
      }

      heroSpotlightMountEl.appendChild(listWrap);
    }
  }

  // =========================================================================
  // Render Catalog Skeletons & Book Cards (shadcn/ui Card)
  // =========================================================================
  function renderCatalogSkeletons() {
    if (!catalogGridEl) return;
    catalogGridEl.textContent = '';
    catalogGridEl.setAttribute('aria-busy', 'true');
    if (catalogEmptyStateEl) catalogEmptyStateEl.hidden = true;

    for (var i = 0; i < 8; i++) {
      var card = document.createElement('div');
      card.className = 'flex flex-col overflow-hidden rounded-xl border border-border bg-card skeleton-pulse';

      var imgPh = document.createElement('div');
      imgPh.className = 'aspect-[4/5] w-full bg-muted';
      card.appendChild(imgPh);

      var body = document.createElement('div');
      body.className = 'space-y-2.5 p-4';
      var l1 = document.createElement('div');
      l1.className = 'h-4 w-4/5 rounded bg-muted';
      var l2 = document.createElement('div');
      l2.className = 'h-3 w-1/2 rounded bg-muted';
      var l3 = document.createElement('div');
      l3.className = 'h-5 w-1/3 rounded bg-muted mt-3';
      var btns = document.createElement('div');
      btns.className = 'grid grid-cols-2 gap-2 pt-3';
      var b1 = document.createElement('div');
      b1.className = 'h-9 rounded-md bg-muted';
      var b2 = document.createElement('div');
      b2.className = 'h-9 rounded-md bg-muted';
      btns.appendChild(b1);
      btns.appendChild(b2);

      body.appendChild(l1);
      body.appendChild(l2);
      body.appendChild(l3);
      body.appendChild(btns);
      card.appendChild(body);
      catalogGridEl.appendChild(card);
    }
  }

  function createBookCard(book) {
    var article = document.createElement('article');
    article.className = 'group flex flex-col overflow-hidden rounded-xl border border-border bg-card transition-all duration-200 hover:border-stone-400/80 hover:shadow-sm';

    // Cover trigger
    var coverWrap = document.createElement('button');
    coverWrap.type = 'button';
    coverWrap.className = 'relative aspect-[4/5] w-full overflow-hidden border-b border-border bg-stone-100 text-left focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring';
    coverWrap.setAttribute('aria-label', 'Xem chi ti\u1EBFt ' + (book.name || 's\u00E1ch'));
    coverWrap.appendChild(createCoverVisual(book, 'h-full w-full object-cover transition-transform duration-300 group-hover:scale-[1.03]', false));
    coverWrap.addEventListener('click', function () {
      handleBookAction(book, 'detail', coverWrap);
    });

    // Badges overlay (subtle shadcn badges)
    if (book.isUsed || book.isBestseller) {
      var badgeWrap = document.createElement('div');
      badgeWrap.className = 'pointer-events-none absolute left-2.5 top-2.5 flex flex-wrap gap-1.5';
      if (book.isUsed) {
        var usedBadge = document.createElement('span');
        usedBadge.className = 'inline-flex items-center rounded-md border border-amber-200/90 bg-amber-50/95 px-2 py-0.5 text-[11px] font-medium text-amber-900 shadow-xs';
        usedBadge.textContent = book.conditionPercent ? ('S\u00E1ch c\u0169 \u00B7 ' + book.conditionPercent + '%') : 'S\u00E1ch c\u0169';
        badgeWrap.appendChild(usedBadge);
      } else if (book.isBestseller) {
        var bestBadge = document.createElement('span');
        bestBadge.className = 'inline-flex items-center rounded-md bg-stone-900/90 px-2 py-0.5 text-[11px] font-medium text-stone-50';
        bestBadge.textContent = 'B\u00E1n ch\u1EA1y';
        badgeWrap.appendChild(bestBadge);
      }
      coverWrap.appendChild(badgeWrap);
    }

    article.appendChild(coverWrap);

    // Body
    var body = document.createElement('div');
    body.className = 'flex flex-1 flex-col p-4';

    var titleBtn = document.createElement('button');
    titleBtn.type = 'button';
    titleBtn.className = 'text-left font-serif text-[1.05rem] font-medium leading-snug text-foreground line-clamp-2 transition-colors hover:text-editorial focus-visible:outline-none focus-visible:underline';
    titleBtn.textContent = book.name || 'Ch\u01B0a c\u00F3 ti\u00EAu \u0111\u1EC1';
    titleBtn.addEventListener('click', function () {
      handleBookAction(book, 'detail', titleBtn);
    });
    body.appendChild(titleBtn);

    var authorP = document.createElement('p');
    authorP.className = 'mt-1 truncate text-xs text-muted-foreground';
    authorP.textContent = book.author || '\u0110ang c\u1EADp nh\u1EADt t\u00E1c gi\u1EA3';
    body.appendChild(authorP);

    var priceRow = document.createElement('div');
    priceRow.className = 'mt-3 flex items-baseline justify-between gap-2';

    var priceEl = document.createElement('span');
    priceEl.className = 'text-base font-semibold tabular-nums text-foreground';
    priceEl.textContent = formatVnd(book.price);
    priceRow.appendChild(priceEl);

    var stockEl = document.createElement('span');
    stockEl.className = 'text-[11px] font-medium tabular-nums text-muted-foreground';
    stockEl.textContent = 'C\u00F2n ' + (Number(book.quantity) || 0) + ' cu\u1ED1n';
    priceRow.appendChild(stockEl);

    body.appendChild(priceRow);

    // Footer Buttons
    var footer = document.createElement('div');
    footer.className = 'mt-4 grid grid-cols-2 gap-2 border-t border-border/70 pt-3';

    var detailBtn = document.createElement('button');
    detailBtn.type = 'button';
    detailBtn.className = 'inline-flex h-9 items-center justify-center rounded-md border border-input bg-card px-3 text-xs font-medium text-foreground transition-colors hover:bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';
    detailBtn.textContent = 'Chi ti\u1EBFt';
    detailBtn.addEventListener('click', function () {
      handleBookAction(book, 'detail', detailBtn);
    });

    var buyBtn = document.createElement('button');
    buyBtn.type = 'button';
    buyBtn.className = 'inline-flex h-9 items-center justify-center rounded-md bg-primary px-3 text-xs font-medium text-primary-foreground shadow-xs transition-colors hover:bg-primary/90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';
    buyBtn.textContent = storeState.role === 'SELLER' ? 'Xem s\u00E1ch' : 'Mua s\u00E1ch';
    buyBtn.addEventListener('click', function () {
      handleBookAction(book, 'buy', buyBtn);
    });

    footer.appendChild(detailBtn);
    footer.appendChild(buyBtn);
    body.appendChild(footer);

    article.appendChild(body);
    return article;
  }

  function renderCatalog(data) {
    var books = Array.isArray(data.books) ? data.books : [];
    storeState.page = Number(data.page) || 1;
    storeState.totalPages = Math.max(1, Number(data.totalPages) || 1);
    storeState.totalItems = Number(data.totalItems) || 0;

    if (catalogStatusDotEl) {
      catalogStatusDotEl.className = 'h-2 w-2 rounded-full bg-emerald-600';
    }
    if (catalogCountLabelEl) {
      catalogCountLabelEl.textContent = storeState.totalItems + ' \u0111\u1EA7u s\u00E1ch c\u00F3 s\u1EB5n';
    }

    catalogGridEl.textContent = '';
    catalogGridEl.setAttribute('aria-busy', 'false');

    if (books.length === 0) {
      if (catalogEmptyStateEl) catalogEmptyStateEl.hidden = false;
      if (emptyStateTitleEl) emptyStateTitleEl.textContent = 'Kh\u00F4ng t\u00ECm th\u1EA5y cu\u1ED1n s\u00E1ch ph\u00F9 h\u1EE3p';
      if (emptyStateDescEl) emptyStateDescEl.textContent = 'H\u00E3y th\u1EED t\u1EEB kh\u00F3a kh\u00E1c ho\u1EB7c \u0111\u1EB7t l\u1EA1i b\u1ED9 l\u1ECDc \u0111\u1EC3 xem to\u00E0n b\u1ED9 s\u00E1ch \u0111ang m\u1EDF b\u00E1n.';
      if (catalogPaginationEl) catalogPaginationEl.hidden = true;
      return;
    }

    if (catalogEmptyStateEl) catalogEmptyStateEl.hidden = true;
    var frag = document.createDocumentFragment();
    for (var i = 0; i < books.length; i++) {
      frag.appendChild(createBookCard(books[i]));
    }
    catalogGridEl.appendChild(frag);

    if (catalogPaginationEl) {
      catalogPaginationEl.hidden = storeState.totalPages <= 1;
      if (paginationSummaryEl) {
        var pageSize = Number(data.pageSize) || 12;
        var from = ((storeState.page - 1) * pageSize) + 1;
        var to = Math.min(storeState.page * pageSize, storeState.totalItems);
        paginationSummaryEl.textContent = 'Hi\u1EC3n th\u1ECB ' + from + '\u2013' + to + ' tr\u00EAn ' + storeState.totalItems + ' \u0111\u1EA7u s\u00E1ch';
      }
      if (pageIndicatorEl) {
        pageIndicatorEl.textContent = storeState.page + ' / ' + storeState.totalPages;
      }
      if (prevPageBtnEl) prevPageBtnEl.disabled = storeState.page <= 1;
      if (nextPageBtnEl) nextPageBtnEl.disabled = storeState.page >= storeState.totalPages;
    }
  }

  function renderLoadError(message) {
    catalogGridEl.textContent = '';
    catalogGridEl.setAttribute('aria-busy', 'false');
    if (catalogPaginationEl) catalogPaginationEl.hidden = true;
    if (catalogEmptyStateEl) catalogEmptyStateEl.hidden = false;
    if (emptyStateTitleEl) emptyStateTitleEl.textContent = 'Kh\u00F4ng th\u1EC3 t\u1EA3i danh m\u1EE5c s\u00E1ch';
    if (emptyStateDescEl) emptyStateDescEl.textContent = message || '\u0110\u00E3 x\u1EA3y ra l\u1ED7i k\u1EBFt n\u1ED1i. Vui l\u00F2ng th\u1EED t\u1EA3i l\u1EA1i.';
    if (catalogCountLabelEl) catalogCountLabelEl.textContent = 'T\u1EA1m gi\u00E1n \u0111o\u1EA1n';
    if (catalogStatusDotEl) catalogStatusDotEl.className = 'h-2 w-2 rounded-full bg-amber-500';
    if (!storeState.hasLoadedHero && heroSpotlightMountEl) {
      heroSpotlightMountEl.textContent = '';
      var note = document.createElement('p');
      note.className = 'py-8 text-center text-sm text-muted-foreground';
      note.textContent = 'Ch\u01B0a t\u1EA3i \u0111\u01B0\u1EE3c danh s\u00E1ch g\u1EE3i \u00FD. H\u00E3y nh\u1EA5n t\u1EA3i l\u1EA1i trang sau khi kh\u1EDFi \u0111\u1ED9ng l\u1EA1i m\u00E1y ch\u1EE7.';
      heroSpotlightMountEl.appendChild(note);
    }
  }

  // =========================================================================
  // Fetch Live Books from GET /api/public/books
  // =========================================================================
  function fetchCatalog(showSkeleton) {
    var seq = ++activeRequestSeq;
    if (showSkeleton) {
      renderCatalogSkeletons();
    }

    var params = new URLSearchParams();
    params.set('filter', storeState.filter);
    params.set('sort', storeState.sort);
    params.set('page', String(storeState.page));
    params.set('size', '12');
    if (storeState.q) {
      params.set('q', storeState.q);
    }

    fetch('api/public/books?' + params.toString(), {
      method: 'GET',
      credentials: 'same-origin',
      headers: { Accept: 'application/json' }
    })
      .then(function (res) {
        var ct = (res.headers.get('content-type') || '').toLowerCase();
        if (ct.indexOf('application/json') === -1) {
          throw new Error('M\u00E1y ch\u1EE7 ch\u01B0a s\u1EB5n s\u00E0ng ph\u1EE5c v\u1EE5 danh m\u1EE5c s\u00E1ch (HTTP ' + res.status + '). H\u00E3y redeploy / kh\u1EDFi \u0111\u1ED9ng l\u1EA1i Tomcat v\u00E0 th\u1EED l\u1EA1i.');
        }
        return res.json().then(function (body) {
          if (!res.ok) throw new Error((body && body.message) || 'Kh\u00F4ng th\u1EC3 t\u1EA3i s\u00E1ch.');
          return body;
        });
      })
      .then(function (data) {
        if (seq !== activeRequestSeq) return;

        storeState.authenticated = Boolean(data.authenticated);
        storeState.role = data.role || null;
        syncAuthUI();

        if (!storeState.hasLoadedHero) {
          storeState.hasLoadedHero = true;
          var stats = data.stats || {};
          if (statTotalOnSaleEl) statTotalOnSaleEl.textContent = String(stats.totalOnSale || 0);
          if (statTotalAuthorsEl) statTotalAuthorsEl.textContent = String(stats.totalAuthors || 0);
          if (statUsedCountEl) statUsedCountEl.textContent = String(stats.usedCount || 0);
          renderHeroSpotlight(data.featured || []);
        }

        renderCatalog(data);
      })
      .catch(function (err) {
        if (seq !== activeRequestSeq) return;
        renderLoadError(err && err.message);
      });
  }

  // =========================================================================
  // Tabs, Search, Sort & Pagination Controls
  // =========================================================================
  function setActiveFilter(nextFilter) {
    storeState.filter = nextFilter;
    storeState.page = 1;
    for (var i = 0; i < tabButtons.length; i++) {
      var btn = tabButtons[i];
      var active = btn.getAttribute('data-filter') === nextFilter;
      btn.setAttribute('aria-selected', active ? 'true' : 'false');
      btn.className = active
        ? 'catalog-tab flex-1 md:flex-none whitespace-nowrap rounded-md bg-card px-3.5 py-1.5 text-xs font-medium text-foreground shadow-sm transition-all'
        : 'catalog-tab flex-1 md:flex-none whitespace-nowrap rounded-md px-3.5 py-1.5 text-xs font-medium text-muted-foreground transition-all hover:text-foreground';
    }
    fetchCatalog(true);
  }

  for (var t = 0; t < tabButtons.length; t++) {
    tabButtons[t].addEventListener('click', function (ev) {
      var f = ev.currentTarget.getAttribute('data-filter') || 'ALL';
      setActiveFilter(f);
    });
  }

  function handleSearchChange(val, scrollToCatalog) {
    var clean = String(val || '').trim();
    if (headerSearchInputEl && headerSearchInputEl.value !== val) headerSearchInputEl.value = val;
    if (catalogSearchInputEl && catalogSearchInputEl.value !== val) catalogSearchInputEl.value = val;

    if (searchDebounceId !== null) window.clearTimeout(searchDebounceId);
    searchDebounceId = window.setTimeout(function () {
      storeState.q = clean;
      storeState.page = 1;
      fetchCatalog(true);
      if (scrollToCatalog && clean) {
        var catEl = document.getElementById('catalog');
        if (catEl && typeof catEl.scrollIntoView === 'function') {
          catEl.scrollIntoView({ behavior: 'smooth', block: 'start' });
        }
      }
    }, 260);
  }

  if (catalogSearchInputEl) {
    catalogSearchInputEl.addEventListener('input', function () {
      handleSearchChange(catalogSearchInputEl.value, false);
    });
  }
  if (headerSearchInputEl) {
    headerSearchInputEl.addEventListener('input', function () {
      handleSearchChange(headerSearchInputEl.value, false);
    });
    headerSearchInputEl.addEventListener('keydown', function (ev) {
      if (ev.key === 'Enter') {
        ev.preventDefault();
        handleSearchChange(headerSearchInputEl.value, true);
      }
    });
  }

  if (catalogSortSelectEl) {
    catalogSortSelectEl.addEventListener('change', function () {
      storeState.sort = catalogSortSelectEl.value || 'default';
      storeState.page = 1;
      fetchCatalog(true);
    });
  }

  if (resetFilterBtnEl) {
    resetFilterBtnEl.addEventListener('click', function () {
      storeState.q = '';
      storeState.sort = 'default';
      if (headerSearchInputEl) headerSearchInputEl.value = '';
      if (catalogSearchInputEl) catalogSearchInputEl.value = '';
      if (catalogSortSelectEl) catalogSortSelectEl.value = 'default';
      setActiveFilter('ALL');
    });
  }

  if (prevPageBtnEl) {
    prevPageBtnEl.addEventListener('click', function () {
      if (storeState.page > 1) {
        storeState.page -= 1;
        fetchCatalog(true);
        document.getElementById('catalog').scrollIntoView({ behavior: 'smooth', block: 'start' });
      }
    });
  }
  if (nextPageBtnEl) {
    nextPageBtnEl.addEventListener('click', function () {
      if (storeState.page < storeState.totalPages) {
        storeState.page += 1;
        fetchCatalog(true);
        document.getElementById('catalog').scrollIntoView({ behavior: 'smooth', block: 'start' });
      }
    });
  }

  if (navUsedBooksBtnEl) {
    navUsedBooksBtnEl.addEventListener('click', function () {
      setActiveFilter('USED');
      var catEl = document.getElementById('catalog');
      if (catEl) catEl.scrollIntoView({ behavior: 'smooth', block: 'start' });
    });
  }

  if (navBookshelfLinkEl) {
    navBookshelfLinkEl.addEventListener('click', function (ev) {
      if (!storeState.authenticated) {
        ev.preventDefault();
        openAuthDialog(null, 'bookshelf', navBookshelfLinkEl);
      }
    });
  }

  fetchCatalog(true);
})();
