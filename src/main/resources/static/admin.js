(() => {
  'use strict';

  const state = {
    csrf: null,
    user: null,
    ordersPage: 1,
    ordersSize: 20,
    ordersTotal: 0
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
    }, 3800);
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

  function toLocalInputValue(date) {
    const pad = (n) => String(n).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
  }

  function localInputToUtcIso(val) {
    if (!val) return null;
    const d = new Date(val);
    if (Number.isNaN(d.getTime())) return null;
    return d.toISOString();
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

      const err = new Error(serverMsg || `请求失败 (${res.status})`);
      err.status = res.status;
      err.code = code;
      err.requestId = requestId;
      throw err;
    }

    return { status: res.status, data };
  }

  function formatApiError(err) {
    const codePart = err.code ? `[${err.code}] ` : '';
    const reqPart = err.requestId ? ` (${err.requestId})` : '';
    return `${codePart}${err.message || '操作失败'}${reqPart}`;
  }

  function showLastCreated(text) {
    const el = $('lastCreatedBanner');
    el.textContent = text;
    el.classList.remove('hidden');
  }

  // ---------- 认证与角色展示 ----------
  function renderAuthState() {
    const userText = $('adminUserText');
    const logoutBtn = $('adminLogoutBtn');
    const loginCard = $('adminLoginCard');
    const nonAdminBanner = $('nonAdminBanner');
    const workspace = $('adminWorkspace');

    if (!state.user) {
      userText.textContent = '未登录';
      logoutBtn.classList.add('hidden');
      loginCard.classList.remove('hidden');
      nonAdminBanner.classList.add('hidden');
      workspace.classList.add('hidden');
      return;
    }

    userText.innerHTML = `已登录：<strong>${escapeHtml(state.user.username)}</strong> <span class="badge badge-role">${escapeHtml(state.user.role)}</span>`;
    logoutBtn.classList.remove('hidden');
    loginCard.classList.add('hidden');

    if (state.user.role === 'ADMIN') {
      nonAdminBanner.classList.add('hidden');
      workspace.classList.remove('hidden');
    } else {
      nonAdminBanner.classList.remove('hidden');
      workspace.classList.add('hidden');
    }
  }

  async function loadCurrentUser() {
    try {
      const { data } = await apiFetch('/api/v1/auth/me');
      state.user = data;
    } catch (_) {
      state.user = null;
    }
    renderAuthState();
    if (state.user && state.user.role === 'ADMIN') {
      await loadAdminOrders(1);
    }
  }

  async function handleAdminLogin(e) {
    e.preventDefault();
    const params = new URLSearchParams();
    params.set('username', $('adminUsername').value.trim());
    params.set('password', $('adminPassword').value);
    try {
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

  async function handleAdminLogout() {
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

  // ---------- 演出管理 ----------
  async function handleCreateShow(e) {
    e.preventDefault();
    const title = $('createShowTitle').value.trim();
    const description = $('createShowDesc').value.trim() || null;
    const posterUrl = $('createShowPoster').value.trim() || null;
    try {
      const { data } = await apiFetch('/api/v1/admin/shows', {
        method: 'POST',
        body: { title, description, posterUrl }
      });
      showToast(`演出创建成功，ID = ${data.id}`, 'success');
      showLastCreated(`最近创建的演出：ID=${data.id}，标题《${data.title}》（已自动填入编辑与建场次表单）`);
      $('patchShowId').value = data.id;
      $('csShowId').value = data.id;
      $('createShowForm').reset();
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  async function handlePatchShow(e) {
    e.preventDefault();
    const id = $('patchShowId').value.trim();
    const payload = {};
    const title = $('patchShowTitle').value.trim();
    const desc = $('patchShowDesc').value.trim();
    const poster = $('patchShowPoster').value.trim();

    if (title) payload.title = title;
    if ($('patchClearDesc').checked) {
      payload.description = null;
    } else if (desc) {
      payload.description = desc;
    }
    if ($('patchClearPoster').checked) {
      payload.posterUrl = null;
    } else if (poster) {
      payload.posterUrl = poster;
    }

    if (Object.keys(payload).length === 0) {
      showToast('请至少填写一个需要修改的字段', 'error');
      return;
    }

    try {
      const { data } = await apiFetch(`/api/v1/admin/shows/${id}`, {
        method: 'PATCH',
        body: payload
      });
      showToast(`演出 #${data.id} 更新成功`, 'success');
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  // ---------- 场次管理 ----------
  function initDefaultSessionTimes() {
    const now = new Date();
    const saleStart = new Date(now.getTime() - 10 * 60 * 1000);
    const saleEnd = new Date(now.getTime() + 24 * 60 * 60 * 1000);
    const startTime = new Date(now.getTime() + 48 * 60 * 60 * 1000);
    $('csSaleStart').value = toLocalInputValue(saleStart);
    $('csSaleEnd').value = toLocalInputValue(saleEnd);
    $('csStartTime').value = toLocalInputValue(startTime);
  }

  async function handleCreateSession(e) {
    e.preventDefault();
    const showId = $('csShowId').value.trim();
    const payload = {
      venueName: $('csVenueName').value.trim(),
      saleStartTime: localInputToUtcIso($('csSaleStart').value),
      saleEndTime: localInputToUtcIso($('csSaleEnd').value),
      startTime: localInputToUtcIso($('csStartTime').value),
      maxBuyLimit: Number($('csMaxBuyLimit').value)
    };
    try {
      const { data } = await apiFetch(`/api/v1/admin/shows/${showId}/sessions`, {
        method: 'POST',
        body: payload
      });
      showToast(`草稿场次创建成功，ID = ${data.id}`, 'success');
      showLastCreated(`最近创建的场次：ID=${data.id}（所属演出 #${data.showId}，状态 ${data.status}，已自动填入后续表单）`);
      $('psSessionId').value = data.id;
      $('seatSessionId').value = data.id;
      $('filterSessionId').value = data.id;
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  async function handlePatchSession(e) {
    e.preventDefault();
    const sessionId = $('psSessionId').value.trim();
    const payload = {};
    const venueName = $('psVenueName').value.trim();
    const maxBuyLimit = $('psMaxBuyLimit').value.trim();
    const saleStart = localInputToUtcIso($('psSaleStart').value);
    const saleEnd = localInputToUtcIso($('psSaleEnd').value);
    const startTime = localInputToUtcIso($('psStartTime').value);

    if (venueName) payload.venueName = venueName;
    if (maxBuyLimit) payload.maxBuyLimit = Number(maxBuyLimit);
    if (saleStart) payload.saleStartTime = saleStart;
    if (saleEnd) payload.saleEndTime = saleEnd;
    if (startTime) payload.startTime = startTime;

    if (Object.keys(payload).length === 0) {
      showToast('请至少填写一个需要修改的场次字段', 'error');
      return;
    }

    try {
      const { data } = await apiFetch(`/api/v1/admin/sessions/${sessionId}`, {
        method: 'PATCH',
        body: payload
      });
      showToast(`草稿场次 #${data.id} 更新成功`, 'success');
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  async function handlePublishSession() {
    const sessionId = $('psSessionId').value.trim();
    if (!sessionId) {
      showToast('请先填写场次 ID', 'error');
      return;
    }
    try {
      await apiFetch(`/api/v1/admin/sessions/${sessionId}/publish`, { method: 'POST' });
      showToast(`场次 #${sessionId} 已发布（PUBLISHED），现已进入公开目录`, 'success');
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  async function handlePreheatSession() {
    const sessionId = $('psSessionId').value.trim();
    if (!sessionId) {
      showToast('请先填写场次 ID', 'error');
      return;
    }
    try {
      const { data } = await apiFetch(`/api/v1/admin/sessions/${sessionId}/preheat`, { method: 'POST' });
      showToast(`场次 #${data.sessionId} 预热成功（layout v${data.layoutVersion}，共 ${data.seatCount} 座）`, 'success');
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  async function handleStopSaleSession() {
    const sessionId = $('psSessionId').value.trim();
    if (!sessionId) {
      showToast('请先填写场次 ID', 'error');
      return;
    }
    try {
      await apiFetch(`/api/v1/admin/sessions/${sessionId}/stop-sale`, { method: 'POST' });
      showToast(`场次 #${sessionId} 已停售（STOPPED）`, 'success');
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  // ---------- 座位初始化 ----------
  function buildGeneratedSeats() {
    const zoneCode = $('genZoneCode').value.trim() || 'A';
    const zoneName = $('genZoneName').value.trim() || '标准区';
    const rows = Math.max(1, Number($('genRows').value) || 1);
    const cols = Math.max(1, Number($('genCols').value) || 1);
    const price = Number($('genPrice').value) || 99.0;

    const seats = [];
    for (let r = 1; r <= rows; r++) {
      for (let c = 1; c <= cols; c++) {
        seats.push({
          zoneCode,
          zoneName,
          rowNo: r,
          seatLabel: `${zoneCode.toUpperCase()}${r}-${c}`,
          segmentNo: 1,
          positionNo: c,
          price: Number(price.toFixed(2))
        });
      }
    }
    return seats;
  }

  function handleGenerateSeats(append = false) {
    const generated = buildGeneratedSeats();
    let list = generated;
    if (append && $('seatsJsonInput').value.trim()) {
      try {
        const existing = JSON.parse($('seatsJsonInput').value);
        if (Array.isArray(existing)) {
          list = existing.concat(generated);
        }
      } catch (_) {
        showToast('现有 JSON 格式有误，无法追加', 'error');
        return;
      }
    }
    $('seatsJsonInput').value = JSON.stringify(list, null, 2);
    showToast(`已生成共 ${list.length} 个座位定义`, 'success');
  }

  async function handleSubmitSeats() {
    const sessionId = $('seatSessionId').value.trim();
    if (!sessionId) {
      showToast('请填写要初始化座位的场次 ID', 'error');
      return;
    }
    let seats;
    try {
      seats = JSON.parse($('seatsJsonInput').value);
      if (!Array.isArray(seats) || seats.length === 0) {
        throw new Error('座位 JSON 必须是非空数组');
      }
    } catch (err) {
      showToast(`座位 JSON 解析失败：${err.message}`, 'error');
      return;
    }

    try {
      const { data } = await apiFetch(`/api/v1/admin/sessions/${sessionId}/seats`, {
        method: 'POST',
        body: { seats }
      });
      showToast(`场次 #${sessionId} 座位初始化成功，共 ${data.seatCount} 座`, 'success');
    } catch (err) {
      showToast(formatApiError(err), 'error');
    }
  }

  // ---------- 管理端订单查询 ----------
  async function loadAdminOrders(page = state.ordersPage) {
    const params = new URLSearchParams();
    params.set('page', String(page));
    params.set('size', String(state.ordersSize));
    const sessionId = $('filterSessionId').value.trim();
    const status = $('filterStatus').value;
    if (sessionId) params.set('sessionId', sessionId);
    if (status) params.set('status', status);

    try {
      const { data } = await apiFetch(`/api/v1/admin/orders?${params.toString()}`);
      state.ordersPage = data.page;
      state.ordersTotal = data.total;
      renderAdminOrders(data.items || []);
    } catch (err) {
      showToast(formatApiError(err), 'error');
      $('adminOrdersTableContainer').innerHTML = `<div class="muted">${escapeHtml(formatApiError(err))}</div>`;
    }
  }

  function renderAdminOrders(items) {
    const container = $('adminOrdersTableContainer');
    const pagination = $('adminOrdersPagination');

    if (!items.length) {
      container.innerHTML = '<div class="muted">没有符合筛选条件的订单</div>';
      pagination.classList.add('hidden');
      return;
    }

    container.innerHTML = `
      <table>
        <thead>
          <tr>
            <th>订单号</th>
            <th>用户 ID</th>
            <th>场次 ID</th>
            <th>演出 / 场馆</th>
            <th>张数</th>
            <th>金额</th>
            <th>状态</th>
            <th>支付截止</th>
          </tr>
        </thead>
        <tbody>
          ${items.map((o) => `
            <tr>
              <td class="mono">#${escapeHtml(o.id)}</td>
              <td class="mono">${escapeHtml(o.userId)}</td>
              <td class="mono">${escapeHtml(o.sessionId)}</td>
              <td>
                <div><strong>${escapeHtml(o.showTitle)}</strong></div>
                <div class="muted">${escapeHtml(o.venueName)}</div>
              </td>
              <td>${o.seatCount}</td>
              <td>¥${escapeHtml(o.totalAmount)}</td>
              <td><span class="badge badge-${o.status.toLowerCase()}">${escapeHtml(o.status)}</span></td>
              <td class="muted">${escapeHtml(formatTime(o.expireTime))}</td>
            </tr>
          `).join('')}
        </tbody>
      </table>
    `;

    const totalPages = Math.max(1, Math.ceil(state.ordersTotal / state.ordersSize));
    $('adminOrdersPageInfo').textContent = `第 ${state.ordersPage} / ${totalPages} 页（共 ${state.ordersTotal} 条）`;
    $('adminOrdersPrevBtn').disabled = state.ordersPage <= 1;
    $('adminOrdersNextBtn').disabled = state.ordersPage >= totalPages;
    pagination.classList.remove('hidden');
  }

  // ---------- 绑定事件与初始化 ----------
  function bindEvents() {
    $('adminLoginForm').addEventListener('submit', handleAdminLogin);
    $('adminLogoutBtn').addEventListener('click', handleAdminLogout);

    $('createShowForm').addEventListener('submit', handleCreateShow);
    $('patchShowForm').addEventListener('submit', handlePatchShow);

    $('createSessionForm').addEventListener('submit', handleCreateSession);
    $('patchSessionForm').addEventListener('submit', handlePatchSession);
    $('publishSessionBtn').addEventListener('click', handlePublishSession);
    $('preheatSessionBtn').addEventListener('click', handlePreheatSession);
    $('stopSaleSessionBtn').addEventListener('click', handleStopSaleSession);

    $('generateSeatsBtn').addEventListener('click', () => handleGenerateSeats(false));
    $('appendSeatsBtn').addEventListener('click', () => handleGenerateSeats(true));
    $('submitSeatsBtn').addEventListener('click', handleSubmitSeats);

    $('adminOrderFilterForm').addEventListener('submit', (e) => {
      e.preventDefault();
      loadAdminOrders(1);
    });
    $('resetOrderFilterBtn').addEventListener('click', () => {
      $('filterSessionId').value = '';
      $('filterStatus').value = '';
      loadAdminOrders(1);
    });
    $('adminOrdersPrevBtn').addEventListener('click', () => loadAdminOrders(state.ordersPage - 1));
    $('adminOrdersNextBtn').addEventListener('click', () => loadAdminOrders(state.ordersPage + 1));
  }

  async function init() {
    bindEvents();
    initDefaultSessionTimes();
    try {
      await refreshCsrf();
    } catch (_) {
      // 忽略首次预取异常
    }
    await loadCurrentUser();
  }

  init();
})();
