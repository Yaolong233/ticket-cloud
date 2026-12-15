(() => {
  'use strict';

  const ERROR_MESSAGES = {
    INVALID_ARGUMENT: '请求参数不合法，请检查输入',
    AUTH_REQUIRED: '请先登录后再操作',
    BAD_CREDENTIALS: '用户名或密码错误',
    ADMIN_REQUIRED: '需要管理员权限',
    CSRF_INVALID: '安全令牌已失效，请重试',
    SHOW_NOT_FOUND: '演出不存在或尚未公开',
    SESSION_NOT_FOUND: '场次不存在或未公开',
    ORDER_NOT_FOUND: '订单不存在',
    USERNAME_TAKEN: '用户名已被占用',
    IDEMPOTENCY_CONFLICT: '幂等键冲突，请重新选座提交',
    SALE_UNAVAILABLE: '当前场次未在售卖时间内或已停售',
    SEAT_UNAVAILABLE: '所选座位已被他人抢占，已为您刷新座位图',
    QUOTA_EXCEEDED: '超过当前场次每人限购数量',
    ORDER_EXPIRED: '订单已过期，座位已释放',
    STATE_CONFLICT: '当前状态不允许此操作',
    WAITLIST_NOT_FOUND: '候补记录不存在',
    WAITLIST_ALREADY_ACTIVE: '该场次此区域已有进行中的候补申请',
    RATE_LIMITED: '请求过于频繁，请稍后重试',
    TEMPORARILY_UNAVAILABLE: '服务繁忙，请稍后重试',
    INTERNAL_ERROR: '系统内部错误，请稍后重试'
  };

  const state = {
    csrf: null,
    user: null,
    showsPage: 1,
    showsSize: 10,
    showsTotal: 0,
    currentShow: null,
    currentSessions: [],
    currentSession: null,
    currentSeats: [],
    seatMapMode: 'MANUAL', // 'MANUAL' | 'AUTO'
    compactMeta: null,
    selectedSeatIds: new Set(),
    idempotencyKey: null,
    idempotencySignature: null,
    ordersPage: 1,
    ordersSize: 10,
    ordersTotal: 0,
    activeOrder: null,
    countdownTimer: null
  };

  const $ = (id) => document.getElementById(id);

  let toastTimer = null;
  function showToast(message, type = 'info') {
    const el = $('toast');
    el.textContent = message;
    el.className = `toast show ${type === 'error' ? 'error' : type === 'success' ? 'success' : ''}`;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => {
      el.classList.remove('show');
    }, 3600);
  }

  function escapeHtml(str) {
    if (str == null) return '';
    return String(str)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function formatTime(iso) {
    if (!iso) return '-';
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return iso;
    return d.toLocaleString('zh-CN', { hour12: false });
  }

  function generateUuid() {
    if (window.crypto && typeof window.crypto.randomUUID === 'function') {
      return window.crypto.randomUUID();
    }
    return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
      const r = (Math.random() * 16) | 0;
      const v = c === 'x' ? r : (r & 0x3) | 0x8;
      return v.toString(16);
    });
  }

  async function refreshCsrf() {
    const res = await fetch('/api/v1/auth/csrf', {
      method: 'GET',
      credentials: 'same-origin'
    });
    if (!res.ok) {
      throw new Error('获取 CSRF 令牌失败');
    }
    state.csrf = await res.json();
    return state.csrf;
  }

  async function ensureCsrf() {
    if (!state.csrf || !state.csrf.token) {
      await refreshCsrf();
    }
    return state.csrf;
  }

  async function apiFetch(url, options = {}, retriedCsrf = false) {
    const method = (options.method || 'GET').toUpperCase();
    const headers = new Headers(options.headers || {});

    if (method !== 'GET' && method !== 'HEAD') {
      const csrf = await ensureCsrf();
      headers.set(csrf.headerName || 'X-CSRF-TOKEN', csrf.token);
    }

    let body = options.body;
    if (body && typeof body === 'object' && !(body instanceof URLSearchParams) && !(body instanceof FormData)) {
      if (!headers.has('Content-Type')) {
        headers.set('Content-Type', 'application/json');
      }
      body = JSON.stringify(body);
    }

    const res = await fetch(url, {
      ...options,
      method,
      headers,
      body,
      credentials: 'same-origin'
    });

    const contentType = res.headers.get('content-type') || '';
    let data = null;
    if (res.status !== 204) {
      if (contentType.includes('application/json')) {
        try {
          data = await res.json();
        } catch (_) {
          data = null;
        }
      } else {
        const text = await res.text();
        data = text || null;
      }
    }

    if (!res.ok) {
      const code = data?.error?.code || null;
      const serverMsg = data?.error?.message || null;
      const requestId = data?.requestId || null;

      if (res.status === 403 && code === 'CSRF_INVALID' && !retriedCsrf) {
        await refreshCsrf();
        return apiFetch(url, options, true);
      }

      if (res.status === 401 && code === 'AUTH_REQUIRED' && url !== '/api/v1/auth/me') {
        state.user = null;
        renderAuthState();
      }

      const err = new Error(serverMsg || ERROR_MESSAGES[code] || `请求失败 (${res.status})`);
      err.status = res.status;
      err.code = code;
      err.requestId = requestId;
      err.data = data;
      throw err;
    }

    return { status: res.status, data };
  }

  function formatApiError(err) {
    const base = err.message || ERROR_MESSAGES[err.code] || '操作失败';
    return err.requestId ? `${base} [${err.requestId}]` : base;
  }

  // ---------- 认证与会话 ----------
  function renderAuthState() {
    const statusEl = $('userStatusText');
    const logoutBtn = $('logoutBtn');
    const adminLink = $('adminNavLink');
    const authCard = $('authCard');

    if (state.user) {
      statusEl.innerHTML = `已登录：<strong>${escapeHtml(state.user.username)}</strong> <span class="badge badge-role">${escapeHtml(state.user.role)}</span>`;
      logoutBtn.classList.remove('hidden');
      authCard.classList.add('hidden');
      if (state.user.role === 'ADMIN') {
        adminLink.classList.remove('hidden');
      } else {
        adminLink.classList.add('hidden');
      }
    } else {
      statusEl.textContent = '未登录';
      logoutBtn.classList.add('hidden');
      adminLink.classList.add('hidden');
      authCard.classList.remove('hidden');
      $('ordersContainer').innerHTML = '<div class="muted">登录后查看本人订单</div>';
      $('ordersPagination').classList.add('hidden');
      $('waitlistsContainer').innerHTML = '<div class="muted">登录后查看本人候补记录</div>';
      clearActiveOrder();
    }
    updateCheckoutBar();
  }

  async function loadCurrentUser() {
    try {
      const { data } = await apiFetch('/api/v1/auth/me');
      state.user = data;
    } catch (_) {
      state.user = null;
    }
    renderAuthState();
    if (state.user) {
      await Promise.all([loadMyOrders(1), loadMyWaitlists()]);
    }
  }

  async function handleLogin(e) {
    e.preventDefault();
    const username = $('loginUsername').value.trim();
    const password = $('loginPassword').value;
    try {
      const params = new URLSearchParams();
      params.set('username', username);
      params.set('password', password);
      await apiFetch('/api/v1/auth/login', {
        method: 'POST',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
        body: params
      });
      await refreshCsrf();
      await loadCurrentUser();
      showToast('登录成功', 'success');
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  async function handleRegister(e) {
    e.preventDefault();
    const username = $('regUsername').value.trim();
    const password = $('regPassword').value;
    try {
      await apiFetch('/api/v1/auth/register', {
        method: 'POST',
        body: { username, password }
      });
      showToast('注册成功，请使用刚注册的账号登录', 'success');
      $('loginUsername').value = username;
      $('loginPassword').value = password;
      switchAuthTab('login');
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  async function handleLogout() {
    try {
      await apiFetch('/api/v1/auth/logout', { method: 'POST' });
      await refreshCsrf();
      state.user = null;
      renderAuthState();
      showToast('已退出登录', 'success');
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  function switchAuthTab(tab) {
    const isLogin = tab === 'login';
    $('tabLoginBtn').classList.toggle('active', isLogin);
    $('tabRegisterBtn').classList.toggle('active', !isLogin);
    $('loginForm').classList.toggle('hidden', !isLogin);
    $('registerForm').classList.toggle('hidden', isLogin);
  }

  // ---------- 演出与场次 ----------
  async function loadShows(page = state.showsPage) {
    try {
      const { data } = await apiFetch(`/api/v1/shows?page=${page}&size=${state.showsSize}`);
      state.showsPage = data.page;
      state.showsTotal = data.total;
      renderShowsList(data.items || []);
    } catch (err) {
      $('showsList').innerHTML = `<div class="muted">${escapeHtml(formatApiError(err))}</div>`;
    }
  }

  function renderShowsList(items) {
    const container = $('showsList');
    if (!items.length) {
      container.innerHTML = '<div class="muted">暂无公开演出</div>';
    } else {
      container.innerHTML = items.map((show) => {
        const active = state.currentShow && state.currentShow.id === show.id ? 'active' : '';
        return `
          <div class="list-item ${active}" data-show-id="${escapeHtml(show.id)}">
            <div style="font-weight:700;">${escapeHtml(show.title)}</div>
            <div class="muted" style="margin-top:4px;">${escapeHtml(show.description || '暂无简介')}</div>
          </div>
        `;
      }).join('');
      container.querySelectorAll('.list-item').forEach((el) => {
        el.addEventListener('click', () => {
          const show = items.find((s) => s.id === el.dataset.showId);
          if (show) selectShow(show);
        });
      });
    }
    const totalPages = Math.max(1, Math.ceil(state.showsTotal / state.showsSize));
    $('showsPageInfo').textContent = `第 ${state.showsPage} / ${totalPages} 页（共 ${state.showsTotal} 条）`;
    $('showsPrevBtn').disabled = state.showsPage <= 1;
    $('showsNextBtn').disabled = state.showsPage >= totalPages;
  }

  async function selectShow(show) {
    state.currentShow = show;
    state.currentSession = null;
    resetSelection();
    $('seatMapSection').classList.add('hidden');
    $('selectedShowTitle').textContent = show.title;
    $('selectedShowDesc').textContent = show.description || '暂无简介';
    document.querySelectorAll('#showsList .list-item').forEach((el) => {
      el.classList.toggle('active', el.dataset.showId === show.id);
    });

    try {
      const { data } = await apiFetch(`/api/v1/shows/${show.id}/sessions`);
      state.currentSessions = data || [];
      renderSessionsList();
    } catch (err) {
      $('sessionsList').innerHTML = `<div class="muted">${escapeHtml(formatApiError(err))}</div>`;
    }
  }

  function renderSessionsList() {
    const container = $('sessionsList');
    if (!state.currentSessions.length) {
      container.innerHTML = '<div class="muted">该演出暂无公开场次</div>';
      return;
    }
    container.innerHTML = state.currentSessions.map((session) => {
      const active = state.currentSession && state.currentSession.id === session.id ? 'active' : '';
      const statusClass = `badge-${session.status.toLowerCase()}`;
      return `
        <div class="list-item ${active}" data-session-id="${escapeHtml(session.id)}">
          <div style="display:flex; justify-content:space-between; align-items:center; gap:8px;">
            <strong>${escapeHtml(session.venueName)}</strong>
            <span class="badge ${statusClass}">${escapeHtml(session.status)}</span>
          </div>
          <div class="muted" style="margin-top:4px;">
            开演：${escapeHtml(formatTime(session.startTime))} · 限购：${session.maxBuyLimit} 张
          </div>
          <div class="muted">
            售卖窗口：${escapeHtml(formatTime(session.saleStartTime))} ~ ${escapeHtml(formatTime(session.saleEndTime))}
          </div>
        </div>
      `;
    }).join('');

    container.querySelectorAll('.list-item').forEach((el) => {
      el.addEventListener('click', () => {
        const session = state.currentSessions.find((s) => s.id === el.dataset.sessionId);
        if (session) selectSession(session);
      });
    });
  }

  // ---------- 选座与幂等键管理 ----------
  function computeIntentSignature() {
    if (!state.currentSession) return null;
    if (state.seatMapMode === 'AUTO') {
      const zoneCode = $('autoZoneSelect')?.value || '';
      const count = $('autoCountSelect')?.value || '';
      if (!zoneCode || !count) return null;
      return `AUTO:${state.currentSession.id}:${zoneCode.toUpperCase()}:${count}`;
    }
    if (state.selectedSeatIds.size === 0) return null;
    const sorted = Array.from(state.selectedSeatIds).sort((a, b) => Number(a) - Number(b));
    return `MANUAL:${state.currentSession.id}:${sorted.join(',')}`;
  }

  function switchSeatMode(mode) {
    state.seatMapMode = mode;
    const isAuto = mode === 'AUTO';
    $('modeManualBtn').classList.toggle('active', !isAuto);
    $('modeAutoBtn').classList.toggle('active', isAuto);
    $('autoSelectPanel').classList.toggle('hidden', !isAuto);
    syncIdempotencyKey();
    updateCheckoutBar();
  }

  function decodeCompactSeats(compact) {
    const binary = compact.availability ? atob(compact.availability) : '';
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) {
      bytes[i] = binary.charCodeAt(i);
    }
    return (compact.layout || []).map((item) => {
      const offset = item.seatOffset;
      const isAvailable = offset >= 0
        && (offset >> 3) < bytes.length
        && (((bytes[offset >> 3] >> (offset & 7)) & 1) === 1);
      return {
        ...item,
        status: isAvailable ? 'AVAILABLE' : 'SOLD'
      };
    });
  }

  function populateAutoZones() {
    const select = $('autoZoneSelect');
    if (!select) return;
    const prev = select.value;
    const zoneMap = new Map();
    for (const s of state.currentSeats) {
      if (!zoneMap.has(s.zoneCode)) {
        zoneMap.set(s.zoneCode, { code: s.zoneCode, name: s.zoneName, available: 0, total: 0 });
      }
      const z = zoneMap.get(s.zoneCode);
      z.total++;
      if (s.status === 'AVAILABLE') z.available++;
    }
    const zones = Array.from(zoneMap.values());
    select.innerHTML = zones.map((z) => (
      `<option value="${escapeHtml(z.code)}">${escapeHtml(z.code)} 区 · ${escapeHtml(z.name)}（可售 ${z.available}/${z.total}）</option>`
    )).join('');
    if (prev && zoneMap.has(prev)) {
      select.value = prev;
    }
    const maxCount = Math.min(4, state.currentSession?.maxBuyLimit || 4);
    const countSelect = $('autoCountSelect');
    if (countSelect) {
      Array.from(countSelect.options).forEach((opt) => {
        opt.disabled = Number(opt.value) > maxCount;
      });
      if (Number(countSelect.value) > maxCount) {
        countSelect.value = String(maxCount);
      }
    }
  }

  function syncIdempotencyKey() {
    const sig = computeIntentSignature();
    if (!sig) {
      state.idempotencySignature = null;
      state.idempotencyKey = null;
    } else if (sig !== state.idempotencySignature) {
      state.idempotencySignature = sig;
      state.idempotencyKey = generateUuid();
    }
    $('idempotencyKeyDisplay').textContent = state.idempotencyKey || '-';
  }

  function resetSelection() {
    state.selectedSeatIds.clear();
    syncIdempotencyKey();
    updateCheckoutBar();
  }

  async function selectSession(session) {
    state.currentSession = session;
    resetSelection();
    renderSessionsList();
    $('seatMapSection').classList.remove('hidden');
    $('seatMapTitle').textContent = `${state.currentShow?.title || ''} · ${session.venueName}`;
    $('seatMapMeta').textContent = `状态：${session.status} · 开演：${formatTime(session.startTime)} · 每单最多 4 张，场次限购 ${session.maxBuyLimit} 张`;
    await loadSeats(session.id);
  }

  async function loadSeats(sessionId) {
    try {
      let seats;
      try {
        const { data } = await apiFetch(`/api/v1/sessions/${sessionId}/seats?format=compact`);
        seats = decodeCompactSeats(data);
        state.compactMeta = {
          layoutVersion: data.layoutVersion,
          seatCount: data.seatCount,
          bitmapBytes: data.availability ? Math.floor((data.availability.length * 3) / 4) : 0
        };
      } catch (compactErr) {
        if (compactErr.status === 409) {
          const { data } = await apiFetch(`/api/v1/sessions/${sessionId}/seats?format=json`);
          seats = data || [];
          state.compactMeta = null;
        } else {
          throw compactErr;
        }
      }
      state.currentSeats = seats;
      if (state.currentSession && state.compactMeta) {
        $('seatMapMeta').textContent = `状态：${state.currentSession.status} · 开演：${formatTime(state.currentSession.startTime)} · 限购 ${state.currentSession.maxBuyLimit} 张 · 紧凑位图 v${state.compactMeta.layoutVersion}（${state.compactMeta.seatCount} 座 / ${state.compactMeta.bitmapBytes} B）`;
      }
      populateAutoZones();
      // 自动剔除已不再可售的已选座位
      const availableIds = new Set(
        state.currentSeats.filter((s) => s.status === 'AVAILABLE').map((s) => s.id)
      );
      let changed = false;
      for (const id of Array.from(state.selectedSeatIds)) {
        if (!availableIds.has(id)) {
          state.selectedSeatIds.delete(id);
          changed = true;
        }
      }
      if (changed || state.seatMapMode === 'AUTO') {
        syncIdempotencyKey();
      }
      renderSeatMap();
      updateCheckoutBar();
    } catch (err) {
      $('seatMapContainer').innerHTML = `<div class="muted">${escapeHtml(formatApiError(err))}</div>`;
    }
  }

  function renderSeatMap() {
    const container = $('seatMapContainer');
    if (!state.currentSeats.length) {
      container.innerHTML = '<div class="muted">该场次暂无座位数据</div>';
      return;
    }

    const zones = new Map();
    for (const seat of state.currentSeats) {
      const key = seat.zoneCode;
      if (!zones.has(key)) {
        zones.set(key, { zoneCode: seat.zoneCode, zoneName: seat.zoneName, rows: new Map() });
      }
      const zone = zones.get(key);
      if (!zone.rows.has(seat.rowNo)) {
        zone.rows.set(seat.rowNo, []);
      }
      zone.rows.get(seat.rowNo).push(seat);
    }

    const parts = [];
    for (const zone of zones.values()) {
      const sortedRows = Array.from(zone.rows.entries()).sort((a, b) => a[0] - b[0]);
      const rowsHtml = sortedRows.map(([rowNo, seats]) => {
        seats.sort((a, b) => (a.segmentNo - b.segmentNo) || (a.positionNo - b.positionNo));
        let prevSeg = null;
        const buttons = seats.map((seat) => {
          const aisle = prevSeg !== null && seat.segmentNo !== prevSeg ? '<span class="seat-aisle"></span>' : '';
          prevSeg = seat.segmentNo;
          const isSelected = state.selectedSeatIds.has(seat.id);
          let cls = 'sold';
          let disabled = 'disabled';
          if (seat.status === 'AVAILABLE') {
            cls = isSelected ? 'selected' : 'available';
            disabled = '';
          } else if (seat.status === 'HELD') {
            cls = 'held';
          }
          return `${aisle}<button type="button" class="seat-btn ${cls}" data-seat-id="${escapeHtml(seat.id)}" title="${escapeHtml(seat.zoneName)} 第${seat.rowNo}排 ${escapeHtml(seat.seatLabel)} ¥${escapeHtml(seat.price)} (${escapeHtml(seat.status)})" ${disabled}>${escapeHtml(seat.seatLabel)}</button>`;
        }).join('');
        return `<div class="seat-row"><span class="seat-row-label">第 ${rowNo} 排</span>${buttons}</div>`;
      }).join('');

      parts.push(`
        <div class="seat-zone">
          <div class="seat-zone-title">${escapeHtml(zone.zoneCode)} 区 · ${escapeHtml(zone.zoneName)}</div>
          ${rowsHtml}
        </div>
      `);
    }

    container.innerHTML = parts.join('');
    container.querySelectorAll('.seat-btn.available, .seat-btn.selected').forEach((btn) => {
      btn.addEventListener('click', () => toggleSeat(btn.dataset.seatId));
    });
  }

  function toggleSeat(seatId) {
    if (state.selectedSeatIds.has(seatId)) {
      state.selectedSeatIds.delete(seatId);
    } else {
      const limit = Math.min(4, state.currentSession?.maxBuyLimit || 4);
      if (state.selectedSeatIds.size >= limit) {
        showToast(`单次最多选择 ${limit} 个座位`, 'error');
        return;
      }
      state.selectedSeatIds.add(seatId);
    }
    syncIdempotencyKey();
    renderSeatMap();
    updateCheckoutBar();
  }

  function updateCheckoutBar() {
    const summaryEl = $('selectedSeatsSummary');
    const placeBtn = $('placeOrderBtn');

    if (state.seatMapMode === 'AUTO') {
      const zoneCode = $('autoZoneSelect')?.value || '';
      const count = Number($('autoCountSelect')?.value || 0);
      if (!zoneCode || count < 1) {
        summaryEl.textContent = '请选择自动连座区域与张数';
        placeBtn.disabled = true;
        return;
      }
      summaryEl.innerHTML = `自动连座：<strong>${escapeHtml(zoneCode)} 区</strong> · 连续 <strong>${count}</strong> 张（同排同段不跨过道）`;
      placeBtn.disabled = !state.currentSession || state.currentSession.status !== 'PUBLISHED';
      return;
    }

    const selected = state.currentSeats.filter((s) => state.selectedSeatIds.has(s.id));
    if (!selected.length) {
      summaryEl.textContent = '未选择座位';
      placeBtn.disabled = true;
      return;
    }

    const total = selected.reduce((acc, s) => acc + Number(s.price), 0);
    const labels = selected.map((s) => `${s.zoneCode}-${s.rowNo}排${s.seatLabel}`).join('、');
    summaryEl.innerHTML = `已选 <strong>${selected.length}</strong> 座（${escapeHtml(labels)}），合计 <strong>¥${total.toFixed(2)}</strong>`;
    placeBtn.disabled = !state.currentSession || state.currentSession.status !== 'PUBLISHED';
  }

  async function handlePlaceOrder() {
    if (!state.user) {
      showToast('请先登录后再下单', 'error');
      return;
    }
    if (!state.currentSession) {
      return;
    }
    if (state.seatMapMode === 'MANUAL' && state.selectedSeatIds.size === 0) {
      return;
    }

    syncIdempotencyKey();
    const body = state.seatMapMode === 'AUTO'
      ? {
          sessionId: state.currentSession.id,
          autoSelect: {
            zoneCode: $('autoZoneSelect').value,
            count: Number($('autoCountSelect').value)
          }
        }
      : {
          sessionId: state.currentSession.id,
          seatIds: Array.from(state.selectedSeatIds)
        };

    const btn = $('placeOrderBtn');
    btn.disabled = true;

    try {
      const { status, data } = await apiFetch('/api/v1/orders', {
        method: 'POST',
        headers: { 'Idempotency-Key': state.idempotencyKey },
        body
      });

      showToast(status === 201 ? '下单成功，请在倒计时内完成支付' : '已命中原订单（幂等重试）', 'success');
      resetSelection();
      setActiveOrder(data);
      await Promise.all([loadSeats(state.currentSession.id), loadMyOrders(1)]);
    } catch (err) {
      showToast(formatApiError(err), 'error');
      if (err.code === 'SEAT_UNAVAILABLE' && state.currentSession) {
        await loadSeats(state.currentSession.id);
      } else if (err.code === 'IDEMPOTENCY_CONFLICT') {
        state.idempotencyKey = generateUuid();
        $('idempotencyKeyDisplay').textContent = state.idempotencyKey;
      }
    } finally {
      updateCheckoutBar();
    }
  }

  // ---------- 订单详情、倒计时、支付与取消 ----------
  function clearActiveOrder() {
    state.activeOrder = null;
    if (state.countdownTimer) {
      clearInterval(state.countdownTimer);
      state.countdownTimer = null;
    }
    $('activeOrderBox').classList.add('hidden');
    $('activeOrderBox').innerHTML = '';
  }

  function setActiveOrder(order) {
    state.activeOrder = order;
    renderActiveOrder();
    startCountdown();
  }

  function renderActiveOrder() {
    const order = state.activeOrder;
    const box = $('activeOrderBox');
    if (!order) {
      clearActiveOrder();
      return;
    }
    const statusClass = `badge-${order.status.toLowerCase()}`;
    const isPending = order.status === 'PENDING_PAYMENT';
    box.classList.remove('hidden');
    box.innerHTML = `
      <div style="display:flex; justify-content:space-between; align-items:center; gap:8px; flex-wrap:wrap;">
        <div>
          <strong>订单 #${escapeHtml(order.id)}</strong>
          <span class="badge ${statusClass}" style="margin-left:6px;">${escapeHtml(order.status)}</span>
        </div>
        <button id="refreshActiveOrderBtn" class="btn btn-sm" type="button">刷新状态</button>
      </div>
      <div style="margin-top:8px; font-size:13px;">
        演出：<strong>${escapeHtml(order.showTitle)}</strong> · 场馆：${escapeHtml(order.venueName)} · 开演：${escapeHtml(formatTime(order.sessionStartTime))}
      </div>
      <div style="margin-top:4px; font-size:13px;">
        张数：${order.seatCount} 张 · 总金额：<strong>¥${escapeHtml(order.totalAmount)}</strong> · 支付截止：${escapeHtml(formatTime(order.expireTime))}
        ${isPending ? ' · 剩余时间：<span id="orderCountdown" class="countdown">计算中...</span>' : ''}
      </div>
      <div style="margin-top:12px; display:flex; gap:8px; flex-wrap:wrap;">
        ${isPending ? '<button id="payOrderBtn" class="btn btn-success btn-sm" type="button">模拟支付</button>' : ''}
        ${isPending ? '<button id="cancelOrderBtn" class="btn btn-danger btn-sm" type="button">取消订单</button>' : ''}
      </div>
    `;

    $('refreshActiveOrderBtn').addEventListener('click', () => refreshOrderDetail(order.id));
    if (isPending) {
      $('payOrderBtn').addEventListener('click', () => handlePayOrder(order.id));
      $('cancelOrderBtn').addEventListener('click', () => handleCancelOrder(order.id));
    }
  }

  function startCountdown() {
    if (state.countdownTimer) {
      clearInterval(state.countdownTimer);
      state.countdownTimer = null;
    }
    const order = state.activeOrder;
    if (!order || order.status !== 'PENDING_PAYMENT') return;

    const expireMs = new Date(order.expireTime).getTime();
    let expiredRefreshed = false;

    const tick = () => {
      const el = $('orderCountdown');
      if (!el) return;
      const diffSec = Math.floor((expireMs - Date.now()) / 1000);
      if (diffSec <= 0) {
        el.textContent = '已到期（正在同步服务端状态）';
        clearInterval(state.countdownTimer);
        state.countdownTimer = null;
        if (!expiredRefreshed) {
          expiredRefreshed = true;
          refreshOrderDetail(order.id);
        }
        return;
      }
      const m = String(Math.floor(diffSec / 60)).padStart(2, '0');
      const s = String(diffSec % 60).padStart(2, '0');
      el.textContent = `${m}:${s}`;
    };

    tick();
    state.countdownTimer = setInterval(tick, 1000);
  }

  async function refreshOrderDetail(orderId) {
    try {
      const { data } = await apiFetch(`/api/v1/orders/${orderId}`);
      setActiveOrder(data);
      await loadMyOrders(state.ordersPage);
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  async function handlePayOrder(orderId) {
    const btn = $('payOrderBtn');
    if (btn) btn.disabled = true;
    try {
      const { data } = await apiFetch(`/api/v1/orders/${orderId}/mock-payment`, {
        method: 'POST'
      });
      setActiveOrder(data);
      showToast('支付成功！', 'success');
      await loadMyOrders(state.ordersPage);
      if (state.currentSession) {
        await loadSeats(state.currentSession.id);
      }
    } catch (err) {
      showToast(formatApiError(err), 'error');
      // 无论到期冲突还是网络断开，都查询服务端最新订单状态
      await refreshOrderDetail(orderId);
      if (state.currentSession) {
        await loadSeats(state.currentSession.id);
      }
    }
  }

  async function handleCancelOrder(orderId) {
    const btn = $('cancelOrderBtn');
    if (btn) btn.disabled = true;
    try {
      const { data } = await apiFetch(`/api/v1/orders/${orderId}/cancel`, {
        method: 'POST'
      });
      setActiveOrder(data);
      showToast(`订单已关闭（状态：${data.status}）`, 'success');
      await loadMyOrders(state.ordersPage);
      if (state.currentSession) {
        await loadSeats(state.currentSession.id);
      }
    } catch (err) {
      showToast(formatApiError(err), 'error');
      await refreshOrderDetail(orderId);
    }
  }

  async function loadMyOrders(page = state.ordersPage) {
    if (!state.user) return;
    try {
      const { data } = await apiFetch(`/api/v1/orders?page=${page}&size=${state.ordersSize}`);
      state.ordersPage = data.page;
      state.ordersTotal = data.total;
      renderOrdersTable(data.items || []);
    } catch (err) {
      $('ordersContainer').innerHTML = `<div class="muted">${escapeHtml(formatApiError(err))}</div>`;
    }
  }

  function renderOrdersTable(items) {
    const container = $('ordersContainer');
    const pagination = $('ordersPagination');

    if (!items.length) {
      container.innerHTML = '<div class="muted">暂无订单记录</div>';
      pagination.classList.add('hidden');
      return;
    }

    container.innerHTML = `
      <table>
        <thead>
          <tr>
            <th>订单号</th>
            <th>演出 / 场馆</th>
            <th>张数</th>
            <th>金额</th>
            <th>状态</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          ${items.map((o) => `
            <tr>
              <td class="mono">#${escapeHtml(o.id)}</td>
              <td>
                <div><strong>${escapeHtml(o.showTitle)}</strong></div>
                <div class="muted">${escapeHtml(o.venueName)} · ${escapeHtml(formatTime(o.sessionStartTime))}</div>
              </td>
              <td>${o.seatCount}</td>
              <td>¥${escapeHtml(o.totalAmount)}</td>
              <td><span class="badge badge-${o.status.toLowerCase()}">${escapeHtml(o.status)}</span></td>
              <td><button class="btn btn-sm view-order-btn" type="button" data-order-id="${escapeHtml(o.id)}">查看</button></td>
            </tr>
          `).join('')}
        </tbody>
      </table>
    `;

    container.querySelectorAll('.view-order-btn').forEach((btn) => {
      btn.addEventListener('click', () => refreshOrderDetail(btn.dataset.orderId));
    });

    const totalPages = Math.max(1, Math.ceil(state.ordersTotal / state.ordersSize));
    $('ordersPageInfo').textContent = `第 ${state.ordersPage} / ${totalPages} 页（共 ${state.ordersTotal} 条）`;
    $('ordersPrevBtn').disabled = state.ordersPage <= 1;
    $('ordersNextBtn').disabled = state.ordersPage >= totalPages;
    pagination.classList.remove('hidden');
  }

  // ---------- 事件绑定与初始化 ----------
  function bindEvents() {
    $('tabLoginBtn').addEventListener('click', () => switchAuthTab('login'));
    $('tabRegisterBtn').addEventListener('click', () => switchAuthTab('register'));
    $('loginForm').addEventListener('submit', handleLogin);
    $('registerForm').addEventListener('submit', handleRegister);
    $('logoutBtn').addEventListener('click', handleLogout);

    $('refreshShowsBtn').addEventListener('click', () => loadShows(state.showsPage));
    $('showsPrevBtn').addEventListener('click', () => loadShows(state.showsPage - 1));
    $('showsNextBtn').addEventListener('click', () => loadShows(state.showsPage + 1));

    $('refreshSeatsBtn').addEventListener('click', () => {
      if (state.currentSession) loadSeats(state.currentSession.id);
    });
    $('modeManualBtn').addEventListener('click', () => switchSeatMode('MANUAL'));
    $('modeAutoBtn').addEventListener('click', () => switchSeatMode('AUTO'));
    $('autoZoneSelect').addEventListener('change', () => {
      syncIdempotencyKey();
      updateCheckoutBar();
    });
    $('autoCountSelect').addEventListener('change', () => {
      syncIdempotencyKey();
      updateCheckoutBar();
    });
    $('clearSelectionBtn').addEventListener('click', () => {
      resetSelection();
      renderSeatMap();
    });
    $('placeOrderBtn').addEventListener('click', handlePlaceOrder);

    $('refreshOrdersBtn').addEventListener('click', () => loadMyOrders(state.ordersPage));
    $('ordersPrevBtn').addEventListener('click', () => loadMyOrders(state.ordersPage - 1));
    $('ordersNextBtn').addEventListener('click', () => loadMyOrders(state.ordersPage + 1));

    $('submitWaitlistBtn').addEventListener('click', handleSubmitWaitlist);
    $('refreshWaitlistsBtn').addEventListener('click', () => loadMyWaitlists());
  }

  // ---------- 候补申请与列表 ----------
  async function handleSubmitWaitlist() {
    if (!state.user) {
      showToast('请先登录后再提交候补', 'error');
      return;
    }
    if (!state.currentSession) {
      showToast('请先选择场次', 'error');
      return;
    }
    const zoneCode = $('autoZoneSelect')?.value || '';
    const count = Math.min(2, Math.max(1, Number($('autoCountSelect')?.value || 1)));
    if (!zoneCode) {
      showToast('请选择候补区域', 'error');
      return;
    }
    try {
      const { status, data } = await apiFetch('/api/v1/waitlists', {
        method: 'POST',
        headers: { 'Idempotency-Key': generateUuid() },
        body: {
          sessionId: state.currentSession.id,
          zoneCode,
          needCount: count
        }
      });
      showToast(status === 201 ? `候补申请 #${data.id} 已提交（${data.zoneCode} 区 ${data.needCount} 张）` : '已命中原候补申请', 'success');
      await loadMyWaitlists();
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  async function loadMyWaitlists() {
    if (!state.user) return;
    try {
      const { data } = await apiFetch('/api/v1/waitlists?page=1&size=20');
      const items = data.items || [];
      const container = $('waitlistsContainer');
      if (!items.length) {
        container.innerHTML = '<div class="muted">暂无候补记录</div>';
        return;
      }
      container.innerHTML = `
        <table>
          <thead>
            <tr>
              <th>候补号</th>
              <th>场次 / 区域</th>
              <th>张数</th>
              <th>状态</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            ${items.map((w) => `
              <tr>
                <td class="mono">#${escapeHtml(w.id)}</td>
                <td>场次 #${escapeHtml(w.sessionId)} · <strong>${escapeHtml(w.zoneCode)} 区</strong></td>
                <td>${w.needCount}</td>
                <td>
                  <span class="badge badge-${w.status === 'FULFILLED' ? 'paid' : w.status === 'WAITING' ? 'pending_payment' : 'cancelled'}">${escapeHtml(w.status)}</span>
                  ${w.terminalReason ? `<div class="muted">${escapeHtml(w.terminalReason)}</div>` : ''}
                </td>
                <td>
                  ${w.status === 'WAITING' ? `<button class="btn btn-danger btn-sm cancel-waitlist-btn" type="button" data-wl-id="${escapeHtml(w.id)}">撤销</button>` : ''}
                  ${w.fulfilledOrderId ? `<button class="btn btn-success btn-sm goto-wl-order-btn" type="button" data-order-id="${escapeHtml(w.fulfilledOrderId)}">查看订单 #${escapeHtml(w.fulfilledOrderId)}</button>` : ''}
                </td>
              </tr>
            `).join('')}
          </tbody>
        </table>
      `;
      container.querySelectorAll('.cancel-waitlist-btn').forEach((btn) => {
        btn.addEventListener('click', async () => {
          try {
            await apiFetch(`/api/v1/waitlists/${btn.dataset.wlId}/cancel`, { method: 'POST' });
            showToast('候补已撤销', 'success');
            await loadMyWaitlists();
          } catch (err) {
            showToast(formatApiError(err), 'error');
          }
        });
      });
      container.querySelectorAll('.goto-wl-order-btn').forEach((btn) => {
        btn.addEventListener('click', () => refreshOrderDetail(btn.dataset.orderId));
      });
    } catch (err) {
      $('waitlistsContainer').innerHTML = `<div class="muted">${escapeHtml(formatApiError(err))}</div>`;
    }
  }

  async function init() {
    bindEvents();
    try {
      await refreshCsrf();
    } catch (_) {
      // 忽略首次预取异常，写请求时会重试
    }
    await Promise.all([loadCurrentUser(), loadShows(1)]);
  }

  init();
})();
