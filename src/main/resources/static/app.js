/* Keep Me Informed — browser dashboard controller.
   Vanilla JS, no build step, no external requests. All API content is rendered
   through DOM text nodes (never raw HTML strings); outbound links are restricted
   to absolute http(s) URLs. */

(function () {
  'use strict';

  /* ------------------------------------------------------------------ *
   * Constants
   * ------------------------------------------------------------------ */

  var FALLBACK_CATEGORIES = [
    { value: 'WORLD', label: 'World' },
    { value: 'POLITICS', label: 'Politics' },
    { value: 'BUSINESS', label: 'Business' },
    { value: 'TECHNOLOGY', label: 'Technology' },
    { value: 'SCIENCE', label: 'Science' },
    { value: 'HEALTH', label: 'Health' },
    { value: 'CLIMATE', label: 'Climate' },
    { value: 'CULTURE', label: 'Culture' },
    { value: 'SPORTS', label: 'Sports' },
    { value: 'OTHER', label: 'Other' }
  ];

  var FALLBACK_LIMITS = {
    interestsMax: 20,
    interestMaxLength: 60,
    pageSizeMax: 100,
    pageSizeDefault: 30,
    filterMaxLength: 100
  };

  var FEED_NAME_MAX = 120;
  var FEED_URL_MAX = 1024;
  var SORT_VALUES = ['priority', 'relevance', 'impact', 'newest'];
  var SEARCH_DEBOUNCE_MS = 320;
  var SUMMARY_LIMIT = 320;
  var RELATIVE_TICK_MS = 60000;

  var FULL_TIME_FMT = new Intl.DateTimeFormat(undefined, {
    weekday: 'long', year: 'numeric', month: 'long', day: 'numeric', hour: '2-digit', minute: '2-digit'
  });
  var TODAY_FMT = new Intl.DateTimeFormat(undefined, {
    weekday: 'long', day: 'numeric', month: 'long', year: 'numeric'
  });
  var SAVED_TIME_FMT = new Intl.DateTimeFormat(undefined, {
    day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit'
  });
  var SHORT_DATE_FMT = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short' });
  var SHORT_DATE_YEAR_FMT = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short', year: 'numeric' });

  var ELEMENT_IDS = [
    'today-label', 'engine-status', 'engine-value', 'engine-detail',
    'fetch-now', 'fetch-spinner', 'fetch-label', 'rerun-reviews', 'rerun-spinner', 'rerun-label',
    'global-banner', 'action-status', 'result-count', 'search-form', 'search-input', 'sort-select',
    'category-rail', 'active-filters', 'feed-region', 'feed-skeleton', 'article-list', 'feed-state',
    'feed-more', 'load-more-error', 'load-more', 'load-more-spinner', 'load-more-label', 'feed-end',
    'interests-loading', 'profile-form', 'interests-input', 'interests-count', 'interests-error',
    'profile-save', 'profile-spinner', 'profile-save-label', 'profile-feedback', 'interests-updated',
    'interests-state', 'feeds-loading', 'feeds-body', 'feeds-list', 'feeds-state', 'feeds-note',
    'feed-feedback', 'feed-form', 'feed-name', 'feed-name-error', 'feed-url', 'feed-url-error',
    'feed-add', 'feed-add-spinner', 'feed-add-label'
  ];

  /* ------------------------------------------------------------------ *
   * State + element cache
   * ------------------------------------------------------------------ */

  var els = {};

  var state = {
    meta: null,
    profile: null,
    feeds: null,
    profileLoaded: false,
    feedsLoaded: false,
    limit: FALLBACK_LIMITS.pageSizeDefault,
    filters: { category: '', subject: '', q: '', sort: 'priority' },
    articles: [],
    total: 0,
    page: 0,
    hasMore: false,
    requestSeq: 0,
    activeRequest: null,
    anonSeq: 0,
    domSeq: 0,
    errors: { meta: null, profile: null, feeds: null, articles: null, more: null },
    busy: {
      boot: true,
      fetch: false,
      rerun: false,
      saveProfile: false,
      addFeed: false,
      removeFeedId: null,
      articles: false,
      more: false,
      loadProfile: false,
      loadFeeds: false
    },
    confirmingFeedId: null,
    expandedSummaries: new Set(),
    openWhy: new Set(),
    searchTimer: null,
    lastLoadedKey: null
  };

  function cacheEls() {
    for (var i = 0; i < ELEMENT_IDS.length; i += 1) {
      var id = ELEMENT_IDS[i];
      var key = id.replace(/-([a-z])/g, function (_, letter) { return letter.toUpperCase(); });
      els[key] = document.getElementById(id);
    }
  }

  /* ------------------------------------------------------------------ *
   * Small DOM + value helpers
   * ------------------------------------------------------------------ */

  function el(tag, options) {
    var opts = options || {};
    var node = document.createElement(tag);
    if (opts.className) node.className = opts.className;
    if (opts.type) node.setAttribute('type', opts.type);
    if (opts.text !== undefined && opts.text !== null) node.textContent = String(opts.text);
    if (opts.attrs) {
      var names = Object.keys(opts.attrs);
      for (var i = 0; i < names.length; i += 1) {
        var name = names[i];
        var value = opts.attrs[name];
        if (value === null || value === undefined || value === false) continue;
        node.setAttribute(name, value === true ? '' : String(value));
      }
    }
    if (opts.children) {
      for (var j = 0; j < opts.children.length; j += 1) {
        if (opts.children[j]) node.append(opts.children[j]);
      }
    }
    return node;
  }

  function clear(node) {
    if (!node) return;
    while (node.firstChild) node.removeChild(node.firstChild);
  }

  function spinner() {
    return el('span', { className: 'spinner', attrs: { 'aria-hidden': 'true' } });
  }

  function setAriaBusy(node, busy) {
    if (!node) return;
    if (busy) node.setAttribute('aria-busy', 'true');
    else node.removeAttribute('aria-busy');
  }

  function asText(value, fallback) {
    if (typeof value === 'string') return value;
    if (typeof value === 'number' && isFinite(value)) return String(value);
    return fallback === undefined ? '' : fallback;
  }

  function toCount(value, fallback) {
    var n = Number(value);
    if (!isFinite(n) || n < 0) return fallback === undefined ? 0 : fallback;
    return Math.round(n);
  }

  function positiveInt(value, fallback) {
    var n = Number(value);
    if (!isFinite(n) || n <= 0) return fallback;
    return Math.floor(n);
  }

  function scoreValue(value) {
    var n = Number(value);
    if (!isFinite(n)) return 0;
    return Math.max(0, Math.min(100, Math.round(n)));
  }

  function asIso(value) {
    if (typeof value !== 'string' || !value.trim()) return null;
    return isNaN(Date.parse(value)) ? null : value;
  }

  function parseDate(value) {
    if (!value) return null;
    var date = new Date(value);
    return isNaN(date.getTime()) ? null : date;
  }

  function plural(count, singular, pluralWord) {
    return count + ' ' + (count === 1 ? singular : (pluralWord || singular + 's'));
  }

  function humanize(value) {
    return String(value).toLowerCase().replace(/[_-]+/g, ' ').replace(/\b[a-z]/g, function (letter) {
      return letter.toUpperCase();
    });
  }

  function prefersReducedMotion() {
    try {
      return Boolean(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
    } catch (error) {
      return false;
    }
  }

  /* Only absolute http(s) URLs become links. Everything else renders as text. */
  function safeHttpUrl(raw) {
    if (typeof raw !== 'string') return null;
    var trimmed = raw.trim();
    if (!trimmed) return null;
    try {
      var url = new URL(trimmed);
      if (url.protocol !== 'http:' && url.protocol !== 'https:') return null;
      return url.href;
    } catch (error) {
      return null;
    }
  }

  function feedHost(raw) {
    if (typeof raw !== 'string' || !raw.trim()) return 'Address unavailable';
    var trimmed = raw.trim();
    try {
      var url = new URL(trimmed);
      if (url.protocol !== 'http:' && url.protocol !== 'https:') return trimmed;
      var host = url.hostname.replace(/^www\./i, '');
      return host || trimmed;
    } catch (error) {
      return trimmed;
    }
  }

  function shortenText(text, limit) {
    if (text.length <= limit) return text;
    var slice = text.slice(0, limit);
    var lastSpace = slice.lastIndexOf(' ');
    var cut = lastSpace > limit * 0.6 ? slice.slice(0, lastSpace) : slice;
    cut = cut.replace(/[\s,;:.\-–—]+$/u, '');
    return cut + '…';
  }

  function errorInfo(error) {
    if (!error) return { message: 'Something went wrong. Try again.', status: null, code: null, network: false };
    return {
      message: typeof error.message === 'string' && error.message.trim() ? error.message.trim() : 'Something went wrong. Try again.',
      status: typeof error.status === 'number' ? error.status : null,
      code: typeof error.code === 'string' ? error.code : null,
      network: Boolean(error.network)
    };
  }

  function isAbort(error) {
    return Boolean(error && error.name === 'AbortError');
  }

  /* ------------------------------------------------------------------ *
   * Time formatting
   * ------------------------------------------------------------------ */

  function relativeText(date, now) {
    var current = now === undefined ? Date.now() : now;
    var diff = current - date.getTime();
    var abs = Math.abs(diff);
    var future = diff < 0;
    if (abs < 45000) return future ? 'in a moment' : 'just now';
    var mins = Math.round(abs / 60000);
    if (mins < 60) return future ? 'in ' + mins + ' min' : mins + ' min ago';
    var hours = Math.round(abs / 3600000);
    if (hours < 24) return future ? 'in ' + hours + ' hr' : hours + ' hr ago';
    var days = Math.round(abs / 86400000);
    if (days <= 1) return future ? 'in 1 day' : 'yesterday';
    if (days < 7) return future ? 'in ' + days + ' days' : days + ' days ago';
    var sameYear = date.getFullYear() === new Date(current).getFullYear();
    return sameYear ? SHORT_DATE_FMT.format(date) : SHORT_DATE_YEAR_FMT.format(date);
  }

  function buildTime(iso, prefix, titlePrefix) {
    var date = parseDate(iso);
    if (!date) return null;
    var time = el('time', { className: 'time' });
    time.setAttribute('datetime', iso);
    time.setAttribute('title', (titlePrefix || 'Time') + ': ' + FULL_TIME_FMT.format(date));
    time.setAttribute('data-relative-iso', iso);
    time.setAttribute('data-relative-prefix', prefix || '');
    time.textContent = (prefix || '') + relativeText(date);
    return time;
  }

  function refreshRelativeTimes() {
    var nodes = document.querySelectorAll('time[data-relative-iso]');
    for (var i = 0; i < nodes.length; i += 1) {
      var node = nodes[i];
      var date = parseDate(node.getAttribute('data-relative-iso'));
      if (!date) continue;
      node.textContent = (node.getAttribute('data-relative-prefix') || '') + relativeText(date);
    }
  }

  function renderToday() {
    try {
      els.todayLabel.textContent = TODAY_FMT.format(new Date());
    } catch (error) {
      els.todayLabel.textContent = 'Today’s brief';
    }
  }

  /* ------------------------------------------------------------------ *
   * API layer
   * ------------------------------------------------------------------ */

  async function api(path, options) {
    var opts = options || {};
    var method = opts.method || 'GET';
    var headers = { Accept: 'application/json' };
    var init = { method: method, headers: headers, credentials: 'same-origin' };
    if (opts.signal) init.signal = opts.signal;
    if (opts.body !== undefined) {
      headers['Content-Type'] = 'application/json';
      init.body = JSON.stringify(opts.body);
    }
    var response;
    try {
      response = await fetch(path, init);
    } catch (error) {
      if (isAbort(error)) throw error;
      var netError = new Error('Can’t reach the server. Check that Keep Me Informed is running, then try again.');
      netError.network = true;
      throw netError;
    }
    var text = '';
    try {
      text = await response.text();
    } catch (error) {
      if (isAbort(error)) throw error;
    }
    var payload = null;
    var unreadable = false;
    if (text) {
      try {
        payload = JSON.parse(text);
      } catch (error) {
        unreadable = true;
      }
    }
    if (!response.ok) {
      var message = payload && typeof payload.message === 'string' && payload.message.trim()
        ? payload.message.trim()
        : 'The server responded with ' + response.status + (response.statusText ? ' ' + response.statusText : '') + '.';
      var httpError = new Error(message);
      httpError.status = response.status;
      httpError.code = payload && typeof payload.code === 'string' ? payload.code : null;
      throw httpError;
    }
    if (unreadable || (payload === null && text)) {
      var bad = new Error('The server sent a response the dashboard couldn’t read.');
      bad.status = response.status;
      throw bad;
    }
    return payload;
  }

  /* ------------------------------------------------------------------ *
   * Normalisers
   * ------------------------------------------------------------------ */

  function normalizeMeta(raw) {
    var source = raw && typeof raw === 'object' ? raw : {};
    var reviewRaw = source.review && typeof source.review === 'object' ? source.review : {};
    var limitsRaw = source.limits && typeof source.limits === 'object' ? source.limits : {};
    var pageSizeMax = positiveInt(limitsRaw.pageSizeMax, FALLBACK_LIMITS.pageSizeMax);
    var categories = [];
    if (Array.isArray(source.categories)) {
      for (var i = 0; i < source.categories.length; i += 1) {
        var item = source.categories[i];
        if (!item || typeof item !== 'object') continue;
        var value = asText(item.value, '').trim();
        var label = asText(item.label, '').trim();
        if (value && label) categories.push({ value: value, label: label });
      }
    }
    return {
      review: {
        mode: asText(reviewRaw.mode, 'auto').toLowerCase(),
        llmConfigured: Boolean(reviewRaw.llmConfigured),
        effectiveEngine: asText(reviewRaw.effectiveEngine, 'heuristic').toLowerCase()
      },
      categories: categories.length ? categories : FALLBACK_CATEGORIES.slice(),
      limits: {
        interestsMax: positiveInt(limitsRaw.interestsMax, FALLBACK_LIMITS.interestsMax),
        interestMaxLength: positiveInt(limitsRaw.interestMaxLength, FALLBACK_LIMITS.interestMaxLength),
        pageSizeMax: pageSizeMax,
        pageSizeDefault: Math.min(pageSizeMax, positiveInt(limitsRaw.pageSizeDefault, FALLBACK_LIMITS.pageSizeDefault)),
        filterMaxLength: positiveInt(limitsRaw.filterMaxLength, FALLBACK_LIMITS.filterMaxLength)
      }
    };
  }

  function effectiveMeta() {
    if (state.meta) return state.meta;
    return {
      review: { mode: 'auto', llmConfigured: false, effectiveEngine: 'heuristic' },
      categories: FALLBACK_CATEGORIES.slice(),
      limits: {
        interestsMax: FALLBACK_LIMITS.interestsMax,
        interestMaxLength: FALLBACK_LIMITS.interestMaxLength,
        pageSizeMax: FALLBACK_LIMITS.pageSizeMax,
        pageSizeDefault: FALLBACK_LIMITS.pageSizeDefault,
        filterMaxLength: FALLBACK_LIMITS.filterMaxLength
      }
    };
  }

  function normalizeProfile(raw, fallbackInterests) {
    var source = raw && typeof raw === 'object' ? raw : {};
    var interests = [];
    if (Array.isArray(source.interests)) {
      for (var i = 0; i < source.interests.length; i += 1) {
        if (typeof source.interests[i] === 'string' && source.interests[i].trim()) {
          interests.push(source.interests[i].trim());
        }
      }
    } else if (Array.isArray(fallbackInterests)) {
      interests = fallbackInterests.slice();
    }
    return { interests: interests, updatedAt: asIso(source.updatedAt) };
  }

  function normalizeFeed(raw) {
    if (!raw || typeof raw !== 'object') return null;
    var id = raw.id !== null && raw.id !== undefined && String(raw.id).trim() !== '' ? String(raw.id) : null;
    var status = raw.lastFetchStatus === 'ok' || raw.lastFetchStatus === 'error' ? raw.lastFetchStatus : null;
    return {
      id: id,
      name: asText(raw.name, '').trim() || 'Unnamed feed',
      url: asText(raw.url, '').trim(),
      active: raw.active !== false,
      lastFetchedAt: asIso(raw.lastFetchedAt),
      lastFetchStatus: status,
      lastFetchMessage: asText(raw.lastFetchMessage, '').trim()
    };
  }

  function normalizeFeedList(raw) {
    var list = [];
    var source = raw && Array.isArray(raw.feeds) ? raw.feeds : [];
    for (var i = 0; i < source.length; i += 1) {
      var feed = normalizeFeed(source[i]);
      if (feed) list.push(feed);
    }
    return list;
  }

  function normalizeArticle(raw, index) {
    if (!raw || typeof raw !== 'object') return null;
    var rawId = raw.id;
    var id = rawId !== null && rawId !== undefined && String(rawId).trim() !== ''
      ? String(rawId)
      : 'anon-' + (state.anonSeq += 1) + '-' + index;
    var subjects = [];
    if (Array.isArray(raw.subjects)) {
      for (var i = 0; i < raw.subjects.length; i += 1) {
        if (typeof raw.subjects[i] === 'string' && raw.subjects[i].trim()) subjects.push(raw.subjects[i].trim());
      }
    }
    return {
      id: id,
      title: asText(raw.title, '').trim() || 'Untitled story',
      url: asText(raw.url, '').trim(),
      source: asText(raw.source, '').trim() || 'Unknown source',
      publishedAt: asIso(raw.publishedAt),
      fetchedAt: asIso(raw.fetchedAt),
      category: asText(raw.category, '').trim(),
      subjects: subjects,
      relevance: scoreValue(raw.relevance),
      impact: scoreValue(raw.impact),
      priority: scoreValue(raw.priority),
      summary: asText(raw.summary, '').trim(),
      relevanceRationale: asText(raw.relevanceRationale, '').trim(),
      impactRationale: asText(raw.impactRationale, '').trim(),
      engine: asText(raw.engine, '').trim(),
      model: asText(raw.model, '').trim(),
      reviewedAt: asIso(raw.reviewedAt)
    };
  }

  function normalizeArticleList(rawItems) {
    var items = [];
    if (!Array.isArray(rawItems)) return items;
    for (var i = 0; i < rawItems.length; i += 1) {
      var article = normalizeArticle(rawItems[i], i);
      if (article) items.push(article);
    }
    return items;
  }

  /* ------------------------------------------------------------------ *
   * Display vocabulary
   * ------------------------------------------------------------------ */

  function categoryLabel(value) {
    if (!value) return 'Uncategorised';
    var categories = effectiveMeta().categories;
    var lower = String(value).toLowerCase();
    for (var i = 0; i < categories.length; i += 1) {
      if (categories[i].value.toLowerCase() === lower) return categories[i].label;
    }
    return humanize(value);
  }

  function engineInfo(engine) {
    var value = typeof engine === 'string' ? engine.trim().toLowerCase() : '';
    if (!value) return null;
    if (value === 'heuristic') {
      return { label: 'Heuristic', className: 'engine-badge--heuristic', title: 'Scored by the deterministic heuristic baseline.' };
    }
    if (value === 'llm') {
      return { label: 'LLM', className: 'engine-badge--llm', title: 'Scored by the configured LLM.' };
    }
    if (value === 'heuristic-fallback') {
      return { label: 'Heuristic fallback', className: 'engine-badge--fallback', title: 'The LLM review failed, so the heuristic fallback scored this story.' };
    }
    return { label: humanize(value), className: 'engine-badge--unknown', title: 'Review engine.' };
  }

  /* ------------------------------------------------------------------ *
   * Query helpers
   * ------------------------------------------------------------------ */

  function currentFiltersKey() {
    var f = state.filters;
    return JSON.stringify([f.category, f.subject, f.q, f.sort]);
  }

  function hasActiveFilters() {
    var f = state.filters;
    return Boolean(f.category || f.subject || f.q);
  }

  function buildArticlesUrl(page) {
    var params = new URLSearchParams();
    var f = state.filters;
    if (f.category) params.set('category', f.category);
    if (f.subject) params.set('subject', f.subject);
    if (f.q) params.set('q', f.q);
    params.set('sort', f.sort || 'priority');
    params.set('page', String(page));
    params.set('limit', String(state.limit || FALLBACK_LIMITS.pageSizeDefault));
    return '/api/articles?' + params.toString();
  }

  /* ------------------------------------------------------------------ *
   * Feedback + status rendering
   * ------------------------------------------------------------------ */

  function fillFeedback(node, tone, title, message, busy) {
    clear(node);
    node.className = 'feedback' + (tone && tone !== 'neutral' ? ' feedback--' + tone : '');
    if (title) node.append(el('strong', { text: title }));
    if (title && message) node.append(document.createTextNode(' '));
    if (message) node.append(document.createTextNode(message));
    if (busy) node.setAttribute('aria-busy', 'true');
    else node.removeAttribute('aria-busy');
    node.hidden = false;
  }

  function setProfileFeedback(options) {
    var opts = options || {};
    fillFeedback(els.profileFeedback, opts.tone || 'neutral', opts.title || '', opts.message || '', Boolean(opts.busy));
  }

  function clearProfileFeedback() {
    clear(els.profileFeedback);
    els.profileFeedback.className = 'feedback';
    els.profileFeedback.hidden = true;
    els.profileFeedback.removeAttribute('aria-busy');
  }

  function setFeedFeedback(options) {
    var opts = options || {};
    fillFeedback(els.feedFeedback, opts.tone || 'neutral', opts.title || '', opts.message || '', Boolean(opts.busy));
  }

  function clearFeedFeedback() {
    clear(els.feedFeedback);
    els.feedFeedback.className = 'feedback';
    els.feedFeedback.hidden = true;
    els.feedFeedback.removeAttribute('aria-busy');
  }

  function setActionStatus(options) {
    var opts = options || {};
    var tone = opts.tone || 'success';
    clear(els.actionStatus);
    els.actionStatus.className = 'status status--' + tone + (opts.busy ? ' status--busy' : '');
    var mark = el('span', { className: 'status-mark', attrs: { 'aria-hidden': 'true' } });
    if (opts.busy) mark.append(spinner());
    else mark.textContent = tone === 'error' || tone === 'warn' ? '!' : tone === 'info' ? 'i' : '✓';
    var copy = el('div', { className: 'status-copy' });
    copy.append(el('p', { className: 'status-title', text: opts.title || 'Update' }));
    if (opts.message) copy.append(el('p', { className: 'status-message', text: opts.message }));
    var notes = Array.isArray(opts.notes) ? opts.notes : [];
    for (var i = 0; i < notes.length; i += 1) copy.append(el('p', { className: 'status-note', text: notes[i] }));
    var failures = Array.isArray(opts.failures) ? opts.failures : [];
    if (failures.length) {
      var list = el('ul', { className: 'status-failures' });
      for (var j = 0; j < failures.length; j += 1) {
        var failure = failures[j] || {};
        var li = el('li');
        li.append(el('strong', { text: failure.feed || 'Feed' }), document.createTextNode(' — ' + (failure.message || 'Couldn’t be read.')));
        list.append(li);
      }
      copy.append(list);
    }
    els.actionStatus.append(mark, copy);
    els.actionStatus.hidden = false;
  }

  /* ------------------------------------------------------------------ *
   * Engine status + category rail + active filter chips
   * ------------------------------------------------------------------ */

  function renderEngineStatus() {
    var meta = state.meta;
    if (!meta) {
      els.engineStatus.className = 'engine engine--unknown';
      if (state.busy.boot && !state.errors.meta) {
        els.engineValue.textContent = 'Checking…';
        els.engineDetail.textContent = 'Asking the server what is active.';
      } else {
        els.engineValue.textContent = 'Engine unavailable';
        els.engineDetail.textContent = 'Couldn’t read review settings.';
      }
      return;
    }
    var review = meta.review || {};
    var mode = asText(review.mode, '').toLowerCase();
    var engine = asText(review.effectiveEngine, '').toLowerCase();
    var llmConfigured = Boolean(review.llmConfigured);
    var modeLabel = mode ? mode.charAt(0).toUpperCase() + mode.slice(1) + ' mode' : 'Review mode';
    if (engine === 'llm') {
      els.engineStatus.className = 'engine engine--llm';
      els.engineValue.textContent = 'LLM review';
      els.engineDetail.textContent = mode === 'auto'
        ? 'Auto mode · heuristic fallback ready'
        : mode === 'llm' ? 'LLM mode · fallback off' : modeLabel + ' · fallback off';
    } else if (engine === 'heuristic') {
      els.engineStatus.className = 'engine engine--heuristic';
      els.engineValue.textContent = 'Heuristic baseline';
      els.engineDetail.textContent = mode === 'auto'
        ? (llmConfigured ? 'Auto mode · LLM standby' : 'Auto mode · no LLM configured')
        : mode === 'heuristic' ? 'Heuristic mode · deterministic baseline' : modeLabel + ' · deterministic baseline';
    } else {
      els.engineStatus.className = 'engine engine--unknown';
      els.engineValue.textContent = 'Engine unknown';
      els.engineDetail.textContent = modeLabel + (engine ? ' · ' + engine : '');
    }
  }

  function renderCategoryRail() {
    var meta = effectiveMeta();
    var options = [{ value: '', label: 'All' }].concat(meta.categories);
    var found = false;
    for (var i = 0; i < options.length; i += 1) {
      if (options[i].value === state.filters.category) { found = true; break; }
    }
    if (!found) state.filters.category = '';
    clear(els.categoryRail);
    for (var j = 0; j < options.length; j += 1) {
      var option = options[j];
      var button = el('button', {
        type: 'button',
        className: 'category-tab',
        text: option.label,
        attrs: {
          'data-category': option.value,
          'aria-pressed': option.value === state.filters.category ? 'true' : 'false'
        }
      });
      els.categoryRail.append(button);
    }
    syncCategoryTabs();
  }

  function syncCategoryTabs() {
    if (!els.categoryRail) return;
    var tabs = els.categoryRail.querySelectorAll('.category-tab');
    for (var i = 0; i < tabs.length; i += 1) {
      var value = tabs[i].getAttribute('data-category') || '';
      tabs[i].setAttribute('aria-pressed', value === state.filters.category ? 'true' : 'false');
    }
  }

  function renderActiveFilters() {
    var f = state.filters;
    var chips = [];
    if (f.category) chips.push({ kind: 'category', kindLabel: 'Category', value: categoryLabel(f.category) });
    if (f.subject) chips.push({ kind: 'subject', kindLabel: 'Subject', value: f.subject });
    if (f.q) chips.push({ kind: 'search', kindLabel: 'Search', value: f.q });
    clear(els.activeFilters);
    if (!chips.length) {
      els.activeFilters.hidden = true;
      return;
    }
    els.activeFilters.hidden = false;
    els.activeFilters.append(el('span', { className: 'active-filters-label', text: 'Filtering by' }));
    for (var i = 0; i < chips.length; i += 1) {
      var chip = chips[i];
      var button = el('button', {
        type: 'button',
        className: 'filter-chip filter-chip--' + chip.kind,
        attrs: { 'data-filter': chip.kind, 'aria-pressed': 'true' }
      });
      button.append(
        el('span', { className: 'chip-kind', text: chip.kindLabel + ':' }),
        el('span', { className: 'chip-value', text: chip.value }),
        el('span', { className: 'sr-only', text: ' Remove filter' }),
        el('span', { className: 'chip-x', text: '×', attrs: { 'aria-hidden': 'true' } })
      );
      els.activeFilters.append(button);
    }
    els.activeFilters.append(el('button', {
      type: 'button',
      className: 'text-btn',
      text: 'Clear all',
      attrs: { 'data-filter': 'all', 'aria-label': 'Clear all filters' }
    }));
  }

  /* ------------------------------------------------------------------ *
   * Feed rendering
   * ------------------------------------------------------------------ */

  function buildState(options) {
    var opts = options || {};
    var wrap = el('div', {
      className: 'state' + (opts.compact ? ' state--compact' : '') + (opts.variant === 'error' ? ' state--error' : '')
    });
    wrap.append(el('span', {
      className: 'state-mark',
      text: opts.variant === 'error' ? '!' : '*',
      attrs: { 'aria-hidden': 'true' }
    }));
    wrap.append(el('h3', { className: 'state-title', text: opts.title || '' }));
    if (opts.copy) wrap.append(el('p', { className: 'state-copy', text: opts.copy }));
    if (opts.actionLabel && typeof opts.onAction === 'function') {
      var actions = el('div', { className: 'state-actions' });
      var button = el('button', {
        type: 'button',
        className: 'btn btn--' + (opts.actionVariant || 'primary'),
        text: opts.actionLabel
      });
      button.addEventListener('click', opts.onAction);
      actions.append(button);
      wrap.append(actions);
    }
    return wrap;
  }

  function showFeedLoading(label) {
    clear(els.articleList);
    els.articleList.hidden = true;
    clear(els.feedState);
    els.feedState.hidden = true;
    els.feedMore.hidden = true;
    els.loadMoreError.hidden = true;
    els.loadMoreError.textContent = '';
    els.feedEnd.hidden = true;
    els.feedSkeleton.hidden = false;
    setAriaBusy(els.feedRegion, true);
    els.resultCount.textContent = label || 'Updating…';
  }

  function updateResultCount() {
    if (state.busy.articles) {
      els.resultCount.textContent = 'Updating…';
      return;
    }
    if (state.errors.articles) {
      els.resultCount.textContent = 'Couldn’t load stories';
      return;
    }
    var shown = state.articles.length;
    var total = Math.max(state.total, shown);
    if (!shown) {
      els.resultCount.textContent = 'No stories';
      return;
    }
    if (total > shown) {
      els.resultCount.textContent = 'Showing ' + shown + ' of ' + plural(total, 'story', 'stories');
      return;
    }
    els.resultCount.textContent = plural(shown, 'story', 'stories');
  }

  function renderFeedResult() {
    els.feedSkeleton.hidden = true;
    var hasItems = state.articles.length > 0;
    if (hasItems) {
      clear(els.feedState);
      els.feedState.hidden = true;
      els.articleList.hidden = false;
      renderArticleList();
      renderFeedMore();
      renderFeedEnd();
    } else {
      els.articleList.hidden = true;
      clear(els.articleList);
      els.feedMore.hidden = true;
      els.loadMoreError.hidden = true;
      els.loadMoreError.textContent = '';
      els.feedEnd.hidden = true;
      els.feedState.hidden = false;
      renderFeedState();
    }
    updateResultCount();
    setAriaBusy(els.feedRegion, Boolean(state.busy.more));
    syncControls();
  }

  function renderFeedState() {
    clear(els.feedState);
    if (state.errors.articles) {
      els.feedState.append(buildState({
        variant: 'error',
        title: 'The briefing couldn’t load.',
        copy: state.errors.articles.message,
        actionLabel: 'Try again',
        onAction: function () { loadArticles({ reset: true, focusAfterLoad: true }); }
      }));
      return;
    }
    if (state.feeds !== null && state.feeds.length === 0) {
      els.feedState.append(buildState({
        variant: 'empty',
        title: 'Nothing on the desk yet.',
        copy: 'Add an RSS or Atom feed and Keep Me Informed will read it, score every story and rank the briefing for you.',
        actionLabel: 'Add a feed',
        onAction: focusFeedForm
      }));
      return;
    }
    if (hasActiveFilters()) {
      els.feedState.append(buildState({
        variant: 'empty',
        title: 'No stories match this brief.',
        copy: 'Try a broader search, another section, or clear the filters to see the full briefing.',
        actionLabel: 'Clear filters',
        actionVariant: 'secondary',
        onAction: function () { clearAllFilters({ focusSearch: true }); }
      }));
      return;
    }
    els.feedState.append(buildState({
      variant: 'empty',
      title: 'No reviewed stories yet.',
      copy: 'Fetch your feeds and Keep Me Informed will review each new story for fit and consequence, then rank it here.',
      actionLabel: 'Fetch now',
      onAction: function (event) { runFetch({ trigger: event.currentTarget }); }
    }));
  }

  function renderFeedMore() {
    var show = state.articles.length > 0 && state.hasMore;
    els.feedMore.hidden = !show;
    if (!show) {
      els.loadMoreError.hidden = true;
      els.loadMoreError.textContent = '';
      return;
    }
    if (state.errors.more) {
      els.loadMoreError.textContent = 'Couldn’t load more stories. ' + state.errors.more.message;
      els.loadMoreError.hidden = false;
    } else {
      els.loadMoreError.textContent = '';
      els.loadMoreError.hidden = true;
    }
  }

  function renderFeedEnd() {
    var show = state.articles.length > 0 && !state.hasMore;
    els.feedEnd.hidden = !show;
    els.feedEnd.textContent = show
      ? 'End of the briefing — ' + plural(state.articles.length, 'story', 'stories') + ' shown'
      : '';
  }

  /* ------------------------------------------------------------------ *
   * Story cards
   * ------------------------------------------------------------------ */

  function buildScore(label, value, modifier) {
    var wrap = el('div', { className: 'score ' + modifier });
    var head = el('div', { className: 'score-head' });
    head.append(el('span', { className: 'score-label', text: label }));
    var valueEl = el('span', { className: 'score-value' });
    valueEl.append(
      document.createTextNode(String(value)),
      el('span', { className: 'score-denom', text: '/100', attrs: { 'aria-hidden': 'true' } }),
      el('span', { className: 'sr-only', text: ' out of 100' })
    );
    head.append(valueEl);
    var bar = el('progress', {
      className: 'score-bar',
      attrs: { max: '100', value: String(value), 'aria-label': label + ' score' }
    });
    bar.textContent = value + ' out of 100';
    wrap.append(head, bar);
    return wrap;
  }

  function buildRationale(label, text) {
    var wrap = el('div', { className: 'rationale' });
    wrap.append(el('h4', { className: 'rationale-title', text: label }));
    var content = (text || '').trim();
    wrap.append(el('p', {
      className: 'rationale-text' + (content ? '' : ' rationale-text--empty'),
      text: content || ('No ' + label.toLowerCase() + ' rationale was recorded for this story.')
    }));
    return wrap;
  }

  function buildWhy(article) {
    var details = el('details', { className: 'why' });
    details.open = state.openWhy.has(article.id);
    var summary = el('summary', { className: 'why-summary' });
    summary.append(
      el('span', { className: 'why-mark', attrs: { 'aria-hidden': 'true' } }),
      el('span', { text: 'Why these scores' })
    );
    var body = el('div', { className: 'why-body' });
    body.append(
      buildRationale('Relevance', article.relevanceRationale),
      buildRationale('Impact', article.impactRationale)
    );
    var footParts = [];
    var engine = engineInfo(article.engine);
    if (engine) footParts.push('Engine: ' + engine.label + (article.model ? ' (' + article.model + ')' : ''));
    var reviewed = parseDate(article.reviewedAt);
    if (reviewed) footParts.push('Reviewed ' + FULL_TIME_FMT.format(reviewed));
    if (footParts.length) body.append(el('p', { className: 'why-footnote', text: footParts.join(' · ') }));
    details.append(summary, body);
    details.addEventListener('toggle', function () {
      if (details.open) state.openWhy.add(article.id);
      else state.openWhy.delete(article.id);
    });
    return details;
  }

  function buildSummary(article) {
    var full = article.summary || '';
    var paragraph = el('p', { className: 'brief-summary' });
    if (!full) {
      paragraph.className = 'brief-summary brief-summary--empty';
      paragraph.textContent = 'No review summary was recorded for this story.';
      return paragraph;
    }
    if (full.length <= SUMMARY_LIMIT) {
      paragraph.textContent = full;
      return paragraph;
    }
    var expanded = state.expandedSummaries.has(article.id);
    var textSpan = el('span', { className: 'summary-text', text: expanded ? full : shortenText(full, SUMMARY_LIMIT) });
    var toggle = el('button', {
      type: 'button',
      className: 'summary-toggle',
      text: expanded ? 'Show less' : 'Read full summary',
      attrs: { 'aria-expanded': expanded ? 'true' : 'false' }
    });
    toggle.addEventListener('click', function () {
      expanded = !expanded;
      if (expanded) state.expandedSummaries.add(article.id);
      else state.expandedSummaries.delete(article.id);
      textSpan.textContent = expanded ? full : shortenText(full, SUMMARY_LIMIT);
      toggle.textContent = expanded ? 'Show less' : 'Read full summary';
      toggle.setAttribute('aria-expanded', expanded ? 'true' : 'false');
    });
    paragraph.append(textSpan, toggle);
    return paragraph;
  }

  function applySubjectFilter(subject) {
    var next = state.filters.subject === subject ? '' : subject;
    state.filters.subject = next;
    renderActiveFilters();
    if (next) {
      var chip = els.activeFilters.querySelector('[data-filter="subject"]');
      if (chip) chip.focus();
      else els.searchInput.focus();
    } else {
      var firstChip = els.activeFilters.querySelector('.filter-chip');
      if (firstChip) firstChip.focus();
      else els.searchInput.focus();
    }
    loadArticles({ reset: true, reason: 'subject' });
  }

  function buildArticleItem(article) {
    var item = el('li', { className: 'brief-item' });
    var titleId = 'story-title-' + article.id.replace(/[^A-Za-z0-9_-]/g, '-') + '-' + (state.domSeq += 1);
    var card = el('article', {
      className: 'brief-card',
      attrs: { 'aria-labelledby': titleId, tabindex: '-1', 'data-article-id': article.id }
    });

    var rail = el('div', { className: 'brief-rail' });
    rail.append(el('span', { className: 'rail-label', text: 'Priority' }));
    var railScore = el('span', { className: 'rail-score' });
    railScore.append(
      document.createTextNode(String(article.priority)),
      el('span', { className: 'rail-max', text: '/100', attrs: { 'aria-hidden': 'true' } }),
      el('span', { className: 'sr-only', text: ' out of 100' })
    );
    rail.append(railScore);

    var body = el('div', { className: 'brief-body' });

    var meta = el('div', { className: 'brief-meta' });
    meta.append(el('span', { className: 'category-tag', text: categoryLabel(article.category) }));
    meta.append(el('span', { className: 'brief-source', text: article.source }));
    var timeSource = article.publishedAt || article.fetchedAt;
    if (timeSource) {
      var time = buildTime(
        timeSource,
        article.publishedAt ? '' : 'Fetched ',
        article.publishedAt ? 'Published' : 'Fetched'
      );
      if (time) meta.append(time);
    }
    var engine = engineInfo(article.engine);
    if (engine) {
      var badge = el('span', { className: 'engine-badge ' + engine.className, attrs: { title: engine.title } });
      badge.append(el('span', { className: 'sr-only', text: 'Review engine: ' }), document.createTextNode(engine.label));
      meta.append(badge);
    }
    body.append(meta);

    var title = el('h3', { className: 'brief-title', attrs: { id: titleId } });
    var safeUrl = safeHttpUrl(article.url);
    if (safeUrl) {
      var link = el('a', {
        className: 'brief-headline',
        attrs: { href: safeUrl, target: '_blank', rel: 'noopener noreferrer' }
      });
      link.append(
        document.createTextNode(article.title),
        el('span', { className: 'headline-ext', text: '↗', attrs: { 'aria-hidden': 'true' } }),
        el('span', { className: 'sr-only', text: ' (opens in new tab)' })
      );
      title.append(link);
    } else {
      title.append(el('span', { className: 'brief-headline brief-headline--plain', text: article.title }));
    }
    body.append(title);

    body.append(buildSummary(article));

    if (article.subjects.length) {
      var chipGroup = el('div', { className: 'subject-chips', attrs: { role: 'group', 'aria-label': 'Subjects' } });
      for (var i = 0; i < article.subjects.length; i += 1) {
        var subject = article.subjects[i];
        var pressed = state.filters.subject === subject;
        var chip = el('button', {
          type: 'button',
          className: 'subject-chip',
          attrs: {
            'aria-pressed': pressed ? 'true' : 'false',
            'aria-label': 'Filter by subject: ' + subject,
            'data-subject': subject
          }
        });
        if (pressed) chip.append(el('span', { className: 'chip-check', text: '✓', attrs: { 'aria-hidden': 'true' } }));
        chip.append(document.createTextNode(subject));
        (function (value) {
          chip.addEventListener('click', function () { applySubjectFilter(value); });
        })(subject);
        chipGroup.append(chip);
      }
      body.append(chipGroup);
    }

    var scores = el('div', { className: 'scores' });
    scores.append(
      buildScore('Relevance', article.relevance, 'score--relevance'),
      buildScore('Impact', article.impact, 'score--impact')
    );
    body.append(scores);

    body.append(buildWhy(article));

    card.append(rail, body);
    item.append(card);
    return item;
  }

  function renderArticleList() {
    clear(els.articleList);
    state.domSeq = 0;
    var fragment = document.createDocumentFragment();
    for (var i = 0; i < state.articles.length; i += 1) {
      fragment.append(buildArticleItem(state.articles[i]));
    }
    els.articleList.append(fragment);
  }

  function appendArticleNodes(items) {
    var nodes = [];
    var fragment = document.createDocumentFragment();
    for (var i = 0; i < items.length; i += 1) {
      var node = buildArticleItem(items[i]);
      nodes.push(node);
      fragment.append(node);
    }
    els.articleList.append(fragment);
    return nodes;
  }

  function focusFirstNewStory(nodes) {
    if (nodes && nodes.length) {
      var link = nodes[0].querySelector('.brief-headline');
      if (link && typeof link.focus === 'function') {
        link.focus();
        return;
      }
      var card = nodes[0].querySelector('.brief-card');
      if (card && typeof card.focus === 'function') {
        card.focus();
        return;
      }
    }
    if (state.hasMore) {
      if (!els.loadMore.hidden && !els.loadMore.disabled) els.loadMore.focus();
    } else {
      focusFeedContent();
    }
  }

  function focusFeedContent() {
    if (!els.articleList.hidden) {
      var link = els.articleList.querySelector('.brief-headline');
      if (link) { link.focus(); return; }
    }
    if (!els.feedState.hidden) {
      var stateButton = els.feedState.querySelector('.btn');
      if (stateButton) { stateButton.focus(); return; }
    }
    els.searchInput.focus();
  }

  function focusFirstStoryOrSearch() {
    if (!els.articleList.hidden) {
      var link = els.articleList.querySelector('.brief-headline');
      if (link) { link.focus(); return; }
    }
    els.searchInput.focus();
  }

  function restoreFocusAfterAction(trigger) {
    var active = document.activeElement;
    if (active && active !== document.body && active !== document.documentElement) return;
    if (trigger && trigger.isConnected && !trigger.disabled) {
      trigger.focus({ preventScroll: true });
      return;
    }
    focusFeedContent();
  }

  /* ------------------------------------------------------------------ *
   * Sidebar: interests
   * ------------------------------------------------------------------ */

  function parseInterests(text) {
    var raw = String(text || '').split(/[\n,]+/);
    var seen = new Set();
    var interests = [];
    for (var i = 0; i < raw.length; i += 1) {
      var entry = raw[i].trim();
      if (!entry) continue;
      var key = entry.toLowerCase();
      if (seen.has(key)) continue;
      seen.add(key);
      interests.push(entry);
    }
    return { interests: interests };
  }

  function clearInterestsError() {
    els.interestsError.hidden = true;
    els.interestsError.textContent = '';
    els.interestsInput.removeAttribute('aria-invalid');
  }

  function showInterestsError(message) {
    els.interestsError.textContent = message;
    els.interestsError.hidden = false;
    els.interestsInput.setAttribute('aria-invalid', 'true');
  }

  function updateInterestsCounter() {
    var count = parseInterests(els.interestsInput.value).interests.length;
    var max = effectiveMeta().limits.interestsMax;
    els.interestsCount.textContent = count + ' of ' + max + ' topics';
    if (count > max) els.interestsCount.classList.add('counter--over');
    else els.interestsCount.classList.remove('counter--over');
  }

  function populateProfileForm(profile, options) {
    var opts = options || {};
    els.interestsInput.value = (profile.interests || []).join('\n');
    clearInterestsError();
    if (opts.clearFeedback) clearProfileFeedback();
    updateInterestsCounter();
    var when = parseDate(profile.updatedAt);
    if (when) {
      els.interestsUpdated.textContent = 'Last saved ' + SAVED_TIME_FMT.format(when);
      els.interestsUpdated.setAttribute('title', 'Last saved: ' + FULL_TIME_FMT.format(when));
    } else {
      els.interestsUpdated.textContent = '';
      els.interestsUpdated.removeAttribute('title');
    }
  }

  function renderProfilePanel() {
    var hasProfile = state.profile !== null;
    var loading = state.busy.loadProfile || (state.busy.boot && !state.errors.profile);
    if (hasProfile) {
      els.interestsLoading.hidden = true;
      els.interestsState.hidden = true;
      clear(els.interestsState);
      els.profileForm.hidden = false;
      return;
    }
    if (loading) {
      els.interestsLoading.hidden = false;
      els.profileForm.hidden = true;
      els.interestsState.hidden = true;
      clear(els.interestsState);
      return;
    }
    els.interestsLoading.hidden = true;
    els.profileForm.hidden = true;
    els.interestsState.hidden = false;
    clear(els.interestsState);
    els.interestsState.append(buildState({
      compact: true,
      variant: 'error',
      title: 'Interests couldn’t load.',
      copy: state.errors.profile ? state.errors.profile.message : 'Something went wrong while loading your profile.',
      actionLabel: 'Try again',
      actionVariant: 'secondary',
      onAction: function () { retryProfile(); }
    }));
  }

  function onInterestsInput() {
    updateInterestsCounter();
    clearInterestsError();
    clearProfileFeedback();
  }

  function buildProfileReviewSummary(review) {
    var r = review && typeof review === 'object' ? review : {};
    var attempted = toCount(r.attempted, 0);
    var reviewed = toCount(r.reviewed, 0);
    var failed = toCount(r.failed, 0);
    var fallbackUsed = toCount(r.fallbackUsed, 0);
    if (attempted === 0) {
      return {
        tone: 'success',
        title: 'Interests saved.',
        message: 'No existing stories to re-review yet — new stories will be scored against your new interests.'
      };
    }
    var message = reviewed + ' of ' + attempted + ' existing ' + (attempted === 1 ? 'story' : 'stories') + ' re-reviewed' +
      (failed > 0 ? ', ' + failed + ' failed' : '') + '.';
    if (fallbackUsed > 0) message += ' ' + plural(fallbackUsed, 'story', 'stories') + ' used the heuristic fallback.';
    return {
      tone: failed > 0 ? 'warn' : 'success',
      title: failed > 0 ? 'Interests saved, with review issues.' : 'Interests saved & stories re-reviewed.',
      message: message
    };
  }

  async function onProfileSubmit(event) {
    event.preventDefault();
    if (isMutationBusy()) return;
    clearInterestsError();
    clearProfileFeedback();
    var parsed = parseInterests(els.interestsInput.value);
    var limits = effectiveMeta().limits;
    var error = '';
    if (parsed.interests.length === 0) {
      error = 'Add at least one interest — a topic, beat or theme you want to follow.';
    } else {
      var tooLong = null;
      for (var i = 0; i < parsed.interests.length; i += 1) {
        if (parsed.interests[i].length > limits.interestMaxLength) { tooLong = parsed.interests[i]; break; }
      }
      if (tooLong) {
        error = 'Each interest must be ' + limits.interestMaxLength + ' characters or fewer. Shorten “' + shortenText(tooLong, 42) + '”.';
      } else if (parsed.interests.length > limits.interestsMax) {
        error = 'Add at most ' + limits.interestsMax + ' interests — that is ' + parsed.interests.length + ' after removing duplicates.';
      }
    }
    if (error) {
      showInterestsError(error);
      els.interestsInput.focus();
      return;
    }
    var trigger = els.profileSave;
    state.busy.saveProfile = true;
    syncControls();
    setProfileFeedback({
      tone: 'info',
      busy: true,
      title: 'Saving interests.',
      message: 'Re-scoring existing stories against your updated profile…'
    });
    try {
      var response = await api('/api/profile', { method: 'PUT', body: { interests: parsed.interests } });
      var profile = normalizeProfile(response && response.profile, parsed.interests);
      var changed = Boolean(response && response.changed);
      state.profile = profile;
      state.profileLoaded = true;
      state.errors.profile = null;
      if (changed) {
        var summary = buildProfileReviewSummary(response && response.review);
        populateProfileForm(profile);
        setProfileFeedback(summary);
        await loadArticles({ reset: true, reason: 'profile-saved' });
      } else {
        populateProfileForm(profile);
        setProfileFeedback({
          tone: 'neutral',
          title: 'No changes to save.',
          message: 'Your interests are unchanged, so nothing was re-reviewed.'
        });
      }
      refreshBanner();
    } catch (error) {
      var info = errorInfo(error);
      setProfileFeedback({
        tone: 'error',
        title: 'Couldn’t save your interests.',
        message: info.message || 'Try again in a moment.'
      });
      if (info.status === 400) {
        els.interestsInput.setAttribute('aria-invalid', 'true');
        els.interestsInput.focus();
      }
    } finally {
      state.busy.saveProfile = false;
      syncControls();
      if (document.activeElement === document.body || document.activeElement === document.documentElement) {
        restoreFocusAfterAction(trigger);
      }
    }
  }

  /* ------------------------------------------------------------------ *
   * Sidebar: feeds
   * ------------------------------------------------------------------ */

  function renderFeedsPanel() {
    var feeds = state.feeds;
    var loading = state.busy.loadFeeds || (state.busy.boot && feeds === null && !state.errors.feeds);
    if (feeds === null) {
      if (loading) {
        els.feedsLoading.hidden = false;
        els.feedsBody.hidden = true;
        els.feedsNote.textContent = 'The sources your briefing is built from.';
        return;
      }
      els.feedsLoading.hidden = true;
      els.feedsBody.hidden = false;
      els.feedsList.hidden = true;
      clear(els.feedsList);
      els.feedsState.hidden = false;
      clear(els.feedsState);
      els.feedsState.append(buildState({
        compact: true,
        variant: 'error',
        title: 'Feeds couldn’t load.',
        copy: state.errors.feeds ? state.errors.feeds.message : 'Something went wrong while loading your feeds.',
        actionLabel: 'Try again',
        actionVariant: 'secondary',
        onAction: function () { retryFeeds(); }
      }));
      els.feedsNote.textContent = 'The sources your briefing is built from.';
      return;
    }
    els.feedsLoading.hidden = true;
    els.feedsBody.hidden = false;
    if (feeds.length === 0) {
      els.feedsList.hidden = true;
      clear(els.feedsList);
      els.feedsState.hidden = false;
      clear(els.feedsState);
      els.feedsState.append(buildState({
        compact: true,
        variant: 'empty',
        title: 'No feeds yet.',
        copy: 'Add a source and it will be fetched, read and ranked alongside the rest of your briefing.',
        actionLabel: 'Add your first feed',
        actionVariant: 'secondary',
        onAction: focusFeedForm
      }));
    } else {
      els.feedsState.hidden = true;
      clear(els.feedsState);
      els.feedsList.hidden = false;
      renderFeedList();
    }
    els.feedsNote.textContent = feeds.length + ' ' + (feeds.length === 1 ? 'feed' : 'feeds') + ' in your briefing.';
  }

  function findRemoveButton(feedId) {
    var buttons = els.feedsList.querySelectorAll('[data-action="remove"]');
    for (var i = 0; i < buttons.length; i += 1) {
      if (buttons[i].getAttribute('data-feed-id') === feedId) return buttons[i];
    }
    return null;
  }

  function buildFeedItem(feed) {
    var item = el('li', { className: 'feed-item', attrs: { 'data-feed-id': feed.id === null ? '' : feed.id } });
    var head = el('div', { className: 'feed-head' });
    var main = el('div', { className: 'feed-main' });
    var titleRow = el('div', { className: 'feed-title-row' });
    var confirming = state.confirmingFeedId !== null && state.confirmingFeedId === feed.id;

    var statusKind = 'neutral';
    var statusLabel = 'Not fetched yet.';
    var timePrefix = null;
    var timeTitle = null;
    if (!feed.active) {
      statusLabel = 'Inactive — skipped during fetches.';
      statusKind = 'neutral';
    } else if (feed.lastFetchedAt && feed.lastFetchStatus === 'ok') {
      statusKind = 'ok';
      timePrefix = 'Last fetched ';
      timeTitle = 'Last fetched';
    } else if (feed.lastFetchedAt && feed.lastFetchStatus === 'error') {
      statusKind = 'error';
      timePrefix = 'Last fetch failed ';
      timeTitle = 'Last fetch failed';
    }

    titleRow.append(
      el('span', { className: 'status-dot status-dot--' + statusKind, attrs: { 'aria-hidden': 'true' } }),
      el('span', { className: 'feed-name', text: feed.name })
    );
    main.append(titleRow);
    main.append(el('span', {
      className: 'feed-host',
      text: feedHost(feed.url),
      attrs: feed.url ? { title: feed.url } : null
    }));

    var statusLine = el('p', { className: 'feed-status' + (statusKind === 'error' ? ' feed-status--error' : '') });
    if (timePrefix) {
      var time = buildTime(feed.lastFetchedAt, timePrefix, timeTitle);
      if (time) statusLine.append(time);
      else statusLine.textContent = timeTitle + '.';
    } else {
      statusLine.textContent = statusLabel;
    }
    main.append(statusLine);

    if (feed.lastFetchMessage && (statusKind === 'ok' || statusKind === 'error')) {
      main.append(el('p', {
        className: 'feed-message',
        text: feed.lastFetchMessage,
        attrs: { title: feed.lastFetchMessage }
      }));
    }

    head.append(main);
    if (!confirming && feed.id !== null) {
      var remove = el('button', {
        type: 'button',
        className: 'feed-remove',
        text: 'Remove',
        attrs: { 'data-action': 'remove', 'data-feed-id': feed.id, 'aria-label': 'Remove feed: ' + feed.name }
      });
      remove.addEventListener('click', function () { requestRemoveFeed(feed); });
      head.append(remove);
    }
    item.append(head);

    if (confirming) {
      var removing = state.busy.removeFeedId !== null && state.busy.removeFeedId === feed.id;
      var confirm = el('div', {
        className: 'feed-confirm',
        attrs: { role: 'group', 'aria-label': 'Confirm removing feed: ' + feed.name }
      });
      confirm.append(el('p', {
        className: 'feed-confirm-text',
        text: 'Remove “' + feed.name + '” and its stories from the briefing?'
      }));
      var actions = el('div', { className: 'feed-confirm-actions' });
      var cancel = el('button', {
        type: 'button',
        className: 'btn btn--ghost btn--small',
        text: 'Cancel',
        attrs: { 'data-action': 'cancel-remove', 'data-feed-id': feed.id }
      });
      cancel.disabled = removing;
      cancel.addEventListener('click', function () { cancelRemoveFeed(feed.id); });
      var confirmButton = el('button', {
        type: 'button',
        className: 'btn btn--danger btn--small',
        attrs: { 'data-action': 'confirm-remove', 'data-feed-id': feed.id }
      });
      if (removing) confirmButton.append(spinner(), document.createTextNode('Removing…'));
      else confirmButton.textContent = 'Remove feed';
      confirmButton.disabled = removing || isMutationBusy();
      confirmButton.addEventListener('click', function () { confirmRemoveFeed(feed); });
      actions.append(cancel, confirmButton);
      confirm.append(actions);
      item.append(confirm);
    }

    return item;
  }

  function renderFeedList() {
    clear(els.feedsList);
    var feeds = state.feeds || [];
    var fragment = document.createDocumentFragment();
    for (var i = 0; i < feeds.length; i += 1) fragment.append(buildFeedItem(feeds[i]));
    els.feedsList.append(fragment);
  }

  function focusFeedsPanel() {
    var firstRemove = els.feedsList.querySelector('[data-action="remove"]');
    if (firstRemove) { firstRemove.focus(); return; }
    var stateButton = els.feedsState.querySelector('.btn');
    if (stateButton) { stateButton.focus(); return; }
    els.feedName.focus();
  }

  function focusRemoveButton(feedId) {
    var button = findRemoveButton(feedId);
    if (button && !button.disabled) { button.focus(); return; }
    focusFeedsPanel();
  }

  function focusAddedFeed(feedId) {
    if (feedId !== null && feedId !== undefined) {
      var button = findRemoveButton(feedId);
      if (button && !button.disabled) { button.focus(); return; }
    }
    var anyRemove = els.feedsList.querySelector('[data-action="remove"]');
    if (anyRemove && !anyRemove.disabled) { anyRemove.focus(); return; }
    els.feedName.focus();
  }

  function focusFeedForm() {
    els.feedName.focus();
    try {
      if (typeof els.feedName.scrollIntoView === 'function') {
        els.feedName.scrollIntoView({ block: 'center', behavior: prefersReducedMotion() ? 'auto' : 'smooth' });
      }
    } catch (error) {
      /* older browsers: focus alone is enough */
    }
  }

  function requestRemoveFeed(feed) {
    if (isMutationBusy() || feed.id === null) return;
    state.confirmingFeedId = feed.id;
    clearFeedFeedback();
    renderFeedList();
    syncControls();
    var cancel = els.feedsList.querySelector('[data-action="cancel-remove"]');
    if (cancel) cancel.focus();
  }

  function cancelRemoveFeed(feedId) {
    if (state.confirmingFeedId === null) return;
    state.confirmingFeedId = null;
    clearFeedFeedback();
    renderFeedList();
    syncControls();
    var button = findRemoveButton(feedId === undefined ? null : feedId);
    if (button && !button.disabled) button.focus();
    else focusFeedsPanel();
  }

  async function confirmRemoveFeed(feed) {
    if (isMutationBusy() || state.busy.removeFeedId !== null || feed.id === null) return;
    state.busy.removeFeedId = feed.id;
    syncControls();
    renderFeedList();
    syncControls();
    var alreadyGone = false;
    try {
      await api('/api/feeds/' + encodeURIComponent(feed.id), { method: 'DELETE' });
    } catch (error) {
      if (error && error.status === 404) {
        alreadyGone = true;
      } else {
        state.busy.removeFeedId = null;
        state.confirmingFeedId = null;
        renderFeedList();
        syncControls();
        setFeedFeedback({
          tone: 'error',
          title: 'Couldn’t remove “' + feed.name + '”.',
          message: (error && error.message) || 'Try again in a moment.'
        });
        focusRemoveButton(feed.id);
        return;
      }
    }
    var oldList = state.feeds || [];
    var oldIndex = -1;
    for (var i = 0; i < oldList.length; i += 1) {
      if (oldList[i].id === feed.id) { oldIndex = i; break; }
    }
    state.busy.removeFeedId = null;
    state.confirmingFeedId = null;
    if (state.feeds !== null) {
      state.feeds = state.feeds.filter(function (item) { return item.id !== feed.id; });
    }
    renderFeedsPanel();
    setFeedFeedback({
      tone: alreadyGone ? 'info' : 'success',
      title: alreadyGone ? 'That feed was already removed.' : 'Feed removed.',
      message: alreadyGone ? '' : '“' + feed.name + '” and its stories are out of the briefing.'
    });
    syncControls();
    await Promise.allSettled([
      loadFeeds(),
      loadArticles({ reset: true, reason: 'feed-removed' })
    ]);
    var remaining = state.feeds || [];
    if (remaining.length > 0) {
      var buttons = els.feedsList.querySelectorAll('[data-action="remove"]');
      var target = buttons[Math.min(Math.max(oldIndex, 0), buttons.length - 1)] || buttons[buttons.length - 1];
      if (target && !target.disabled) target.focus();
      else focusFeedsPanel();
    } else {
      var cta = els.feedsState.querySelector('.btn');
      if (cta) cta.focus();
      else els.feedName.focus();
    }
  }

  function clearFeedFieldError(field) {
    var input = field === 'name' ? els.feedName : els.feedUrl;
    var errorEl = field === 'name' ? els.feedNameError : els.feedUrlError;
    errorEl.hidden = true;
    errorEl.textContent = '';
    input.removeAttribute('aria-invalid');
  }

  function clearFeedFieldErrors() {
    clearFeedFieldError('name');
    clearFeedFieldError('url');
  }

  function setFeedFieldError(field, message) {
    var input = field === 'name' ? els.feedName : els.feedUrl;
    var errorEl = field === 'name' ? els.feedNameError : els.feedUrlError;
    errorEl.textContent = message;
    errorEl.hidden = false;
    input.setAttribute('aria-invalid', 'true');
  }

  function onFeedInput(field) {
    clearFeedFieldError(field);
    if (!els.feedFeedback.hidden && els.feedFeedback.classList.contains('feedback--error')) clearFeedFeedback();
  }

  function onFeedsKeydown(event) {
    if (event.key === 'Escape' && state.confirmingFeedId !== null) {
      event.preventDefault();
      cancelRemoveFeed(state.confirmingFeedId);
    }
  }

  async function onFeedSubmit(event) {
    event.preventDefault();
    if (isMutationBusy()) return;
    clearFeedFieldErrors();
    clearFeedFeedback();
    var name = els.feedName.value.trim();
    var url = els.feedUrl.value.trim();
    var nameError = '';
    var urlError = '';
    if (!name) nameError = 'Give the feed a name, such as “BBC News”.';
    else if (name.length > FEED_NAME_MAX) nameError = 'Keep the name to ' + FEED_NAME_MAX + ' characters or fewer.';
    if (!url) urlError = 'Paste the feed’s RSS or Atom address.';
    else if (url.length > FEED_URL_MAX) urlError = 'That address is too long. Use one under ' + FEED_URL_MAX + ' characters.';
    else if (!safeHttpUrl(url)) urlError = 'Enter a full address starting with http:// or https://.';
    if (nameError || urlError) {
      if (nameError) setFeedFieldError('name', nameError);
      if (urlError) setFeedFieldError('url', urlError);
      (nameError ? els.feedName : els.feedUrl).focus();
      return;
    }

    state.busy.addFeed = true;
    syncControls();
    var created;
    try {
      created = await api('/api/feeds', { method: 'POST', body: { name: name, url: url } });
    } catch (error) {
      state.busy.addFeed = false;
      syncControls();
      var info = errorInfo(error);
      if (info.status === 409 || info.code === 'feed_already_exists') {
        setFeedFieldError('url', info.message || 'That feed is already on your list.');
        els.feedUrl.focus();
      } else if (info.status === 400) {
        setFeedFeedback({
          tone: 'error',
          title: 'That feed couldn’t be added.',
          message: info.message || 'Check the name and address, then try again.'
        });
        els.feedUrl.focus();
      } else {
        setFeedFeedback({
          tone: 'error',
          title: 'Couldn’t add that feed.',
          message: info.message || 'Try again in a moment.'
        });
        restoreFocusAfterAction(els.feedAdd);
      }
      return;
    }

    els.feedName.value = '';
    els.feedUrl.value = '';
    clearFeedFieldErrors();
    var createdFeed = normalizeFeed(created) || {
      id: null, name: name, url: url, active: true,
      lastFetchedAt: null, lastFetchStatus: null, lastFetchMessage: ''
    };
    if (createdFeed.id !== null) {
      var current = state.feeds || [];
      var next = current.filter(function (item) { return item.id !== createdFeed.id; });
      next.push(createdFeed);
      state.feeds = next;
      state.feedsLoaded = true;
      state.errors.feeds = null;
      renderFeedsPanel();
    }
    setFeedFeedback({ tone: 'success', title: 'Feed added.', message: 'Fetching its stories now…' });
    syncControls();
    await loadFeeds();
    state.busy.addFeed = false;
    await runFetch({ reason: 'add', addedFeedName: createdFeed.name });
    setFeedFeedback({
      tone: 'success',
      title: 'Feed added.',
      message: '“' + createdFeed.name + '” is now in your briefing.'
    });
    focusAddedFeed(createdFeed.id);
    syncControls();
  }

  /* ------------------------------------------------------------------ *
   * Loading
   * ------------------------------------------------------------------ */

  async function loadMeta() {
    try {
      var raw = await api('/api/meta');
      state.meta = normalizeMeta(raw);
      state.errors.meta = null;
    } catch (error) {
      state.errors.meta = errorInfo(error);
    } finally {
      applyMeta();
      refreshBanner();
    }
    return state.errors.meta === null;
  }

  function applyMeta() {
    var meta = effectiveMeta();
    var limit = Math.max(1, Math.min(meta.limits.pageSizeMax, meta.limits.pageSizeDefault || FALLBACK_LIMITS.pageSizeDefault));
    state.limit = limit;
    if (els.searchInput) els.searchInput.maxLength = meta.limits.filterMaxLength;
    renderEngineStatus();
    renderCategoryRail();
    renderActiveFilters();
  }

  async function loadProfile(options) {
    var opts = options || {};
    state.busy.loadProfile = true;
    state.errors.profile = null;
    if (state.profile === null) {
      renderProfilePanel();
      syncControls();
    }
    try {
      var raw = await api('/api/profile');
      var profile = normalizeProfile(raw, []);
      state.profile = profile;
      state.profileLoaded = true;
      state.errors.profile = null;
      populateProfileForm(profile, { clearFeedback: true });
    } catch (error) {
      state.errors.profile = errorInfo(error);
    } finally {
      state.busy.loadProfile = false;
      renderProfilePanel();
      syncControls();
      refreshBanner();
      if (opts.focusAfter) {
        if (state.profile !== null) els.interestsInput.focus();
        else {
          var stateButton = els.interestsState.querySelector('.btn');
          if (stateButton) stateButton.focus();
        }
      }
    }
    return state.errors.profile === null;
  }

  async function loadFeeds(options) {
    var opts = options || {};
    state.busy.loadFeeds = true;
    state.errors.feeds = null;
    if (state.feeds === null) {
      renderFeedsPanel();
      syncControls();
    }
    try {
      var raw = await api('/api/feeds');
      var list = normalizeFeedList(raw);
      state.feeds = list;
      state.feedsLoaded = true;
      state.errors.feeds = null;
      if (state.confirmingFeedId !== null && !list.some(function (feed) { return feed.id === state.confirmingFeedId; })) {
        state.confirmingFeedId = null;
      }
    } catch (error) {
      state.errors.feeds = errorInfo(error);
    } finally {
      state.busy.loadFeeds = false;
      renderFeedsPanel();
      syncControls();
      refreshBanner();
      if (opts.focusAfter) focusFeedsPanel();
    }
    return state.errors.feeds === null;
  }

  function abortActiveArticleRequest() {
    var active = state.activeRequest;
    if (active && active.controller) {
      try { active.controller.abort(); } catch (error) { /* ignore */ }
    }
    state.activeRequest = null;
  }

  async function loadArticles(options) {
    var opts = options || {};
    var key = currentFiltersKey();
    abortActiveArticleRequest();
    var controller = new AbortController();
    var token = { controller: controller, seq: (state.requestSeq += 1), kind: 'reset' };
    state.activeRequest = token;
    state.busy.articles = true;
    state.busy.more = false;
    state.errors.articles = null;
    state.errors.more = null;
    state.lastLoadedKey = null;
    state.articles = [];
    state.total = 0;
    state.page = 0;
    state.hasMore = false;
    showFeedLoading(state.busy.boot ? 'Loading stories…' : 'Updating…');
    syncControls();
    try {
      var data = await api(buildArticlesUrl(0), { signal: controller.signal });
      if (state.activeRequest !== token || key !== currentFiltersKey()) {
        if (state.activeRequest === token) state.activeRequest = null;
        return;
      }
      var items = normalizeArticleList(data && data.items);
      state.activeRequest = null;
      state.busy.articles = false;
      state.errors.articles = null;
      state.lastLoadedKey = key;
      state.articles = items;
      state.total = Math.max(items.length, toCount(data && data.total, items.length));
      state.page = toCount(data && data.page, 0);
      state.hasMore = Boolean(data && data.hasMore);
      renderFeedResult();
      refreshBanner();
      syncControls();
      if (opts.focusAfterLoad) focusFeedContent();
    } catch (error) {
      if (isAbort(error) || state.activeRequest !== token) return;
      state.activeRequest = null;
      if (key !== currentFiltersKey()) {
        /* Filters moved while this request was in flight; the debounced request takes over. */
        state.busy.articles = true;
        return;
      }
      state.busy.articles = false;
      state.errors.articles = errorInfo(error);
      state.articles = [];
      state.total = 0;
      state.page = 0;
      state.hasMore = false;
      state.lastLoadedKey = null;
      renderFeedResult();
      refreshBanner();
      syncControls();
      if (opts.focusAfterLoad) focusFeedContent();
    }
  }

  async function loadMoreArticles() {
    if (state.busy.more || state.busy.articles || !state.hasMore || state.errors.articles || state.activeRequest !== null) return;
    var key = currentFiltersKey();
    var controller = new AbortController();
    var token = { controller: controller, seq: (state.requestSeq += 1), kind: 'more' };
    state.activeRequest = token;
    state.busy.more = true;
    state.errors.more = null;
    setAriaBusy(els.feedRegion, true);
    renderFeedMore();
    syncControls();
    var nextPage = state.page + 1;
    try {
      var data = await api(buildArticlesUrl(nextPage), { signal: controller.signal });
      if (state.activeRequest !== token || key !== currentFiltersKey()) {
        if (state.activeRequest === token) {
          /* Filters moved while this page was loading; clear the busy state so a later
             debounced request (or a revert to the same filters) never sees a stuck button. */
          state.activeRequest = null;
          state.busy.more = false;
          state.errors.more = null;
          setAriaBusy(els.feedRegion, false);
          renderFeedMore();
          syncControls();
        }
        return;
      }
      var existingIds = new Set();
      for (var i = 0; i < state.articles.length; i += 1) existingIds.add(state.articles[i].id);
      var incoming = normalizeArticleList(data && data.items).filter(function (article) {
        return !existingIds.has(article.id);
      });
      state.activeRequest = null;
      state.busy.more = false;
      state.errors.more = null;
      state.page = toCount(data && data.page, nextPage);
      state.total = Math.max(state.articles.length + incoming.length, toCount(data && data.total, state.total));
      state.hasMore = Boolean(data && data.hasMore);
      state.lastLoadedKey = key;
      var nodes = appendArticleNodes(incoming);
      state.articles = state.articles.concat(incoming);
      renderFeedMore();
      renderFeedEnd();
      updateResultCount();
      setAriaBusy(els.feedRegion, false);
      syncControls();
      focusFirstNewStory(nodes);
    } catch (error) {
      if (isAbort(error) || state.activeRequest !== token) return;
      state.activeRequest = null;
      state.busy.more = false;
      if (key !== currentFiltersKey()) {
        state.errors.more = null;
        setAriaBusy(els.feedRegion, false);
        renderFeedMore();
        syncControls();
        return;
      }
      state.errors.more = errorInfo(error);
      setAriaBusy(els.feedRegion, false);
      renderFeedMore();
      syncControls();
      if (document.activeElement === document.body || document.activeElement === document.documentElement) {
        if (!els.loadMore.hidden && !els.loadMore.disabled) els.loadMore.focus({ preventScroll: true });
      }
    }
  }

  async function retryProfile() {
    if (state.busy.loadProfile || state.errors.profile === null) return;
    await loadProfile({ focusAfter: true });
  }

  async function retryFeeds() {
    if (state.busy.loadFeeds || state.errors.feeds === null) return;
    await loadFeeds({ focusAfter: true });
  }

  /* ------------------------------------------------------------------ *
   * Banner (load errors) + retry
   * ------------------------------------------------------------------ */

  function refreshBanner() {
    if (state.busy.boot) return;
    if (!els.globalBanner) return;
    var failed = [];
    if (state.errors.meta) failed.push({ label: 'Review settings', error: state.errors.meta });
    if (state.errors.profile) failed.push({ label: 'Your interests', error: state.errors.profile });
    if (state.errors.feeds) failed.push({ label: 'Feeds', error: state.errors.feeds });
    if (state.errors.articles) failed.push({ label: 'The briefing', error: state.errors.articles });
    if (!failed.length) {
      if (!els.globalBanner.hidden || els.globalBanner.firstChild) {
        clear(els.globalBanner);
        els.globalBanner.removeAttribute('data-signature');
        els.globalBanner.hidden = true;
      }
      return;
    }
    var allNetwork = true;
    var signatureParts = [];
    for (var i = 0; i < failed.length; i += 1) {
      if (!failed[i].error.network) allNetwork = false;
      signatureParts.push(failed[i].label + '|' + (failed[i].error.network ? 'net' : 'http') + '|' + failed[i].error.message);
    }
    var signature = signatureParts.join(';');
    if (!els.globalBanner.hidden && els.globalBanner.getAttribute('data-signature') === signature) return;

    var multiple = failed.length > 1;
    var title;
    var message = '';
    if (!multiple) {
      title = failed[0].label + ' couldn’t load.';
      message = failed[0].error.message;
    } else if (allNetwork) {
      title = 'We can’t reach the server.';
      message = 'Keep Me Informed isn’t responding. Check that the app is running, then try again.';
    } else {
      title = 'Some of the dashboard couldn’t load.';
      message = 'The rest of the page is still usable. Retry to fill in the gaps.';
    }
    clear(els.globalBanner);
    els.globalBanner.append(el('span', { className: 'banner-mark', text: '!', attrs: { 'aria-hidden': 'true' } }));
    var copy = el('div', { className: 'banner-copy' });
    copy.append(el('p', { className: 'banner-title', text: title }));
    copy.append(el('p', { className: 'banner-message', text: message }));
    if (multiple && !allNetwork) {
      var list = el('ul', { className: 'banner-list' });
      for (var j = 0; j < failed.length; j += 1) {
        var li = el('li');
        li.append(el('strong', { text: failed[j].label }), document.createTextNode(' — ' + failed[j].error.message));
        list.append(li);
      }
      copy.append(list);
    }
    els.globalBanner.append(copy);
    var retry = el('button', {
      type: 'button',
      className: 'btn btn--secondary btn--small',
      text: 'Retry',
      attrs: { 'data-action': 'retry-load' }
    });
    retry.addEventListener('click', function () { retryFailedLoads(retry); });
    els.globalBanner.append(retry);
    els.globalBanner.setAttribute('data-signature', signature);
    els.globalBanner.hidden = false;
  }

  async function retryFailedLoads(trigger) {
    if (state.busy.boot) return;
    var failedArticles = Boolean(state.errors.articles);
    var needMeta = state.meta === null || Boolean(state.errors.meta);
    var needProfile = state.profile === null || Boolean(state.errors.profile);
    var needFeeds = state.feeds === null || Boolean(state.errors.feeds);
    state.busy.boot = true;
    syncControls();
    var tasks = [];
    if (needMeta) tasks.push(loadMeta());
    if (needProfile) tasks.push(loadProfile());
    if (needFeeds) tasks.push(loadFeeds());
    await Promise.allSettled(tasks);
    var reloadArticles = failedArticles || state.articles.length === 0;
    if (reloadArticles) await loadArticles({ reset: true });
    state.busy.boot = false;
    syncControls();
    refreshBanner();
    if (els.globalBanner.hidden) {
      if (reloadArticles) focusFeedContent();
      else els.searchInput.focus();
    } else {
      var retry = els.globalBanner.querySelector('[data-action="retry-load"]');
      if (retry && retry !== trigger) retry.focus();
    }
  }

  /* ------------------------------------------------------------------ *
   * Fetch + re-review actions
   * ------------------------------------------------------------------ */

  function buildFetchSummary(report) {
    var source = report && typeof report === 'object' ? report : {};
    var ingestion = source.ingestion && typeof source.ingestion === 'object' ? source.ingestion : {};
    var review = source.review && typeof source.review === 'object' ? source.review : {};
    var attempted = toCount(ingestion.feedsAttempted, 0);
    var succeeded = toCount(ingestion.feedsSucceeded, 0);
    var failedFeeds = toCount(ingestion.feedsFailed, 0);
    var newArticles = toCount(ingestion.newArticles, 0);
    var reviewed = toCount(review.reviewed, 0);
    var reviewAttempted = toCount(review.attempted, 0);
    var reviewFailed = toCount(review.failed, 0);
    var fallbackUsed = toCount(review.fallbackUsed, 0);
    var failures = [];
    if (Array.isArray(ingestion.failures)) {
      for (var i = 0; i < ingestion.failures.length; i += 1) {
        var failure = ingestion.failures[i];
        if (!failure || typeof failure !== 'object') continue;
        failures.push({
          feed: asText(failure.feed, 'Feed'),
          message: asText(failure.message, 'Couldn’t be read.')
        });
      }
    }
    var notes = [];
    if (fallbackUsed > 0) notes.push(plural(fallbackUsed, 'story', 'stories') + ' used the heuristic fallback.');
    if (attempted === 0) {
      return {
        tone: 'info',
        title: 'No active feeds to fetch',
        message: 'Add a feed, or check that your feeds are active, then fetch again.',
        notes: notes,
        failures: failures
      };
    }
    var parts = [succeeded + ' of ' + attempted + ' ' + (attempted === 1 ? 'feed' : 'feeds') + ' read', plural(newArticles, 'new story', 'new stories')];
    if (reviewAttempted > 0 || reviewed > 0) {
      parts.push(plural(reviewed, 'story', 'stories') + ' reviewed' + (reviewFailed > 0 ? ', ' + reviewFailed + ' failed' : ''));
    } else {
      notes.push('No new stories needed review.');
    }
    var hasIssues = failedFeeds > 0 || failures.length > 0 || reviewFailed > 0;
    return {
      tone: hasIssues ? 'warn' : 'success',
      title: hasIssues ? 'Fetch finished with issues' : 'Fetch complete',
      message: parts.join(' · ') + '.',
      notes: notes,
      failures: failures
    };
  }

  function buildRerunSummary(report) {
    var source = report && report.review && typeof report.review === 'object'
      ? report.review
      : (report && typeof report === 'object' ? report : {});
    var attempted = toCount(source.attempted, 0);
    var reviewed = toCount(source.reviewed, 0);
    var failed = toCount(source.failed, 0);
    var fallbackUsed = toCount(source.fallbackUsed, 0);
    if (attempted === 0) {
      return {
        tone: 'info',
        title: 'Nothing to re-review yet',
        message: 'No stored stories were available to review. Fetch some stories first.'
      };
    }
    var notes = [];
    if (fallbackUsed > 0) notes.push(plural(fallbackUsed, 'story', 'stories') + ' used the heuristic fallback.');
    var allFailed = failed > 0 && reviewed === 0;
    return {
      tone: failed > 0 ? (allFailed ? 'error' : 'warn') : 'success',
      title: allFailed ? 'Re-review failed' : failed > 0 ? 'Re-review finished with issues' : 'Re-review complete',
      message: reviewed + ' of ' + attempted + ' ' + (attempted === 1 ? 'story' : 'stories') + ' re-reviewed' +
        (failed > 0 ? ', ' + failed + ' failed' : '') + '.',
      notes: notes
    };
  }

  async function runFetch(options) {
    var opts = options || {};
    var reason = opts.reason || 'manual';
    var trigger = opts.trigger || null;
    if (isMutationBusy()) return;
    state.busy.fetch = true;
    syncControls();
    setActionStatus({
      tone: 'info',
      busy: true,
      title: 'Fetching feeds',
      message: 'Reading active feeds and reviewing new stories. This can take a moment.'
    });
    try {
      var report = await api('/api/ingestion/run', { method: 'POST' });
      setActionStatus(buildFetchSummary(report));
      await Promise.allSettled([
        loadFeeds(),
        loadArticles({ reset: true, reason: 'fetch' })
      ]);
    } catch (error) {
      var info = errorInfo(error);
      if (info.status === 409 || info.code === 'ingestion_in_progress') {
        setActionStatus({
          tone: 'info',
          title: 'A refresh is already running',
          message: info.message || 'Another fetch is in progress. Try again in a moment.'
        });
      } else {
        setActionStatus({
          tone: 'error',
          title: reason === 'add' ? 'Feed added, but the first fetch failed' : 'Fetch failed',
          message: info.message || 'The fetch didn’t complete. Try again in a moment.'
        });
      }
      if (reason === 'add') {
        await Promise.allSettled([
          loadFeeds(),
          loadArticles({ reset: true, reason: 'fetch' })
        ]);
      }
    } finally {
      state.busy.fetch = false;
      syncControls();
      if (reason !== 'add') restoreFocusAfterAction(trigger);
    }
  }

  async function runRerun(trigger) {
    if (isMutationBusy()) return;
    state.busy.rerun = true;
    syncControls();
    setActionStatus({
      tone: 'info',
      busy: true,
      title: 'Re-reviewing stories',
      message: 'Scoring every stored story again against your current interests. This can take a moment.'
    });
    try {
      var report = await api('/api/reviews/rerun', { method: 'POST' });
      setActionStatus(buildRerunSummary(report));
      await loadArticles({ reset: true, reason: 'rerun' });
    } catch (error) {
      var info = errorInfo(error);
      if (info.status === 409 || info.code === 'review_in_progress') {
        setActionStatus({
          tone: 'info',
          title: 'A re-review is already running',
          message: info.message || 'Another re-review is in progress. Try again in a moment.'
        });
      } else {
        setActionStatus({
          tone: 'error',
          title: 'Re-review failed',
          message: info.message || 'The re-review didn’t complete. Try again in a moment.'
        });
      }
    } finally {
      state.busy.rerun = false;
      syncControls();
      restoreFocusAfterAction(trigger);
    }
  }

  /* ------------------------------------------------------------------ *
   * Filter handlers
   * ------------------------------------------------------------------ */

  function clearSearchTimer() {
    if (state.searchTimer !== null) {
      window.clearTimeout(state.searchTimer);
      state.searchTimer = null;
    }
  }

  function onSearchSubmit(event) {
    event.preventDefault();
    clearSearchTimer();
    var next = els.searchInput.value.trim();
    if (next !== state.filters.q) {
      state.filters.q = next;
      renderActiveFilters();
    }
    loadArticles({ reset: true, reason: 'search' });
  }

  function onSearchInput() {
    var next = els.searchInput.value.trim();
    if (next === state.filters.q) return;
    state.filters.q = next;
    renderActiveFilters();
    clearSearchTimer();
    state.searchTimer = window.setTimeout(function () {
      state.searchTimer = null;
      if (currentFiltersKey() === state.lastLoadedKey && !state.errors.articles && !state.busy.articles) return;
      loadArticles({ reset: true, reason: 'search' });
    }, SEARCH_DEBOUNCE_MS);
  }

  function onSortChange() {
    var value = els.sortSelect.value;
    var next = SORT_VALUES.indexOf(value) >= 0 ? value : 'priority';
    if (next === state.filters.sort) return;
    state.filters.sort = next;
    loadArticles({ reset: true, reason: 'sort' });
  }

  function onCategoryClick(event) {
    var target = event.target && event.target.closest ? event.target.closest('button[data-category]') : null;
    if (!target) return;
    var next = target.getAttribute('data-category') || '';
    if (next === state.filters.category) return;
    state.filters.category = next;
    syncCategoryTabs();
    renderActiveFilters();
    loadArticles({ reset: true, reason: 'category' });
  }

  function clearAllFilters(options) {
    var opts = options || {};
    clearSearchTimer();
    state.filters.category = '';
    state.filters.subject = '';
    state.filters.q = '';
    els.searchInput.value = '';
    syncCategoryTabs();
    renderActiveFilters();
    if (opts.focusSearch) els.searchInput.focus();
    loadArticles({ reset: true, reason: 'clear-filters' });
  }

  function onActiveFilterClick(event) {
    var target = event.target && event.target.closest ? event.target.closest('button[data-filter]') : null;
    if (!target) return;
    var kind = target.getAttribute('data-filter');
    if (kind === 'all') {
      clearAllFilters({ focusSearch: true });
      return;
    }
    if (kind === 'category') {
      state.filters.category = '';
      syncCategoryTabs();
    } else if (kind === 'subject') {
      state.filters.subject = '';
    } else if (kind === 'search') {
      state.filters.q = '';
      els.searchInput.value = '';
      clearSearchTimer();
    }
    renderActiveFilters();
    els.searchInput.focus();
    loadArticles({ reset: true, reason: 'filter-removed' });
  }

  /* ------------------------------------------------------------------ *
   * Controls sync
   * ------------------------------------------------------------------ */

  function isMutationBusy() {
    return state.busy.boot ||
      state.busy.fetch ||
      state.busy.rerun ||
      state.busy.saveProfile ||
      state.busy.addFeed ||
      state.busy.removeFeedId !== null;
  }

  function syncControls() {
    if (!els.fetchNow) return;
    var busy = isMutationBusy();
    var noFeeds = state.feeds !== null && state.feeds.length === 0;

    els.fetchNow.disabled = busy || noFeeds;
    setAriaBusy(els.fetchNow, state.busy.fetch);
    els.fetchSpinner.hidden = !state.busy.fetch;
    els.fetchLabel.textContent = state.busy.fetch ? 'Fetching…' : 'Fetch now';
    if (noFeeds && !busy) els.fetchNow.setAttribute('title', 'Add a feed first');
    else els.fetchNow.removeAttribute('title');

    els.rerunReviews.disabled = busy;
    setAriaBusy(els.rerunReviews, state.busy.rerun);
    els.rerunSpinner.hidden = !state.busy.rerun;
    els.rerunLabel.textContent = state.busy.rerun ? 'Re-reviewing…' : 'Re-review';

    var hasProfile = state.profile !== null;
    els.profileSave.disabled = busy || !hasProfile;
    setAriaBusy(els.profileSave, state.busy.saveProfile);
    els.profileSpinner.hidden = !state.busy.saveProfile;
    els.profileSaveLabel.textContent = state.busy.saveProfile ? 'Saving & re-reviewing…' : 'Save interests & re-review';
    els.interestsInput.disabled = state.busy.saveProfile || !hasProfile;

    els.feedAdd.disabled = busy;
    setAriaBusy(els.feedAdd, state.busy.addFeed);
    els.feedAddSpinner.hidden = !state.busy.addFeed;
    els.feedAddLabel.textContent = state.busy.addFeed ? 'Adding…' : 'Add feed & fetch';
    els.feedName.disabled = state.busy.addFeed || state.busy.boot;
    els.feedUrl.disabled = state.busy.addFeed || state.busy.boot;

    var removeButtons = els.feedsList.querySelectorAll('[data-action="remove"], [data-action="confirm-remove"]');
    for (var i = 0; i < removeButtons.length; i += 1) removeButtons[i].disabled = busy;
    var cancelButtons = els.feedsList.querySelectorAll('[data-action="cancel-remove"]');
    for (var j = 0; j < cancelButtons.length; j += 1) {
      cancelButtons[j].disabled = state.busy.removeFeedId !== null && state.busy.removeFeedId === cancelButtons[j].getAttribute('data-feed-id');
    }

    els.loadMore.disabled = state.busy.articles || state.busy.more;
    setAriaBusy(els.loadMore, state.busy.more);
    els.loadMoreSpinner.hidden = !state.busy.more;
    els.loadMoreLabel.textContent = state.busy.more ? 'Loading more…' : (state.errors.more ? 'Try again' : 'Load more stories');

    setAriaBusy(els.feedRegion, Boolean(state.busy.articles || state.busy.more || (!els.feedSkeleton.hidden && state.busy.boot)));
  }

  /* ------------------------------------------------------------------ *
   * Events + boot
   * ------------------------------------------------------------------ */

  function bindEvents() {
    els.searchForm.addEventListener('submit', onSearchSubmit);
    els.searchInput.addEventListener('input', onSearchInput);
    els.sortSelect.addEventListener('change', onSortChange);
    els.categoryRail.addEventListener('click', onCategoryClick);
    els.activeFilters.addEventListener('click', onActiveFilterClick);
    els.fetchNow.addEventListener('click', function () { runFetch({ trigger: els.fetchNow }); });
    els.rerunReviews.addEventListener('click', function () { runRerun(els.rerunReviews); });
    els.loadMore.addEventListener('click', loadMoreArticles);
    els.profileForm.addEventListener('submit', onProfileSubmit);
    els.interestsInput.addEventListener('input', onInterestsInput);
    els.feedForm.addEventListener('submit', onFeedSubmit);
    els.feedName.addEventListener('input', function () { onFeedInput('name'); });
    els.feedUrl.addEventListener('input', function () { onFeedInput('url'); });
    els.feedsList.addEventListener('keydown', onFeedsKeydown);
  }

  async function bootstrap() {
    state.busy.boot = true;
    syncControls();
    renderEngineStatus();
    await Promise.allSettled([
      loadMeta(),
      loadProfile(),
      loadFeeds()
    ]);
    await loadArticles({ reset: true });
    state.busy.boot = false;
    syncControls();
    refreshBanner();
  }

  function init() {
    cacheEls();
    if (!els.fetchNow || !els.feedRegion) return Promise.resolve();
    bindEvents();
    renderToday();
    window.setInterval(refreshRelativeTimes, RELATIVE_TICK_MS);
    syncControls();
    return bootstrap();
  }

  init().catch(function (error) {
    state.busy.boot = false;
    state.errors.articles = errorInfo(error);
    try {
      syncControls();
      refreshBanner();
    } catch (ignored) {
      /* Leave whatever was painted; the error banner is a best effort here. */
    }
  });
})();
