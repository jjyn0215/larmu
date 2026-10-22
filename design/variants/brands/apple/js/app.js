/* 셸: 뷰어 · 휴대폰 프레임 · 탭별 내비게이션 스택 · 시트(detent) · 경고창 · 메뉴 · 토스트 ·
   울림 오버레이 · 상단 알약(라이브 액티비티식) · 제스처(가장자리 뒤로, 시트 끌기, 행 스와이프) · 동작(act). */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h, icon, circleBtn } = LA.dom;
  const M = LA.motion, st = LA.store;
  const PH = 915, SHEET_TOP = 56, LARGE_H = PH - SHEET_TOP, MED_H = 540;
  const TABS = ['today', 'together', 'history'];
  const TAB_LABEL = { today: '오늘', together: '함께', history: '기록' };
  const TAB_ICON = { today: 'sunrise', together: 'people', history: 'history' };
  const TAB_W = 96;

  const ui = {
    view: 'app', theme: 'light', online: true, locked: false, reduce: false, tab: 'today',
    filter: { today: 'all', history: 'all' }, editMode: false, drafts: {}, scale: 1,
    webRoute: 'schedule', webGroup: 'g1', multi: false, applying: {}
  };
  const el = { panes: {} };
  const stacks = { today: [], together: [], history: [] };
  const sheets = [];
  const alerts = [];
  let ringRec = null, navBusy = false, depth = 0, uid = 0, islandTimer = null, menuRec = null;
  const app = LA.app = { ui, el, stacks, sheets, LARGE_H, MED_H };
  const S = () => st.s;
  const clamp = (v, a, b) => Math.min(b, Math.max(a, v));

  /* ───────────── 뷰어 ───────────── */
  function buildViewer() {
    const root = document.getElementById('viewer');
    el.list = h('nav.vlist', { 'aria-label': '화면 바로가기' });
    el.notes = h('aside.vnotes', { 'aria-label': '디자인 노트' });
    el.device = h('div.device');
    el.deviceWrap = h('div.device-wrap', null, el.device);
    el.ctlView = h('div.vctl');
    el.ctlTheme = h('div.vctl');
    el.flags = h('div.vflags', { role: 'group', 'aria-label': '시뮬레이션 조건' });
    root.append(
      h('header.vbar', null,
        h('div.vbar-brand', null, h('strong', null, 'let’s alarm'), h('span', null, 'Apple 패턴 시안')),
        el.ctlView, el.ctlTheme, el.flags,
        h('div.vactions', null,
          h('button.vbtn.primary', { type: 'button', onclick: simulateRing }, '울림 시뮬레이션'),
          h('button.vbtn', { type: 'button', onclick: () => resetTo('demo') }, '데모 데이터'),
          h('button.vbtn', { type: 'button', onclick: () => resetTo('first') }, '첫 실행부터'))),
      h('div.vmain', null, el.list, h('main.vstage', null, el.deviceWrap), el.notes));
    el.vstage = root.querySelector('.vstage');
  }
  function flag(label, on, fn) {
    return h('button.vflag', { type: 'button', 'aria-pressed': String(!!on), onclick: () => fn(!on) }, label);
  }
  function renderViewerControls() {
    el.ctlView.replaceChildren(LA.dom.segmented([{ value: 'app', label: '앱' }, { value: 'web', label: '웹 관리' }], ui.view, v => setView(v), '화면 종류'));
    el.ctlTheme.replaceChildren(LA.dom.segmented([{ value: 'light', label: '라이트' }, { value: 'dark', label: '다크' }], ui.theme, v => setTheme(v), '테마'));
    el.flags.replaceChildren(
      flag('오프라인', !ui.online, v => { ui.online = !v; renderViewerControls(); app.refresh(); }),
      flag('잠금 화면', ui.locked, v => { ui.locked = v; renderViewerControls(); app.refresh(); }),
      flag('모션 축소', ui.reduce, v => { setReduce(v); renderViewerControls(); }),
      flag('12시간제', S().h12, v => { S().h12 = v; renderViewerControls(); app.refresh(); }));
    el.list.replaceChildren(h('h2.vlist-h', null, '화면'), ...JUMPS.map(j =>
      h('button.vjump', { type: 'button', 'aria-current': currentKey() === j.key ? 'true' : null, onclick: () => jump(j.key) }, j.label)));
  }
  const JUMPS = [
    { key: 'first', label: '첫 시작 · 로컬', go: () => resetTo('first') },
    { key: 'today', label: '오늘', go: () => goTab('today') },
    { key: 'edit', label: '알람 편집 · 개인', go: () => { goTab('today'); app.openSheet('edit/a1'); } },
    { key: 'editGroup', label: '알람 편집 · 그룹', go: () => { goTab('today'); app.openSheet('edit/a3'); } },
    { key: 'ring', label: '울림', go: () => { goTab('today'); app.ring('a3'); } },
    { key: 'together', label: '함께 · 그룹 목록', go: () => goTab('together') },
    { key: 'group', label: '그룹 상세', go: () => { goTab('together'); app.push('group/g1'); } },
    { key: 'invite', label: '초대 미리보기', go: () => { goTab('together'); app.openSheet('invite/i1'); } },
    { key: 'history', label: '기록', go: () => goTab('history') },
    { key: 'settings', label: '설정 · 준비 상태', go: () => { goTab('today'); app.openSheet('settings'); } },
    { key: 'web', label: '웹 · 일정', go: () => { setView('web'); webGo('schedule'); } },
    { key: 'webGroup', label: '웹 · 그룹 현황', go: () => { setView('web'); webGo('groups'); } }
  ];
  function jump(key) {
    const j = JUMPS.find(x => x.key === key);
    if (!j) return;
    const needDemo = ['edit', 'editGroup', 'ring', 'group', 'webGroup'].includes(key);
    if (needDemo && !(S().account && st.alarmById('a3') && st.group('g1'))) resetTo('demo', true);
    j.go();
    renderViewerControls();
  }
  function currentKey() {
    if (ui.view === 'web') return ui.webRoute === 'groups' ? 'webGroup' : 'web';
    if (ringRec) return 'ring';
    const top = sheets[sheets.length - 1];
    if (top) {
      const r = top.route;
      if (r.startsWith('edit/')) { const a = st.alarmById(r.slice(5)) || ui.drafts[r]; return a && a.kind === 'group' ? 'editGroup' : 'edit'; }
      if (r.startsWith('invite') || r.startsWith('pick')) return 'invite';
      if (r === 'settings' || r === 'ready') return 'settings';
      return r.split('/')[0];
    }
    const stack = stacks[ui.tab];
    const route = stack.length ? stack[stack.length - 1].route : ui.tab;
    if (route.startsWith('group/')) return 'group';
    if (route === 'today' && !S().account && !S().alarms.length) return 'first';
    return route;
  }
  function updateNotes() {
    const key = currentKey();
    const n = (LA.screens.notes || {})[key] || (LA.screens.notes || {})[key.replace(/Group$/, '')];
    el.notes.hidden = ui.view === 'web';
    el.list.querySelectorAll('.vjump').forEach((b, i) => b.setAttribute('aria-current', JUMPS[i].key === key ? 'true' : 'false'));
    if (!n) { el.notes.replaceChildren(); return; }
    el.notes.replaceChildren(...[
      h('h2.vnotes-h', null, n.title),
      h('ul.vnotes-list', null, n.items.map(t => h('li', null, t))),
      n.motion ? h('p.vnotes-motion', null, h('strong', null, '모션 '), n.motion) : null,
      n.links && n.links.length ? h('div.vnotes-links', null, h('h3', null, '근거(Mobbin)'),
        n.links.map(l => h('a', { href: l[1], target: '_blank', rel: 'noopener noreferrer' }, l[0]))) : null].filter(Boolean));
  }

  /* ───────────── 휴대폰 ───────────── */
  function sbIcons() {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('viewBox', '0 0 64 16'); svg.setAttribute('width', '64'); svg.setAttribute('height', '16');
    svg.setAttribute('aria-hidden', 'true'); svg.setAttribute('fill', 'currentColor');
    const shapes = [['rect', { x: 0, y: 9, width: 3, height: 5, rx: 1 }], ['rect', { x: 5, y: 6, width: 3, height: 8, rx: 1 }],
      ['rect', { x: 10, y: 3, width: 3, height: 11, rx: 1 }], ['rect', { x: 15, y: 0, width: 3, height: 14, rx: 1 }],
      ['path', { d: 'M30 4.2a10 10 0 0 1 13 0l-1.6 1.7a7.6 7.6 0 0 0-9.8 0zM33 7.4a5.6 5.6 0 0 1 7 0L36.5 11z' }],
      ['rect', { x: 46, y: 2, width: 15, height: 10, rx: 3, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.3 }],
      ['rect', { x: 48, y: 4, width: 10, height: 6, rx: 1.5 }], ['rect', { x: 62, y: 5.5, width: 1.6, height: 3.5, rx: .8 }]];
    for (const [tag, attrs] of shapes) {
      const n = document.createElementNS('http://www.w3.org/2000/svg', tag);
      for (const [k, v] of Object.entries(attrs)) n.setAttribute(k, v);
      svg.appendChild(n);
    }
    return svg;
  }
  function buildPhone() {
    el.phone = h('div.phone', { role: 'region', 'aria-label': 'Let’s alarm 앱(Apple 패턴 적용)' });
    el.sbTime = h('span.sb-time');
    el.status = h('div.statusbar', { 'aria-hidden': 'true' }, el.sbTime, h('span.sb-cam'), h('span.sb-icons', null, sbIcons()));
    el.stage = h('div.stage');
    TABS.forEach(t => {
      el.panes[t] = h('div.tabpane', { dataset: { tab: t }, role: 'tabpanel', 'aria-labelledby': 'tab-' + t, hidden: t !== ui.tab });
      el.stage.append(el.panes[t]);
    });
    el.lens = h('span.tab-lens', { 'aria-hidden': 'true' }, h('span.tab-lens-in'));
    el.tabbar = h('div.tabbar', { role: 'tablist', 'aria-label': '탭' }, el.lens,
      TABS.map(t => h('button.tab', { type: 'button', role: 'tab', id: 'tab-' + t, dataset: { tab: t }, 'aria-selected': String(t === ui.tab), onclick: () => app.tab(t) },
        icon(TAB_ICON[t], 24), h('span.tab-label', null, TAB_LABEL[t]))));
    el.circle = h('button.tab-circle', { type: 'button', onclick: onCircle });
    el.stage.append(h('div.tabbar-wrap', null, el.tabbar, el.circle));
    el.scrim = h('div.scrim', { 'aria-hidden': 'true', onclick: () => { const t = sheets[sheets.length - 1]; if (t) app.dismissSheet(t); } });
    el.sheets = h('div.sheet-layer');
    el.ringLayer = h('div.ring-layer');
    el.island = h('button.island', { type: 'button', hidden: true, onclick: onIslandTap });
    el.toasts = h('div.toasts', { role: 'status', 'aria-live': 'polite' });
    el.menuLayer = h('div.menu-layer');
    el.alertLayer = h('div.alert-layer');
    el.phone.append(el.stage, el.status, el.scrim, el.sheets, el.toasts, el.ringLayer, el.island, el.menuLayer, el.alertLayer,
      h('div.home-ind', { 'aria-hidden': 'true' }));
    el.webRoot = h('div.web-root');
    el.webToasts = h('div.w-toasts', { role: 'status', 'aria-live': 'polite' });
    el.webAlerts = h('div.w-alert-layer');
    el.browser = h('div.browser', { role: 'region', 'aria-label': 'Let’s alarm 웹 관리(Apple 패턴 적용)' }, el.webRoot, el.webToasts, el.webAlerts);
  }
  function updateTabbar() {
    el.tabbar.querySelectorAll('.tab').forEach(b => b.setAttribute('aria-selected', String(b.dataset.tab === ui.tab)));
    el.lens.style.transform = `translateX(${TABS.indexOf(ui.tab) * TAB_W}px)`;
    const c = el.circle;
    if (ui.tab === 'today') { c.hidden = false; c.replaceChildren(icon('plus', 26)); c.setAttribute('aria-label', '알람 추가'); }
    else if (ui.tab === 'together') { c.hidden = false; c.replaceChildren(icon('personPlus', 24)); c.setAttribute('aria-label', '초대 링크 열기'); }
    else c.hidden = true;
  }
  function onCircle() {
    if (ui.tab === 'today') app.act.newAlarm();
    else if (ui.tab === 'together') {
      if (S().invites.length) app.openSheet('invite/' + S().invites[0].id);
      else app.toast('받은 초대 링크가 없어요');
    }
  }

  /* ───────────── 페이지 · 스택 ───────────── */
  function captureFocus(container) {
    const a = document.activeElement;
    if (!a || !container.contains(a)) return null;
    const k = a.closest('[data-k]');
    return { k: k && k.dataset.k, sel: typeof a.selectionStart === 'number' ? [a.selectionStart, a.selectionEnd] : null };
  }
  function restoreFocus(container, keep) {
    if (!keep || !keep.k) return;
    const n = container.querySelector(`[data-k="${CSS.escape(keep.k)}"]`);
    if (!n) return;
    n.focus({ preventScroll: true });
    if (keep.sel && n.setSelectionRange) { try { n.setSelectionRange(keep.sel[0], keep.sel[1]); } catch (e) { /* 무시 */ } }
  }
  function onScroll(page, scroll, lt) {
    if (!lt.isConnected || !lt.offsetHeight) return;
    const y = scroll.scrollTop;
    page.classList.toggle('scrolled', y > 2);
    page.classList.toggle('titled', y > lt.offsetHeight - 12);
  }
  function buildPage(route, canBack) {
    const page = h('section.page', { dataset: { route } });
    fillPage(page, route, canBack);
    return page;
  }
  function fillPage(page, route, canBack) {
    const spec = LA.screens.page(route);
    const old = page.querySelector(':scope > .scroll');
    const y = old ? old.scrollTop : 0;
    const keep = captureFocus(page);
    const dimOp = page.querySelector(':scope > .page-dim') ? page.querySelector(':scope > .page-dim').style.opacity : '';
    page.replaceChildren();
    page.setAttribute('aria-label', spec.title);
    const back = canBack ? circleBtn('chevL', `뒤로: ${spec.back || '이전 화면'}`, () => app.pop(), 'glass') : null;
    const lt = h('div.large-title', null, h('h1.lt', { tabindex: '-1' }, spec.title), spec.sub ? h('p.lt-sub', null, spec.sub) : null);
    const scroll = h('div.scroll', null, lt, spec.body, h('div.scroll-end', { 'aria-hidden': 'true' }));
    const dim = h('div.page-dim', { 'aria-hidden': 'true' });
    if (dimOp) dim.style.opacity = dimOp;
    page.append(
      h('header.navbar', null, h('div.nav-left', null, back), h('div.nav-title', { 'aria-hidden': 'true' }, spec.title), h('div.nav-right', null, spec.actions || null)),
      scroll, h('div.edge-fade', { 'aria-hidden': 'true' }), dim);
    scroll.addEventListener('scroll', () => onScroll(page, scroll, lt), { passive: true });
    scroll.scrollTop = y;
    onScroll(page, scroll, lt);
    requestAnimationFrame(() => onScroll(page, scroll, lt));
    restoreFocus(page, keep);
  }
  function initTab(t) {
    el.panes[t].replaceChildren();
    const p = buildPage(t, false);
    p.classList.add('page-front');
    el.panes[t].append(p);
    stacks[t] = [{ route: t, el: p }];
  }
  function focusTitle(page) { const t = page && page.querySelector('h1.lt'); if (t) t.focus({ preventScroll: true }); }

  app.push = route => {
    if (navBusy) return;
    const stack = stacks[ui.tab];
    const prev = stack[stack.length - 1];
    const p = buildPage(route, true);
    el.panes[ui.tab].append(p);
    stack.push({ route, el: p });
    closeSwipes();
    navBusy = true;
    M.push(p, prev.el).then(() => { prev.el.classList.add('covered'); navBusy = false; focusTitle(p); });
    updateNotes(); renderViewerControls();
  };
  app.pop = () => {
    const stack = stacks[ui.tab];
    if (stack.length < 2 || navBusy) return;
    const top = stack.pop(), below = stack[stack.length - 1];
    below.el.classList.remove('covered');
    fillPage(below.el, below.route, stack.length > 1);
    navBusy = true;
    M.pop(top.el, below.el).then(() => { top.el.remove(); navBusy = false; focusTitle(below.el); });
    updateNotes(); renderViewerControls();
  };
  function popToRoot(t) {
    const stack = stacks[t];
    while (stack.length > 1) stack.pop().el.remove();
    const root = stack[0];
    root.el.classList.remove('covered');
    root.el.style.transform = '';
    const d = root.el.querySelector(':scope > .page-dim'); if (d) d.style.opacity = '';
    fillPage(root.el, root.route, false);
  }
  app.tab = t => {
    closeMenu();
    if (t === ui.tab) {
      // iOS: 선택된 탭을 다시 누르면 루트로 돌아가고 맨 위로 스크롤
      if (stacks[t].length > 1) { popToRoot(t); }
      const sc = stacks[t][0].el.querySelector('.scroll');
      if (sc) sc.scrollTo({ top: 0, behavior: M.reduced() ? 'auto' : 'smooth' });
      updateNotes(); renderViewerControls();
      return;
    }
    const from = TABS.indexOf(ui.tab), to = TABS.indexOf(t);
    el.panes[ui.tab].hidden = true;
    ui.tab = t;
    ui.editMode = false;
    el.panes[t].hidden = false;
    const stack = stacks[t], top = stack[stack.length - 1];
    fillPage(top.el, top.route, stack.length > 1);
    M.tabSwap(el.panes[t]);
    M.moveLens(el.lens, from * TAB_W, to * TAB_W);
    updateTabbar(); updateNotes(); renderViewerControls();
  };
  function goTab(t, keepIsland) {
    setView('app');
    resetOverlays(keepIsland);
    popToRoot(t);
    if (ui.tab !== t) app.tab(t); else { updateTabbar(); app.refresh(); }
  }

  /* 가장자리에서 오른쪽으로 끌어 뒤로(인터랙티브 팝) */
  function bindEdgeSwipe() {
    let g = null;
    el.stage.addEventListener('pointerdown', e => {
      if (e.button !== 0 || navBusy || sheets.length) return;
      const stack = stacks[ui.tab];
      if (stack.length < 2) return;
      const top = stack[stack.length - 1].el;
      const r = top.getBoundingClientRect();
      if ((e.clientX - r.left) / ui.scale > 24) return;
      g = { x: e.clientX, top, below: stack[stack.length - 2].el, w: top.offsetWidth, dx: 0, v: 0, lx: e.clientX, lt: e.timeStamp, id: e.pointerId };
      g.below.classList.remove('covered');
      g.dim = g.below.querySelector(':scope > .page-dim');
      el.stage.setPointerCapture(e.pointerId);
    });
    el.stage.addEventListener('pointermove', e => {
      if (!g || e.pointerId !== g.id) return;
      g.dx = Math.max(0, (e.clientX - g.x) / ui.scale);
      const p = g.dx / g.w;
      g.top.style.transform = `translateX(${g.dx}px)`;
      g.below.style.transform = `translateX(${-30 + 30 * p}%)`;
      if (g.dim) g.dim.style.opacity = String(1 - p);
      const dt = e.timeStamp - g.lt;
      if (dt > 0) g.v = 0.6 * ((e.clientX - g.lx) / ui.scale / dt) + 0.4 * g.v;
      g.lx = e.clientX; g.lt = e.timeStamp;
    });
    const end = e => {
      if (!g || e.pointerId !== g.id) return;
      const { top, below, dx, w, v } = g; g = null;
      if (dx < 2) { below.classList.add('covered'); return; }
      if (dx / w > 0.35 || v > 0.45) {
        const stack = stacks[ui.tab];
        stack.pop();
        fillPage(below, stack[stack.length - 1].route, stack.length > 1);
        navBusy = true;
        M.pop(top, below, dx).then(() => { top.remove(); navBusy = false; focusTitle(below); updateNotes(); renderViewerControls(); });
      } else {
        M.cancelPop(top, below, dx).then(() => below.classList.add('covered'));
      }
    };
    el.stage.addEventListener('pointerup', end);
    el.stage.addEventListener('pointercancel', end);
  }

  /* 행 스와이프 동작(iOS 목록) */
  let swipeG = null, suppressClick = false;
  function closeSwipes(except) {
    el.phone.querySelectorAll('.swipe.open').forEach(sw => { if (sw !== except) setSwipe(sw, false); });
  }
  function setSwipe(sw, open, from) {
    const c = sw.querySelector('.swipe-content');
    const acts = sw.querySelector('.swipe-actions');
    const aw = +sw.dataset.aw;
    const to = open ? -aw : 0;
    const cur = from != null ? from : (open ? 0 : -aw);
    sw.classList.toggle('open', open);
    acts.style.width = aw + 'px';
    c.style.transform = `translateX(${to}px)`;
    sw.classList.add('moving');
    const done = () => sw.classList.remove('moving');
    if (!M.reduced()) M.run(c, [{ transform: `translateX(${cur}px)` }, { transform: `translateX(${to}px)` }], M.withSpring(M.S.snap)).then(done);
    else done();
    acts.querySelectorAll('button').forEach(b => { b.tabIndex = open ? 0 : -1; });
  }
  app.openSwipe = sw => { closeSwipes(sw); setSwipe(sw, true); const b = sw.querySelector('.swipe-actions button'); if (b) setTimeout(() => b.focus(), 50); };
  function bindSwipeRows() {
    el.phone.addEventListener('pointerdown', e => {
      const open = el.phone.querySelector('.swipe.open');
      if (open && !e.target.closest('.swipe-actions')) {
        const inside = open.contains(e.target);
        setSwipe(open, false);
        if (inside || e.target.closest('.swipe-content')) { suppressClick = true; return; }
      }
      const c = e.target.closest('.swipe-content');
      if (!c || e.button !== 0 || ui.editMode || e.target.closest('.switch')) return;
      const sw = c.parentElement;
      swipeG = { c, sw, aw: +sw.dataset.aw, x: e.clientX, y: e.clientY, dx: 0, lock: null, v: 0, lx: e.clientX, lt: e.timeStamp, id: e.pointerId };
    }, true);
    el.phone.addEventListener('pointermove', e => {
      const g = swipeG;
      if (!g || e.pointerId !== g.id) return;
      const mx = (e.clientX - g.x) / ui.scale, my = (e.clientY - g.y) / ui.scale;
      if (g.lock == null) {
        if (Math.abs(mx) < 8 && Math.abs(my) < 8) return;
        g.lock = Math.abs(mx) > Math.abs(my) ? 'x' : 'y';
        if (g.lock === 'x') { g.sw.classList.add('moving'); try { g.c.setPointerCapture(e.pointerId); } catch (er) { /* 무시 */ } }
      }
      if (g.lock !== 'x') return;
      const full = g.sw.offsetWidth;
      let dx = mx;
      if (dx > 0) dx = M.rubber(dx, 100);
      if (dx < -g.aw) dx = -g.aw - M.rubber(-dx - g.aw, full, 0.9);
      g.c.style.transform = `translateX(${dx}px)`;
      g.sw.querySelector('.swipe-actions').style.width = Math.max(g.aw, -dx) + 'px';
      g.sw.classList.toggle('full', -dx > full * 0.62);
      const dt = e.timeStamp - g.lt;
      if (dt > 0) g.v = 0.6 * ((e.clientX - g.lx) / ui.scale / dt) + 0.4 * g.v;
      g.lx = e.clientX; g.lt = e.timeStamp; g.dx = dx;
    });
    const end = e => {
      const g = swipeG;
      if (!g || e.pointerId !== g.id) return;
      swipeG = null;
      if (g.lock !== 'x') return;
      suppressClick = true;
      setTimeout(() => { suppressClick = false; }, 60);
      if (g.sw.classList.contains('full')) {
        g.sw.classList.remove('full');
        const b = g.sw.querySelector('.swipe-actions button');
        if (b) b.click();
        return;
      }
      const open = (-g.dx > g.aw / 2 || g.v < -0.3) && g.v < 0.3;
      setSwipe(g.sw, open, g.dx);
    };
    el.phone.addEventListener('pointerup', end);
    el.phone.addEventListener('pointercancel', end);
    el.phone.addEventListener('click', e => {
      if (suppressClick && !e.target.closest('.swipe-actions')) { e.stopPropagation(); e.preventDefault(); suppressClick = false; }
    }, true);
  }

  /* ───────────── 시트 ───────────── */
  function yOf(d) { return d === 'large' ? 0 : LARGE_H - MED_H; }
  function curY(rec) { return new DOMMatrixReadOnly(getComputedStyle(rec.el).transform).m42 || 0; }
  function setVis(rec) { rec.el.style.setProperty('--vis', (LARGE_H - yOf(rec.detent)) + 'px'); }
  function sheetPage(rec) {
    const spec = rec.spec;
    const tid = `sheet-t-${rec.id}-${++uid}`;
    rec.el.setAttribute('aria-labelledby', tid);
    const left = spec.left === null ? null
      : circleBtn((spec.left && spec.left.icon) || 'xmark', (spec.left && spec.left.label) || '닫기',
        (spec.left && spec.left.onClick) || (() => app.dismissSheet(rec)), 'glass');
    const right = spec.right ? circleBtn(spec.right.icon || 'check', spec.right.label, spec.right.onClick, 'tint', spec.right.disabled) : null;
    return h('div.sheet-page', null,
      h('header.sheet-head', null,
        h('div.sh-side', null, left),
        h('h2.sheet-title', { id: tid, class: spec.hideTitle ? 'vh' : null }, spec.title),
        h('div.sh-side.end', null, right)),
      h('div.sheet-body', null, spec.body),
      h('div.page-dim', { 'aria-hidden': 'true' }));
  }
  function fillSheet(rec) {
    rec.spec = LA.screens.sheet(rec.route, rec);
    const old = rec.page;
    const y = old ? old.querySelector('.sheet-body').scrollTop : 0;
    const keep = captureFocus(rec.el);
    rec.page = sheetPage(rec);
    if (old) old.replaceWith(rec.page); else rec.el.prepend(rec.page);
    rec.page.querySelector('.sheet-body').scrollTop = y;
    restoreFocus(rec.el, keep);
  }
  app.openSheet = (route, opts = {}) => {
    closeMenu(); closeSwipes();
    const rec = { route, opts, id: ++uid, returnFocus: document.activeElement, el: h('div.sheet', { role: 'dialog', 'aria-modal': 'true' }) };
    rec.spec = LA.screens.sheet(route, rec);
    rec.detents = rec.spec.detents || ['large'];
    rec.detent = opts.detent || rec.spec.initial || rec.detents[rec.detents.length - 1];
    rec.el.style.height = LARGE_H + 'px';
    rec.page = sheetPage(rec);
    const grab = h('button.sheet-grab', {
      type: 'button', 'aria-label': rec.detents.length > 1 ? '시트 크기 바꾸기' : '시트 손잡이', tabindex: rec.detents.length > 1 ? '0' : '-1',
      onclick: () => {
        if (rec.dragged) { rec.dragged = false; return; }
        if (rec.detents.length < 2) return;
        const y = curY(rec);
        rec.detent = rec.detent === 'large' ? 'medium' : 'large';
        setVis(rec); M.sheetTo(rec.el, y, yOf(rec.detent)); syncDepth();
      }
    }, h('span'));
    rec.el.append(rec.page, grab);
    setVis(rec);
    el.sheets.append(rec.el);
    sheets.push(rec);
    bindSheetDrag(rec);
    M.sheetTo(rec.el, LARGE_H, yOf(rec.detent));
    syncDepth();
    setTimeout(() => focusIn(rec.page), 40);
    updateNotes(); renderViewerControls();
    return rec;
  };
  app.sheetGo = (rec, route) => {
    rec.route = route;
    rec.spec = LA.screens.sheet(route, rec);
    const old = rec.page;
    rec.page = sheetPage(rec);
    rec.el.insertBefore(rec.page, old.nextSibling);
    M.push(rec.page, old).then(() => { old.remove(); focusIn(rec.page); });
    updateNotes();
  };
  app.dismissSheet = rec => {
    rec = rec || sheets[sheets.length - 1];
    if (!rec) return;
    if (rec.spec.confirmDismiss && !rec.spec.confirmDismiss()) {
      app.alert({
        title: '변경 사항을 버릴까요?', message: '저장하지 않은 알람 설정이 사라져요.',
        buttons: [{ label: '계속 편집', style: 'cancel' }, { label: '버리기', style: 'destructive', onClick: () => app.closeSheet(rec) }]
      });
      return;
    }
    app.closeSheet(rec);
  };
  app.closeSheet = rec => {
    rec = rec || sheets[sheets.length - 1];
    const i = sheets.indexOf(rec);
    if (i < 0) return Promise.resolve();
    sheets.splice(i, 1);
    const y = curY(rec);
    const p = M.sheetTo(rec.el, y, LARGE_H, M.S.nav).then(() => rec.el.remove());
    syncDepth();
    if (rec.spec.onClose) rec.spec.onClose();
    const rf = rec.returnFocus;
    if (rf && document.contains(rf) && !rf.closest('[inert]')) rf.focus({ preventScroll: true });
    app.refresh(); updateNotes(); renderViewerControls();
    return p;
  };
  function setDepthLive(p) {
    depth = p;
    el.phone.classList.toggle('depth', p > 0.5);
    el.stage.style.transform = `translateY(${10 * p}px) scale(${1 - 0.07 * p})`;
    el.stage.style.borderRadius = `${44 * p}px`;
  }
  function syncDepth() {
    const want = sheets.length && sheets[0].detent === 'large' ? 1 : 0;
    if (Math.abs(want - depth) > 0.001) { M.stageDepth(el.stage, depth, want); depth = want; }
    el.phone.classList.toggle('depth', want === 1);
    el.scrim.classList.toggle('on', sheets.length > 0);
    sheets.forEach((r, i) => r.el.classList.toggle('sheet-under', i < sheets.length - 1));
    syncInert();
  }
  function bindSheetDrag(rec) {
    let g = null;
    rec.el.addEventListener('pointerdown', e => {
      if (e.button !== 0 || rec !== sheets[sheets.length - 1]) return;
      const t = e.target;
      if (!t.closest('.sheet-grab, .sheet-head') || (t.closest('button, input, a, select, textarea') && !t.closest('.sheet-grab'))) return;
      rec.el.getAnimations().forEach(a => { try { a.commitStyles(); } catch (er) { /* 무시 */ } a.cancel(); });
      g = { y: e.clientY, base: curY(rec), last: e.clientY, lt: e.timeStamp, v: 0, moved: false, id: e.pointerId };
      rec.el.setPointerCapture(e.pointerId);
    });
    rec.el.addEventListener('pointermove', e => {
      if (!g || e.pointerId !== g.id) return;
      const dy = (e.clientY - g.y) / ui.scale;
      if (Math.abs(dy) > 4) g.moved = true;
      if (!g.moved) return;
      rec.el.classList.add('dragging');
      let y = g.base + dy;
      if (y < 0) y = -M.rubber(-y, LARGE_H);
      rec.el.style.transform = `translateY(${y}px)`;
      const dt = e.timeStamp - g.lt;
      if (dt > 0) g.v = 0.6 * ((e.clientY - g.last) / ui.scale / dt) + 0.4 * g.v;
      g.last = e.clientY; g.lt = e.timeStamp;
      if (rec === sheets[0]) setDepthLive(clamp(1 - y / (LARGE_H - MED_H), 0, 1));
    });
    const end = e => {
      if (!g || e.pointerId !== g.id) return;
      const moved = g.moved, v = g.v;
      g = null;
      rec.el.classList.remove('dragging');
      if (!moved) return;
      rec.dragged = true;
      setTimeout(() => { rec.dragged = false; }, 50);
      const y = curY(rec);
      const proj = y + M.project(v);
      const cands = rec.detents.map(d => ({ d, y: yOf(d) }));
      if (rec.spec.dismissable !== false) cands.push({ d: 'dismiss', y: LARGE_H });
      let best = cands[0];
      for (const c of cands) if (Math.abs(c.y - proj) < Math.abs(best.y - proj)) best = c;
      if (best.d === 'dismiss') {
        if (rec.spec.confirmDismiss && !rec.spec.confirmDismiss()) {
          M.sheetTo(rec.el, y, yOf(rec.detent)); depth = rec === sheets[0] ? depth : depth; syncDepth();
          app.dismissSheet(rec);
          return;
        }
        app.closeSheet(rec);
        return;
      }
      rec.detent = best.d;
      setVis(rec);
      M.sheetTo(rec.el, y, best.y);
      syncDepth();
    };
    rec.el.addEventListener('pointerup', end);
    rec.el.addEventListener('pointercancel', end);
  }

  /* ───────────── 경고창 · 메뉴 · 토스트 ───────────── */
  app.alert = ({ title, message, buttons, input }) => {
    closeMenu();
    const id = ++uid;
    const rec = { returnFocus: document.activeElement };
    let field = null;
    const close = b => {
      const i = alerts.indexOf(rec);
      if (i < 0) return;
      alerts.splice(i, 1);
      M.alertOut(rec.box);
      M.fade(rec.back, 1, 0, 160).then(() => rec.back.remove());
      syncInert();
      const rf = rec.returnFocus;
      if (rf && document.contains(rf) && !rf.closest('[inert]')) rf.focus({ preventScroll: true });
      if (b && b.onClick) b.onClick(field ? field.value : undefined);
    };
    rec.cancel = () => close(buttons.find(b => b.style === 'cancel') || null);
    const stacked = buttons.length > 2 || buttons.some(b => b.label.length > 9);
    if (input) field = h('input.alert-input', { type: 'text', 'aria-label': input.label, placeholder: input.placeholder || '', maxlength: '30', value: input.value || '' });
    rec.box = h('div.alert', { role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': `al-t-${id}`, 'aria-describedby': message ? `al-m-${id}` : null },
      h('h2.alert-title', { id: `al-t-${id}` }, title),
      message ? h('p.alert-msg', { id: `al-m-${id}` }, message) : null,
      field,
      h('div.alert-btns' + (stacked ? '.stacked' : ''), null, buttons.map(b =>
        h('button.alert-btn' + (b.style === 'destructive' ? '.destructive' : '') + (b.style === 'cancel' ? '.cancel' : '') + (b.style === 'default' ? '.default' : ''),
          { type: 'button', onclick: () => close(b) }, b.label))));
    rec.back = h('div.alert-backdrop', null, rec.box);
    (ui.view === 'web' ? el.webAlerts : el.alertLayer).append(rec.back);
    alerts.push(rec);
    M.fade(rec.back, 0, 1, 200);
    M.alertIn(rec.box);
    syncInert();
    setTimeout(() => (field || rec.box.querySelector('.alert-btn.cancel') || rec.box.querySelector('.alert-btn')).focus(), 30);
    return rec;
  };
  app.menu = (anchor, items, label) => {
    closeMenu();
    const pr = el.phone.getBoundingClientRect(), r = anchor.getBoundingClientRect();
    const s = ui.scale;
    const right = (pr.right - r.right) / s, top = (r.bottom - pr.top) / s + 6;
    const menu = h('div.menu', { role: 'menu', 'aria-label': label },
      items.map(it => h('button.menu-item', {
        type: 'button', role: 'menuitemradio', 'aria-checked': String(!!it.checked),
        onclick: () => { closeMenu(true); it.onClick(); }
      }, h('span.mi-check', { 'aria-hidden': 'true' }, it.checked ? icon('check', 18) : null), h('span.mi-label', null, it.label))));
    const below = top + items.length * 50 + 20 < PH;
    Object.assign(menu.style, below ? { top: top + 'px' } : { bottom: (pr.bottom - r.top) / s + 6 + 'px' }, { right: Math.max(12, right) + 'px', transformOrigin: below ? 'top right' : 'bottom right' });
    const catcher = h('div.menu-catcher', { onclick: () => closeMenu(true) });
    el.menuLayer.append(catcher, menu);
    menuRec = { menu, catcher, anchor };
    M.menuIn(menu);
    const first = menu.querySelector('[aria-checked="true"]') || menu.querySelector('.menu-item');
    first.focus();
    menu.addEventListener('keydown', e => {
      const list = [...menu.querySelectorAll('.menu-item')];
      const i = list.indexOf(document.activeElement);
      if (e.key === 'ArrowDown') { e.preventDefault(); list[(i + 1) % list.length].focus(); }
      if (e.key === 'ArrowUp') { e.preventDefault(); list[(i - 1 + list.length) % list.length].focus(); }
    });
  };
  function closeMenu(returnFocus) {
    if (!menuRec) return;
    const { menu, catcher, anchor } = menuRec;
    menuRec = null;
    catcher.remove();
    M.menuOut(menu).then(() => menu.remove());
    if (returnFocus && anchor && document.contains(anchor)) anchor.focus({ preventScroll: true });
  }
  app.toast = (text, ic) => {
    const t = h('div.toast', null, ic ? icon(ic, 18) : null, h('span', null, text));
    const host = ui.view === 'web' ? el.webToasts : el.toasts;
    host.append(t);
    while (host.children.length > 2) host.firstElementChild.remove();
    if (!M.reduced()) M.run(t, [{ opacity: 0, transform: 'translateY(16px) scale(.96)' }, { opacity: 1, transform: 'none' }], M.withSpring(M.S.alert));
    setTimeout(() => M.fade(t, 1, 0, 220).then(() => t.remove()), 2800);
  };

  /* ───────────── 모달 순서 · 포커스 ───────────── */
  function topModalEl() {
    if (alerts.length) return alerts[alerts.length - 1].box;
    if (ringRec) return ringRec.el;
    if (sheets.length) return sheets[sheets.length - 1].el;
    return null;
  }
  function syncInert() {
    const layers = [el.stage, ...sheets.map(r => r.el), ringRec && ringRec.el, ...alerts.map(a => a.back)].filter(Boolean);
    layers.forEach((L, i) => { L.inert = i < layers.length - 1; });
    el.island.inert = layers.length > 1;
    el.scrim.style.zIndex = '';
  }
  function focusables(root) {
    return [...root.querySelectorAll('button:not([disabled]), input:not([disabled]), a[href], [tabindex="0"], textarea, select')]
      .filter(n => n.offsetParent !== null && !n.closest('[inert]') && n.tabIndex >= 0);
  }
  function focusIn(root) {
    const t = root.querySelector('h2.sheet-title:not(.vh)');
    const f = focusables(root).find(n => !n.classList.contains('sheet-grab'));
    if (t) { t.tabIndex = -1; t.focus({ preventScroll: true }); } else if (f) f.focus({ preventScroll: true });
  }
  function bindKeys() {
    document.addEventListener('keydown', e => {
      if (e.key === 'Escape') {
        if (menuRec) { closeMenu(true); e.preventDefault(); return; }
        if (alerts.length) { alerts[alerts.length - 1].cancel(); e.preventDefault(); return; }
        if (ringRec) return; // 울림은 Esc로 끄지 않는다
        if (sheets.length) { app.dismissSheet(sheets[sheets.length - 1]); e.preventDefault(); return; }
      }
      if (e.key === 'Tab') {
        const root = menuRec ? menuRec.menu : topModalEl();
        if (!root) return;
        const f = focusables(root);
        if (!f.length) return;
        const i = f.indexOf(document.activeElement);
        if (e.shiftKey && (i <= 0)) { e.preventDefault(); f[f.length - 1].focus(); }
        else if (!e.shiftKey && (i === f.length - 1 || i < 0)) { e.preventDefault(); f[0].focus(); }
      }
    });
  }

  /* ───────────── 울림 · 상단 알약 ───────────── */
  function testAlarm() {
    const n = new Date();
    return st.alarm({ id: 'test', name: '시험 울림', hour: n.getHours(), min: n.getMinutes(), days: [false, false, false, false, false, false, false] });
  }
  app.ring = (alarmId, opts = {}) => {
    if (ringRec) return;
    const a = opts.test ? testAlarm() : st.alarmById(alarmId);
    if (!a) return;
    setView('app');
    closeMenu();
    hideIsland(true);
    ringRec = { a, test: !!opts.test, started: Date.now(), multi: ui.multi };
    if (a.kind === 'group') {
      const g = st.group(a.groupId);
      if (g) {
        const now = new Date();
        g.current = { alarmId: a.id, updated: st.fmtTime(now.getHours(), now.getMinutes()) };
        const me = g.members.find(m => m.me);
        if (me && g.share) me.status = { t: 'ringing' };
      }
    }
    ringRec.el = h('div.ring', { role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-title', 'aria-describedby': 'ring-desc' });
    fillRing();
    el.ringLayer.append(ringRec.el);
    el.phone.classList.add('ringing');
    M.ringIn(ringRec.el, ringRec.el.querySelector('.ring-content'));
    syncInert();
    setTimeout(() => { const b = ringRec && ringRec.el.querySelector('.ring-dismiss'); if (b) b.focus({ preventScroll: true }); }, 140);
    updateNotes(); renderViewerControls();
  };
  function fillRing() {
    const keep = captureFocus(ringRec.el);
    ringRec.el.replaceChildren(h('div.ring-bg', { 'aria-hidden': 'true' }, h('span.ring-glow')), LA.screens.ring(ringRec));
    restoreFocus(ringRec.el, keep);
  }
  function endRing(result) {
    const rec = ringRec;
    if (!rec) return;
    ringRec = null;
    ui.ringEnding = true;
    el.phone.classList.remove('ringing');
    M.ringOut(rec.el, rec.el.querySelector('.ring-content')).then(() => { rec.el.remove(); ui.ringEnding = false; if (result) showIsland(result); });
    syncInert();
    app.refresh(); updateNotes(); renderViewerControls();
  }
  function showIsland(info) {
    clearTimeout(islandTimer);
    const ic = { done: 'check', snooze: 'zzz', sending: 'applied', info: 'info' }[info.kind] || 'check';
    el.island.className = 'island is-' + info.kind;
    el.island.replaceChildren(...[h('span.isl-ic', null, icon(ic, 18)), h('span.isl-text', null, info.text),
      info.until ? h('span.isl-count', { dataset: { tick: 'count', until: String(info.until) } }, '') : null].filter(Boolean));
    el.island.setAttribute('aria-label', info.kind === 'snooze' ? `스누즈 중: ${info.text}. 오늘 탭에서 보기` : info.text);
    el.island.dataset.kind = info.kind;
    M.islandShow(el.island);
    tick();
    if (info.kind !== 'snooze') islandTimer = setTimeout(() => hideIsland(), info.ms || 1900);
  }
  function hideIsland(now) {
    clearTimeout(islandTimer);
    if (el.island.hidden) return;
    if (now) { el.island.hidden = true; return; }
    M.islandHide(el.island);
  }
  app.updateIsland = text => { const t = el.island.querySelector('.isl-text'); if (t) t.textContent = text; };
  function onIslandTap() {
    if (el.island.dataset.kind === 'snooze') goTab('today', true);
    else hideIsland();
  }

  /* ───────────── 동작 ───────────── */
  const act = app.act = {};
  const nowHM = () => { const n = new Date(); return st.fmtTime(n.getHours(), n.getMinutes()); };
  function addHistory(o) { S().history.push(Object.assign({ id: 'h' + (++uid) + Date.now(), ts: Date.now(), source: 'this' }, o)); }
  function meOf(g) { return g && g.members.find(m => m.me); }

  act.newAlarm = () => {
    ui.drafts['edit/new'] = st.alarm({ id: 'new', hour: 7, min: 0, name: '', days: st.wk.slice() });
    app.openSheet('edit/new');
  };
  const snapshot = d => { const c = Object.assign({}, d); delete c._orig; return JSON.stringify(c); };
  act.draft = route => {
    let d = ui.drafts[route];
    if (!d) {
      const a = st.alarmById(route.slice(5));
      d = ui.drafts[route] = a ? JSON.parse(JSON.stringify(a)) : st.alarm({ id: 'new' });
    }
    if (d._orig == null) d._orig = snapshot(d);
    return d;
  };
  act.isDirty = route => { const d = ui.drafts[route]; return !!d && snapshot(d) !== d._orig; };
  act.toggleAlarm = (id, on) => {
    const a = st.alarmById(id);
    if (!a) return;
    if (a.kind === 'personal') a.enabled = on; else a.join = on;
    if (S().account && !ui.online) a.sync = 'pending';
    if (on) { const n = st.nextRing(a); if (n) app.toast(`${st.relDay(n)} ${st.fmtTime(n.getHours(), n.getMinutes())}에 울려요 · ${st.until(n)}`, 'alarm'); }
    else app.toast(a.kind === 'group' ? '이 알람에 참여하지 않아요 · 이 기기 예약 취소' : '알람을 껐어요');
    st.save();
    app.refreshSoon(300);
  };
  act.save = route => {
    const d = ui.drafts[route];
    if (!d) return;
    if (d.kind === 'group' && !d.groupId) { app.toast('그룹을 골라 주세요', 'warn'); return; }
    const clean = Object.assign({}, d); delete clean._orig;
    const offline = !ui.online && S().account;
    let target;
    if (route === 'edit/new') {
      clean.id = 'a' + Date.now().toString(36);
      if (clean.kind === 'personal') clean.enabled = true;
      S().alarms.push(clean);
      target = clean;
    } else {
      target = st.alarmById(route.slice(5));
      Object.assign(target, clean);
    }
    if (offline) target.sync = 'pending';
    delete ui.drafts[route];
    const top = sheets.find(r => r.route === route);
    if (top) app.closeSheet(top);
    const n = st.isActive(target) ? st.nextRing(target) : null;
    if (offline && target.kind === 'group' && st.canEditSchedule(target)) app.toast('오프라인 — 그룹 일정은 초안으로 보관하고 연결되면 공유해요', 'wifiSlash');
    else app.toast(n ? `저장했어요 · ${st.relDay(n)} ${st.fmtTime(n.getHours(), n.getMinutes())}, ${st.until(n)}` : '저장했어요', 'check');
    if (!S().firstSaved) { S().firstSaved = true; setTimeout(() => app.openSheet('ready', { first: true }), 520); }
    st.save(); app.refresh();
  };
  act.remove = id => {
    const a = st.alarmById(id);
    if (!a) return;
    S().alarms = S().alarms.filter(x => x.id !== id);
    st.save();
    app.toast(`‘${a.name || '알람'}’ 삭제함`, 'trash');
  };
  act.removeRow = (id, row) => {
    const go = () => { act.remove(id); app.refresh(); };
    if (row) M.collapse(row).then(go); else go();
  };
  act.setConsent = (route, kind, on) => {
    const d = ui.drafts[route];
    const a = st.alarmById(route.slice(5));
    const key = kind === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze';
    const scopeKey = kind === 'dismiss' ? 'dismissScope' : 'snoozeScope';
    [d, a].forEach(x => { if (x) { x[key] = on; if (!on) x[scopeKey] = 'self'; } });
    if (d && a) { const c = JSON.parse(d._orig || '{}'); c[key] = on; if (!on) c[scopeKey] = 'self'; d._orig = JSON.stringify(c); }
    app.toast(on ? (kind === 'dismiss' ? '원격 해제를 허용했어요' : '원격 스누즈를 허용했어요')
      : '철회했어요 · 이 기기에서 바로 막고 범위는 ‘내 기기만’으로', on ? 'check' : 'shield');
    st.save(); app.refreshSoon(300);
  };
  act.setShare = (gid, on) => {
    const g = st.group(gid);
    if (!g) return;
    g.share = on;
    const me = meOf(g);
    if (me) { me.share = on; if (!on) me.status = null; }
    app.toast(on ? '내 해제·스누즈를 이 그룹에 공개해요' : '공개를 껐어요 · 지난 기록도 그룹에서 숨겨요', on ? 'people' : 'eyeSlash');
    st.save(); app.refreshSoon(300);
  };
  act.leave = gid => {
    const g = st.group(gid);
    S().groups = S().groups.filter(x => x.id !== gid);
    S().alarms = S().alarms.filter(a => a.groupId !== gid);
    st.save();
    popToRoot('together');
    app.toast(`‘${g ? g.name : '그룹'}’에서 나왔어요 · 이 기기의 그룹 알람 예약을 지웠어요`, 'check');
    app.refresh();
  };
  act.createGroup = name => {
    const v = (name || '').trim();
    if (!v) { app.toast('그룹 이름을 입력해 주세요', 'warn'); return; }
    S().groups.push({ id: 'g' + Date.now().toString(36), name: v.slice(0, 30), hue: 'violet', role: 'owner', share: false, members: [{ id: 'me', name: S().account.name, role: 'owner', me: true }], current: null });
    st.save(); app.refresh();
    app.toast(`‘${v.slice(0, 30)}’ 그룹을 만들었어요`, 'check');
  };
  act.join = (inviteId, displayName) => {
    const inv = S().invites.find(i => i.id === inviteId);
    if (!inv) return null;
    const gid = 'g' + Date.now().toString(36);
    const name = (displayName || '').trim().slice(0, 20) || S().account.name;
    const others = ['태오', '가은', '준서', '보라', '시우'].slice(0, Math.max(0, inv.members - 1));
    S().groups.push({
      id: gid, name: inv.group, hue: inv.hue, role: 'member', share: false,
      members: [{ id: 'me', name, role: 'member', me: true }].concat(others.map((n, i) => ({ id: 'x' + i, name: n, role: i === 0 ? 'owner' : 'member', share: i % 2 === 0, status: null }))),
      current: null
    });
    inv.alarms.forEach((x, i) => S().alarms.push(st.alarm({
      id: gid + 'a' + i, kind: 'group', groupId: gid, hour: x.hour, min: x.min, name: x.name,
      days: st.DAY_SHORT.map(d => d === x.days), join: false
    })));
    S().invites = S().invites.filter(i => i.id !== inviteId);
    st.save();
    return gid;
  };
  act.startAccount = then => {
    app.alert({
      title: '만 16세 이상인가요?',
      message: '계정과 그룹은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 묻지 않아요.',
      buttons: [
        { label: '아니요', style: 'cancel', onClick: () => app.toast('로그인 없이 이 기기 알람은 계속 쓸 수 있어요', 'info') },
        { label: '예, 16세 이상', style: 'default', onClick: () => app.openSheet('login', { then, detent: 'medium' }) }
      ]
    });
  };
  act.loggedIn = rec => {
    S().account = { name: '나' };
    S().devices = [{ id: 'd1', name: 'Pixel 9', type: 'phone', me: true, receive: true, rev: 'r1', seen: '지금' }, { id: 'w1', name: 'Chrome(웹 관리)', type: 'web' }];
    st.save();
    const then = rec.opts.then;
    app.closeSheet(rec).then(() => {
      if (S().alarms.length) app.openSheet('migrate', { then });
      else { app.toast('로그인했어요', 'check'); if (then) then(); }
    });
    app.refresh();
  };
  act.logout = () => {
    app.alert({
      title: '로그아웃할까요?', message: '계정 알람과 그룹 알람의 예약을 이 기기에서 바로 지워요. 서버의 일정은 남아요.',
      buttons: [{ label: '취소', style: 'cancel' }, {
        label: '로그아웃', style: 'destructive', onClick: () => {
          const keepLocal = S().alarms.filter(a => a.kind === 'personal' && a.localOnly);
          Object.assign(S(), { account: null, groups: [], alarms: keepLocal, devices: S().devices.filter(d => d.me) });
          resetOverlays(); TABS.forEach(initTab); updateTabbar();
          app.toast('로그아웃했어요 · 계정 예약을 이 기기에서 지웠어요', 'check'); st.save(); app.refresh();
        }
      }]
    });
  };
  act.testRing = () => {
    const top = sheets[sheets.length - 1];
    const fire = Date.now() + 5000;
    ui.testAt = fire;
    if (top) app.closeSheet(top);
    app.toast('5초 뒤 시험 울림(실제 앱은 1분 뒤)', 'alarm');
  };
  function askHeard() {
    app.alert({
      title: '실제로 들렸나요?',
      message: '예약이 성공해도 소리가 안 날 수 있어요. 들렸을 때만 ‘준비됨’으로 기록해요.',
      buttons: [
        { label: '안 들렸어요', style: 'cancel', onClick: () => { addHistory({ type: 'test', alarm: '시험 울림', heard: false }); S().tested = false; st.save(); app.refresh(); app.openSheet('ready'); } },
        { label: '들렸어요', style: 'default', onClick: () => { addHistory({ type: 'test', alarm: '시험 울림', heard: true }); S().tested = true; st.save(); app.refresh(); app.toast('이 기기에서 알람 소리를 확인했어요', 'check'); } }
      ]
    });
  }
  act.dismiss = scope => {
    const rec = ringRec;
    if (!rec) return;
    const a = rec.a;
    if (rec.test) { endRing({ kind: 'done', text: '시험 울림 끝' }); setTimeout(askHeard, 900); return; }
    const at = nowHM();
    a.snoozeUsed = 0; a.snoozedUntil = null;
    if (a.kind === 'personal' && !a.days.some(Boolean)) a.enabled = false;
    addHistory({ type: 'dismiss', alarm: a.name || '알람', scope, alarmId: a.id, pending: scope === 'group' && !ui.online });
    if (a.kind === 'group') {
      const g = st.group(a.groupId);
      const me = meOf(g);
      if (g) g.current = { alarmId: a.id, updated: at };
      if (me && g.share) me.status = { t: 'dismiss', at };
      if (scope === 'group') {
        if (ui.online) {
          a.remote = null;
          endRing({ kind: 'sending', text: '그룹에 전달 중…' });
          setTimeout(() => {
            let n = 0;
            if (g) g.members.forEach(m => { if (!m.me && m.consentDismiss) { m.status = { t: 'applied', by: '나', at }; n++; } });
            app.updateIsland(n ? `동의한 멤버 ${n}명에게 적용` : '적용할 멤버 없음');
            st.save(); app.refresh();
          }, 1300);
          st.save();
          return;
        }
        a.remote = 'unconfirmed';
        endRing({ kind: 'done', text: '해제함 · 그룹 전달 대기' });
        app.toast('오프라인 — 이 기기는 멈췄고 그룹 전달은 연결되면 시도해요', 'wifiSlash');
        st.save();
        return;
      }
    }
    endRing({ kind: 'done', text: scope === 'thisDevice' ? '해제함 · 이 기기만' : '해제함 · 내 기기' });
    st.save();
  };
  act.dismissAll = () => {
    if (!ringRec) return;
    addHistory({ type: 'dismiss', alarm: ringRec.a.name, scope: 'thisDevice', all: true });
    ringRec.a.snoozedUntil = null; ringRec.a.snoozeUsed = 0;
    endRing({ kind: 'done', text: '현재 알람 모두 해제 · 이 기기' });
    st.save();
  };
  act.snooze = scope => {
    const rec = ringRec;
    if (!rec || rec.test) return;
    const a = rec.a;
    if (a.snoozeUsed >= 3) return;
    a.snoozeUsed++;
    a.snoozedUntil = Date.now() + a.snoozeMin * 60000;
    addHistory({ type: 'snooze', alarm: a.name || '알람', n: a.snoozeUsed, scope, alarmId: a.id });
    if (a.kind === 'group') {
      const g = st.group(a.groupId), me = meOf(g);
      if (me && g.share) me.status = { t: 'snooze', n: a.snoozeUsed, at: nowHM() };
      if (scope === 'group') app.toast(ui.online ? '그룹 스누즈를 보냈어요 · 지금 울리는 동의 멤버에게만' : '오프라인 — 그룹 스누즈는 연결되면 시도해요', 'zzz');
    }
    endRing({ kind: 'snooze', text: a.name || '알람', until: a.snoozedUntil });
    st.save();
  };
  act.ringNow = id => { const a = st.alarmById(id); if (a) { a.snoozedUntil = Date.now() - 1; tick(); } };
  act.endSnooze = id => {
    const a = st.alarmById(id);
    if (!a) return;
    a.snoozedUntil = null; a.snoozeUsed = 0;
    addHistory({ type: 'dismiss', alarm: a.name, scope: 'self', alarmId: a.id, fromSnooze: true });
    hideIsland();
    app.toast('스누즈를 끝내고 해제했어요', 'check');
    st.save(); app.refresh();
  };
  function simulateRing() {
    if (ringRec) return;
    setView('app');
    const up = st.upcoming();
    const a = up ? up.a : S().alarms[0];
    if (!a) { app.toast('켜진 알람이 없어요 · 먼저 알람을 추가하세요', 'info'); return; }
    resetOverlays(true);
    app.ring(a.id);
  }

  /* ───────────── 웹 ───────────── */
  function webGo(r) { ui.webRoute = r; renderWeb(); renderViewerControls(); updateNotes(); }
  app.webGo = webGo;
  function renderWeb() {
    const main = el.webRoot.querySelector('.w-main');
    const y = main ? main.scrollTop : 0;
    const keep = captureFocus(el.webRoot);
    el.webRoot.replaceChildren(LA.web.render(ui.webRoute));
    const m2 = el.webRoot.querySelector('.w-main');
    if (m2) m2.scrollTop = y;
    restoreFocus(el.webRoot, keep);
  }
  app.renderWeb = renderWeb;

  /* ───────────── 공통 ───────────── */
  function setView(v) {
    if (ui.view === v) return;
    ui.view = v;
    el.device.replaceChildren(v === 'app' ? el.phone : el.browser);
    el.device.dataset.view = v;
    if (v === 'web') renderWeb(); else app.refresh();
    updateNotes(); renderViewerControls(); fit();
  }
  app.setView = setView;
  function setTheme(t) {
    ui.theme = t;
    document.documentElement.dataset.theme = t;
    renderViewerControls();
  }
  function setReduce(v) { ui.reduce = v; M.setSimReduce(v); }
  function resetOverlays(keepIsland) {
    closeMenu();
    sheets.splice(0).forEach(r => r.el.remove());
    alerts.splice(0).forEach(a => a.back.remove());
    if (ringRec) { ringRec.el.remove(); ringRec = null; el.phone.classList.remove('ringing'); }
    depth = 0;
    el.stage.getAnimations().forEach(a => a.cancel());
    el.stage.style.transform = ''; el.stage.style.borderRadius = '';
    el.scrim.classList.remove('on');
    el.phone.classList.remove('depth');
    if (!keepIsland) hideIsland(true);
    syncInert();
  }
  function resetTo(kind, quiet) {
    st.reset(kind);
    ui.drafts = {}; ui.editMode = false; ui.filter = { today: 'all', history: 'all' };
    resetOverlays();
    TABS.forEach(initTab);
    TABS.forEach(t => { el.panes[t].hidden = t !== 'today'; });
    ui.tab = 'today';
    setView('app');
    updateTabbar(); renderViewerControls(); updateNotes(); tick();
    if (!quiet) app.toast(kind === 'first' ? '첫 실행 상태로 초기화했어요' : '데모 데이터로 초기화했어요', 'info');
  }
  let rafPending = false, soonTimer = null;
  app.refresh = () => {
    if (rafPending) return;
    rafPending = true;
    requestAnimationFrame(() => { rafPending = false; doRefresh(); });
  };
  app.refreshSoon = (ms = 280) => { clearTimeout(soonTimer); soonTimer = setTimeout(app.refresh, ms); };
  function doRefresh() {
    st.save();
    if (ui.view === 'app') {
      const stack = stacks[ui.tab], top = stack[stack.length - 1];
      if (top) fillPage(top.el, top.route, stack.length > 1);
      sheets.forEach(fillSheet);
      if (ringRec) fillRing();
      updateTabbar();
    } else renderWeb();
    updateNotes(); tick();
  }
  function tick() {
    const n = new Date();
    if (el.sbTime) el.sbTime.textContent = `${st.pad(n.getHours())}:${st.pad(n.getMinutes())}`;
    document.querySelectorAll('[data-tick]').forEach(node => {
      const until = +node.dataset.until;
      const kind = node.dataset.tick;
      if (kind === 'count') {
        const s = Math.max(0, Math.round((until - Date.now()) / 1000));
        node.textContent = `${Math.floor(s / 60)}:${st.pad(s % 60)}`;
      } else if (kind === 'until') node.textContent = st.until(new Date(until));
      else if (kind === 'auto') {
        const s = Math.max(0, Math.round((until - Date.now()) / 1000));
        node.textContent = `${Math.floor(s / 60)}분 ${st.pad(s % 60)}초 뒤 자동 종료(미응답)`;
      }
    });
    if (ui.testAt && Date.now() >= ui.testAt && !ringRec) { ui.testAt = null; app.ring('test', { test: true }); return; }
    if (!ringRec && S()) {
      for (const a of S().alarms) {
        if (a.snoozedUntil && a.snoozedUntil <= Date.now()) { a.snoozedUntil = null; hideIsland(true); app.ring(a.id); break; }
      }
      // 스누즈 중이면 상단 알약(라이브 액티비티식)을 유지
      if (!ringRec && !ui.ringEnding && el.island.hidden && ui.view === 'app') {
        const sn = S().alarms.find(a => a.snoozedUntil && a.snoozedUntil > Date.now());
        if (sn) showIsland({ kind: 'snooze', text: sn.name || '알람', until: sn.snoozedUntil });
      }
    }
    if (ringRec && !ringRec.test && Date.now() - ringRec.started > 600000) {
      addHistory({ type: 'timeout', alarm: ringRec.a.name });
      endRing({ kind: 'done', text: '10분 지나 자동 종료' });
    }
  }
  function fit() {
    const W = el.vstage.clientWidth - 32, H = el.vstage.clientHeight - 24;
    const dw = ui.view === 'app' ? 412 : 1200, dh = ui.view === 'app' ? PH : 780;
    const s = Math.min(1, W / (dw + 28), H / (dh + 28));
    ui.scale = s;
    el.device.style.width = dw + 'px';
    el.device.style.height = dh + 'px';
    el.device.style.transform = `scale(${s})`;
    el.deviceWrap.style.width = dw * s + 'px';
    el.deviceWrap.style.height = dh * s + 'px';
  }
  function applyHash() {
    const p = new URLSearchParams(location.hash.slice(1));
    if (p.get('reset')) resetTo(p.get('reset') === 'first' ? 'first' : 'demo', true);
    if (p.get('theme')) setTheme(p.get('theme') === 'dark' ? 'dark' : 'light');
    if (p.get('reduce') === '1') setReduce(true);
    if (p.has('offline')) ui.online = p.get('offline') !== '1';
    if (p.get('lock') === '1') ui.locked = true;
    if (p.get('h12') === '1') S().h12 = true;
    if (p.get('multi') === '1') ui.multi = true;
    const scr = p.get('screen');
    if (scr) jump(scr);
    renderViewerControls();
  }

  app.init = () => {
    st.load();
    M.applyCssSprings();
    buildViewer();
    buildPhone();
    el.device.append(el.phone);
    el.device.dataset.view = 'app';
    TABS.forEach(initTab);
    updateTabbar();
    bindEdgeSwipe(); bindSwipeRows(); bindKeys();
    renderViewerControls(); updateNotes();
    fit();
    window.addEventListener('resize', fit);
    if (window.ResizeObserver) new ResizeObserver(() => fit()).observe(el.vstage);
    window.addEventListener('hashchange', applyHash);
    applyHash();
    tick();
    setInterval(tick, 1000);
    app.ready = true;
  };
  app.goTab = goTab;
  app.isRinging = () => !!ringRec;
  app.ringRec = () => ringRec;
  app.closeMenu = closeMenu;

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', app.init);
  else app.init();
})(window.LA);
