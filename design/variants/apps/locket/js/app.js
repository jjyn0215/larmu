/* app.js — 뷰어·라우터·시트/메뉴/토스트·울림 시뮬레이션(가속 ×20)·위젯 반영·해시 */
'use strict';
(function () {
  const { h, icon } = LA;
  const U = LA.ui, M = LA.motion;
  const store = LA.store;
  const html = document.documentElement;
  Object.assign(U, { theme: 'dark', offline: false, lock: false, multi: false, filter: null, todayIndex: 0, grid: false, view: 'app', hfilter: null });

  const A = (LA.app = {});
  const TABS = ['today', 'together', 'history'];
  let stack = [{ screen: 'today', params: {} }];
  let dev, appLayer, screenEl, tabbar, ringHost, sheetHost, toastHost, menuHost, stage, notesEl, listEl, webHost, frameEl;
  const SCREENS = [
    { id: 'welcome', label: '첫 시작', group: '앱' },
    { id: 'today', label: '오늘', group: '앱' },
    { id: 'edit', label: '알람 편집', group: '앱', params: { id: 'a-study' } },
    { id: 'ring', label: '울림', group: '앱' },
    { id: 'moment', label: '해제 후 · 함께 순간', group: '앱', params: { id: 'a-study' } },
    { id: 'together', label: '함께', group: '앱' },
    { id: 'group', label: '그룹 상세', group: '앱', params: { id: 'g-study' } },
    { id: 'invite', label: '초대', group: '앱', params: { id: 'g-study' } },
    { id: 'join', label: '초대 미리보기 → 가입', group: '앱', params: { id: 'inv-run' } },
    { id: 'history', label: '기록', group: '앱' },
    { id: 'settings', label: '나 · 준비 상태', group: '앱' },
    { id: 'widgets', label: '홈 위젯 미리보기', group: '위젯(제안)' },
    { id: 'web', label: '웹 관리 · 그룹 일정', group: '웹' }
  ];

  /* ── 뷰어 ── */
  function buildViewer() {
    const root = document.getElementById('viewer');
    const tg = (key, label, ic, on) => {
      const b = h('button', { type: 'button', class: 'vw-tg', 'aria-pressed': on ? 'true' : 'false', 'data-tg': key }, icon(ic, 18), h('span', null, label));
      b.addEventListener('click', () => toggle(key));
      return b;
    };
    listEl = h('nav', { class: 'vw-list', 'aria-label': '시안 화면 목록' });
    let grp = '';
    SCREENS.forEach((s) => {
      if (s.group !== grp) { grp = s.group; listEl.append(h('p', { class: 'vw-list-h' }, grp)); }
      listEl.append(h('button', { type: 'button', class: 'vw-item', 'data-screen': s.id, onclick: () => jump(s.id) }, s.label));
    });
    dev = h('div', { class: 'device', 'data-theme-scope': '' },
      h('div', { class: 'statusbar', 'aria-hidden': 'true' }, h('span', { 'data-clock': '' }, LA.fmtDate(new Date())),
        h('span', { class: 'sb-icons' }, h('span', { class: 'sb-net' }), icon('globe', 13, 'sb-off'), h('span', { class: 'sb-bat' }))),
      appLayer = h('div', { class: 'app-layer' }, screenEl = h('main', { class: 'screen', id: 'screen' }), tabbar = h('nav', { class: 'tabbar', 'aria-label': '주요 탭' })),
      ringHost = h('div', { class: 'ring-host' }),
      sheetHost = h('div', { class: 'sheet-host' }),
      menuHost = h('div', { class: 'menu-host' }),
      toastHost = h('div', { class: 'toast-host', role: 'status', 'aria-live': 'polite' }));
    screenEl.addEventListener('scroll', () => dev.classList.toggle('is-scrolled', screenEl.scrollTop > 4), { passive: true });
    webHost = h('div', { class: 'web-host', hidden: true });
    frameEl = h('div', { class: 'vw-frame' }, h('div', { class: 'device-shell' }, dev), webHost);
    stage = h('div', { class: 'vw-stage' }, frameEl);
    notesEl = h('aside', { class: 'vw-notes', 'aria-label': '디자인 노트' });
    root.append(
      h('header', { class: 'vw-bar' },
        h('div', { class: 'vw-brand' }, LA.logo(26), h('span', null, 'Let’s alarm · Locket 패턴 시안 “Glow”')),
        h('div', { class: 'vw-tools', role: 'group', 'aria-label': '시안 상태' },
          tg('light', '라이트', 'sun', false), tg('reduce', '모션 줄이기', 'sparkle', false), tg('offline', '오프라인', 'offline', false),
          tg('lock', '잠금 화면', 'lock', false), tg('multi', '동시 울림', 'bell', false), tg('signed', '로그인', 'user', true)),
        h('div', { class: 'vw-actions' },
          h('button', { type: 'button', class: 'vw-btn vw-btn--accent', onclick: () => A.ringNow() }, icon('bell', 18), '울림 시뮬레이션'),
          h('button', { type: 'button', class: 'vw-btn', onclick: () => { store.reset(false); LA.motion.markSeen('x'); A.reset('today'); A.toast('데모 데이터로 되돌렸어요'); } }, icon('refresh', 18), '데모 데이터'),
          h('button', { type: 'button', class: 'vw-btn', onclick: () => { store.reset(true); A.reset('welcome'); } }, '첫 실행부터'))),
      h('div', { class: 'vw-main' }, listEl, stage, notesEl));
    if (/(^|&)bare=1/.test(location.hash.slice(1))) html.classList.add('is-bare');
    window.addEventListener('resize', fit);
  }
  function syncToggles() {
    const map = { light: U.theme === 'light', reduce: html.dataset.motion === 'reduce', offline: U.offline, lock: U.lock, multi: U.multi, signed: store.state.signedIn };
    LA.$$('.vw-tg').forEach((b) => b.setAttribute('aria-pressed', map[b.dataset.tg] ? 'true' : 'false'));
    LA.$$('.vw-item').forEach((b) => b.toggleAttribute('aria-current', b.dataset.screen === currentId()));
    LA.$$('.vw-item[aria-current]').forEach((b) => b.setAttribute('aria-current', 'page'));
    if (dev) dev.classList.toggle('is-offline', !!U.offline);
  }
  function toggle(key) {
    if (key === 'light') A.setTheme(U.theme === 'light' ? 'dark' : 'light');
    else if (key === 'reduce') { M.setMode(html.dataset.motion === 'reduce' ? 'full' : 'reduce'); }
    else if (key === 'offline') { U.offline = !U.offline; if (!U.offline) flushDeliver(); A.render('none'); A.toast(U.offline ? '오프라인 · 이 기기 알람은 그대로 울려요' : '다시 연결됐어요'); }
    else if (key === 'lock') { U.lock = !U.lock; repaintRing(); A.toast(U.lock ? '잠금 화면: 울림에 일반 이름 ‘알람’만' : '잠금 해제'); }
    else if (key === 'multi') { U.multi = !U.multi; repaintRing(); }
    else if (key === 'signed') { if (store.state.signedIn) store.signOut(); else store.signIn(); A.render('fade'); }
    syncToggles(); writeHash();
  }
  function fit() {
    if (html.classList.contains('is-bare')) { frameEl.style.removeProperty('--k'); return; }
    const web = U.view === 'web';
    const W = web ? 1280 : 412 + 24, H = web ? 800 : 915 + 24;
    const r = stage.getBoundingClientRect();
    const k = Math.min(1, (r.width - 32) / W, (r.height - 32) / H);
    frameEl.style.setProperty('--k', String(Math.max(0.3, k)));
  }

  /* ── 라우터 ── */
  const top = () => stack[stack.length - 1];
  function currentId() { return U.view === 'web' ? 'web' : (ringHost && ringHost.firstChild && !ringHost.firstChild.dataset.test ? 'ring' : top().screen); }
  A.current = () => top();
  A.go = function go(screen, params, opt = {}) {
    closeOverlays();
    stack.push({ screen, params: params || {} });
    paint(opt.kind || 'push', opt.share);
  };
  A.back = function back(opt = {}) {
    closeOverlays();
    if (stack.length > 1) stack.pop(); else stack = [{ screen: 'today', params: {} }];
    paint(opt.kind || 'pop', opt.share);
  };
  A.tab = function tab(name) {
    closeOverlays();
    const was = top().screen;
    stack = [{ screen: name, params: {} }];
    paint(TABS.includes(was) ? 'tab' : 'pop');
  };
  A.reset = function reset(screen, params) {
    closeOverlays();
    stack = TABS.includes(screen) || screen === 'welcome' ? [{ screen, params: params || {} }] : [{ screen: 'today', params: {} }, { screen, params: params || {} }];
    paint('fade');
  };
  A.replace = function replace(screen, params) { stack[stack.length - 1] = { screen, params: params || {} }; paint('push'); };
  A.render = function render(kind) { paint(kind || 'none'); };

  let booted = false;
  function paint(kind, share) {
    if (!booted && kind !== 'none') kind = 'boot';
    if (U.view === 'web') { LA.web.render(webHost); syncToggles(); writeHash(); notes(); return; }
    const run = () => {
      const keep = kind === 'none';
      const prevScroll = keep ? screenEl.scrollTop : 0;
      const fk = keep ? focusKey(document.activeElement) : null;
      const t = top();
      const fn = LA.screens[t.screen] || LA.screens.today;
      let res = fn(t.params || {});
      if (!res) { stack = [{ screen: 'today', params: {} }]; res = LA.screens.today(); }
      screenEl.replaceChildren(res.node);
      screenEl.dataset.screen = t.screen;
      dev.dataset.dark = res.dark ? '1' : '';
      if (res.dark) screenEl.dataset.theme = 'dark'; else delete screenEl.dataset.theme;
      buildTabbar(res.tab);
      screenEl.scrollTop = prevScroll;
      dev.classList.toggle('is-scrolled', screenEl.scrollTop > 4);
      if (keep) { if (fk) refocus(fk); }
      else {
        const f = screenEl.querySelector('[data-focus]');
        if (f && !html.classList.contains('is-bare')) f.focus({ preventScroll: true });
      }
      syncToggles(); writeHash(); notes();
    };
    if (kind === 'none' || kind === 'boot') { run(); return; }
    M.swap(kind, run, share);
  }
  function focusKey(el) {
    if (!el || !dev.contains(el) || el === document.body) return null;
    if (el.id) return '#' + CSS.escape(el.id);
    const l = el.getAttribute('aria-label');
    if (l) return '[aria-label="' + CSS.escape(l) + '"]';
    return null;
  }
  function refocus(sel) { try { const el = dev.querySelector(sel); if (el) el.focus({ preventScroll: true }); } catch (e) { /* 무시 */ } }

  function buildTabbar(active) {
    tabbar.replaceChildren();
    tabbar.hidden = !active;
    if (!active) return;
    const inv = store.state.signedIn && store.state.invites.length;
    [['today', '오늘', 'today'], ['together', '함께', 'together'], ['history', '기록', 'history']].forEach(([id, label, ic]) => {
      tabbar.append(h('button', { type: 'button', class: 'tab', 'aria-current': id === active ? 'page' : null, onclick: () => { if (id !== active) A.tab(id); else screenEl.scrollTo({ top: 0, behavior: M.reduced() ? 'auto' : 'smooth' }); } },
        h('span', { class: 'tab-ic', 'aria-hidden': 'true' }, icon(ic, 24), id === 'together' && inv ? h('span', { class: 'tab-dot' }) : null),
        h('span', { class: 'tab-label' }, label), id === 'together' && inv ? h('span', { class: 'sr-only' }, ' · 받은 초대 있음') : null));
    });
  }

  /* 페이저 스크롤 연동(가운데에서 멀수록 작고 흐리게) */
  A.pagerFx = function pagerFx(track) {
    if (M.reduced()) { LA.$$('.pg-item', track).forEach((it) => it.style.removeProperty('--ap')); return; }
    const mid = track.scrollLeft + track.clientWidth / 2;
    LA.$$('.pg-item', track).forEach((it) => {
      const c = it.offsetLeft + it.clientWidth / 2;
      it.style.setProperty('--ap', Math.min(1, Math.abs(c - mid) / it.clientWidth).toFixed(3));
    });
  };

  /* ── 시트 ── */
  let sheetClose = null;
  A.sheet = function sheet(builder, opt = {}) {
    if (sheetClose) sheetClose(true);
    const prev = document.activeElement;
    const scrim = h('div', { class: 'scrim' });
    const grab = h('div', { class: 'sheet-grab', 'aria-hidden': 'true' }, h('span', { class: 'sheet-handle' }));
    const body = h('div', { class: 'sheet-body' });
    const sh = h('div', { class: 'sheet', role: 'dialog', 'aria-modal': 'true', 'aria-label': opt.label || null }, grab, body);
    let closed = false;
    const close = (instant) => {
      if (closed) return; closed = true;
      sheetClose = null;
      const fin = () => { scrim.remove(); sh.remove(); sheetHost.classList.remove('is-open'); if (prev && prev.isConnected) prev.focus({ preventScroll: true }); };
      if (instant === true) fin(); else M.sheetOut(sh, scrim, dragY).then(fin);
    };
    LA.append(body, [builder(close)]);
    const t = body.querySelector('#sh-title');
    if (t) { sh.setAttribute('aria-labelledby', 'sh-title'); sh.removeAttribute('aria-label'); }
    scrim.addEventListener('click', () => close());
    sh.addEventListener('keydown', (e) => { if (e.key === 'Escape') { e.preventDefault(); close(); } else if (e.key === 'Tab') trap(e, sh); });
    sheetHost.append(scrim, sh);
    sheetHost.classList.add('is-open');
    sheetClose = close;
    M.sheetIn(sh, scrim);
    const f = sh.querySelector('button:not([disabled]), input, [tabindex="0"]'); if (f) f.focus({ preventScroll: true });
    // 끌어 닫기(손잡이·머리 영역)
    let dragY = 0, y0 = 0, t0 = 0, dragging = false;
    const k = () => (dev.getBoundingClientRect().height / dev.offsetHeight) || 1;
    grab.addEventListener('pointerdown', (e) => { dragging = true; y0 = e.clientY; t0 = performance.now(); dragY = 0; grab.setPointerCapture(e.pointerId); sh.getAnimations().forEach((a) => a.cancel()); });
    grab.addEventListener('pointermove', (e) => { if (!dragging) return; dragY = Math.max(0, (e.clientY - y0) / k()); sh.style.transform = 'translateY(' + dragY + 'px)'; });
    const up = () => {
      if (!dragging) return; dragging = false;
      const v = dragY / Math.max(1, performance.now() - t0);
      sh.style.transform = '';
      if (dragY > 96 || v > 0.5) close(); else { M.sheetBack(sh, dragY); dragY = 0; }
    };
    grab.addEventListener('pointerup', up); grab.addEventListener('pointercancel', up);
    return close;
  };
  function trap(e, root) {
    const f = LA.$$('button:not([disabled]), input:not([disabled]), [tabindex="0"], a[href]', root).filter((x) => x.offsetParent !== null);
    if (!f.length) return;
    const first = f[0], last = f[f.length - 1];
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  }

  /* ── 팝오버 메뉴(가운데 알약 드롭다운) ── */
  let menuClose = null;
  A.menu = function menu(anchor, items) {
    if (menuClose) { menuClose(); return; }
    const dr = dev.getBoundingClientRect(), ar = anchor.getBoundingClientRect();
    const k = dr.height / dev.offsetHeight || 1;
    const m = h('div', { class: 'menu', role: 'menu', vars: { '--mx': ((ar.left + ar.width / 2 - dr.left) / k) + 'px', '--my': ((ar.bottom - dr.top) / k + 8) + 'px' } },
      items.map((it) => h('button', { type: 'button', role: 'menuitemradio', class: 'menu-item', 'aria-checked': it.checked ? 'true' : 'false', onclick: () => { close(); it.onclick(); } },
        it.lead || null, h('span', { class: 'menu-label' }, it.label), it.checked ? icon('check', 18, 'menu-check') : icon('right', 18, 'menu-chev'))));
    const scrim = h('div', { class: 'menu-scrim' });
    const close = () => { menuClose = null; anchor.setAttribute('aria-expanded', 'false'); scrim.remove(); m.remove(); anchor.focus({ preventScroll: true }); };
    scrim.addEventListener('click', close);
    m.addEventListener('keydown', (e) => {
      const its = LA.$$('.menu-item', m); const i = its.indexOf(document.activeElement);
      if (e.key === 'Escape') { e.preventDefault(); close(); }
      else if (e.key === 'ArrowDown') { e.preventDefault(); its[(i + 1) % its.length].focus(); }
      else if (e.key === 'ArrowUp') { e.preventDefault(); its[(i - 1 + its.length) % its.length].focus(); }
      else if (e.key === 'Tab') e.preventDefault();
    });
    menuHost.append(scrim, m);
    anchor.setAttribute('aria-expanded', 'true');
    menuClose = close;
    if (!M.reduced()) M.anim(m, [{ opacity: 0, transform: 'translateX(-50%) scale(.92) translateY(-8px)' }, { opacity: 1, transform: 'translateX(-50%)' }], { spring: 'pop' });
    (m.querySelector('[aria-checked=true]') || m.querySelector('.menu-item')).focus({ preventScroll: true });
  };
  function closeOverlays() { if (menuClose) menuClose(); if (sheetClose) sheetClose(true); }

  /* ── 토스트 ── */
  let toastT = null;
  A.toast = function toast(text) {
    clearTimeout(toastT);
    toastHost.replaceChildren();
    const t = h('div', { class: 'toast' }, h('span', null, text));
    toastHost.append(t);
    if (!M.reduced()) M.anim(t, [{ opacity: 0, transform: 'translateY(20px) scale(.96)' }, { opacity: 1, transform: 'none' }], { spring: 'pop' });
    toastT = setTimeout(() => { const a = M.anim(t, [{ opacity: 1 }, { opacity: 0 }], { duration: 200, fill: 'forwards' }); M.done(a).then(() => t.remove()); }, 2800);
  };

  A.setTheme = function setTheme(v) { U.theme = v; html.dataset.theme = v; syncToggles(); writeHash(); if (U.view === 'web') LA.web.render(webHost); else A.render('none'); };
  A.setView = function setView(v) {
    U.view = v;
    dev.parentNode.hidden = v === 'web';
    webHost.hidden = v !== 'web';
    frameEl.classList.toggle('is-web', v === 'web');
    fit();
    paint('fade');
    if (v === 'app') A.render('fade');
  };
  A.startAccount = (after) => LA.sheets.account(after);
  A.copyLink = function copyLink() {
    const done = () => A.toast('초대 링크를 복사했어요(모사)');
    try { if (navigator.clipboard && window.isSecureContext) navigator.clipboard.writeText('https://letsalarm.app/i/demo').then(done, done); else done(); } catch (e) { done(); }
  };
  A.exportJSON = function exportJSON() {
    const s = store.state;
    const mine = {
      exportedAt: new Date().toISOString(), scope: s.signedIn ? '내 계정·이 기기 데이터(다른 멤버 데이터 제외)' : '이 기기 로컬 데이터',
      alarms: s.alarms.map((a) => ({ id: a.id, kind: a.kind, group: a.groupId || null, time: LA.fmt(a.h, a.m), days: a.days, name: a.name, myParticipation: a.kind === 'group' ? a.joined : a.enabled, dismissScope: a.dismissScope || 'self', snoozeScope: a.snoozeScope || 'self', allowRemoteDismiss: !!a.allowDismiss, allowRemoteSnooze: !!a.allowSnooze, snoozeMinutes: a.snoozeMin })),
      groupSettings: s.groups.map((g) => ({ group: g.name, shareResponse: !!g.share })),
      myHistory: s.history.map((e) => ({ at: new Date(e.at).toISOString(), alarm: e.name, result: e.result, scope: e.scope || null, snoozes: e.snoozes || 0, source: e.source })),
      widget: s.widget
    };
    const blob = new Blob([JSON.stringify(mine, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = h('a', { href: url, download: 'letsalarm-my-data.json' });
    document.body.append(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 2000);
    A.toast('내 데이터를 JSON으로 내보냈어요');
  };

  /* ── 울림 시뮬레이션 ── */
  const timers = new Set();
  const later = (ms, fn) => { const t = setTimeout(() => { timers.delete(t); fn(); }, ms); timers.add(t); return t; };
  function pickRingAlarm(id) {
    if (id && store.alarm(id)) return id;
    if (top().screen === 'today' && !U.grid) { const l = store.ordered(U.filter); const a = l[U.todayIndex]; if (a) return a.id; }
    if (top().screen === 'group' && U.gAlarm) return U.gAlarm;
    const n = store.next(); if (n) return n.id;
    return store.state.alarms[0] && store.state.alarms[0].id;
  }
  A.ringNow = function ringNow(id) {
    if (U.view === 'web') A.setView('app');
    const aid = pickRingAlarm(id);
    if (!aid) { A.toast('울릴 알람이 없어요'); return; }
    closeOverlays();
    store.startRing(aid);
    showRing(true);
    const a = store.alarm(aid);
    if (a.kind === 'group') {
      // 공개 멤버의 ‘최근 실행 보고’(울리는 중)만 반영. 비공개 멤버는 데이터가 오지 않는다.
      later(700, () => { if (store.state.ring && store.state.ring.alarmId === aid) store.pubResponse(aid, 'junho', 'ringing'); });
    }
  };
  function showRing(enter) {
    ringHost.replaceChildren();
    const layer = LA.screens.ring();
    if (!layer) return;
    ringHost.append(layer);
    appLayer.inert = true; tabbar.inert = true;
    if (enter) M.ringIn(layer);
    const f = layer.querySelector('.ring-dismiss'); if (f) f.focus({ preventScroll: true });
    layer.addEventListener('keydown', (e) => { if (e.key === 'Tab') trap(e, layer); });
    syncToggles(); writeHash(); notes();
  }
  function repaintRing() { if (store.state.ring && store.state.ring.phase === 'ringing' && ringHost.firstChild) showRing(false); }
  function hideRing() { ringHost.replaceChildren(); appLayer.inert = false; tabbar.inert = false; }

  A.doDismiss = function doDismiss(scope, btn, all) {
    const r = store.state.ring; if (!r) return;
    const aid = r.alarmId;
    M.flash(dev, btn);
    const card = ringHost.querySelector('.vf--ring');
    const a = store.dismiss(scope);
    if (all) A.toast('내 현재 알람을 모두 해제했어요(이 기기만)');
    stack = [{ screen: 'today', params: {} }, { screen: 'moment', params: { id: aid, scope } }];
    const ringLayer = ringHost.firstChild;
    const go = () => { hideRing(); paint('none'); };
    if (M.hasVT && !M.reduced() && card) {
      // 울림 카드 → 순간 카드 공유 요소(셔터로 ‘찍은’ 카드가 결과 카드가 됨)
      // 플래시가 정점에 오른 뒤(150ms) 전환 시작 → 이전 스냅샷에 빛이 담겨 결과 화면으로 녹아듦
      if (ringLayer) ringLayer.style.viewTransitionName = 'la-ring';
      setTimeout(() => M.swap('moment', go, [{ from: card, name: 'vf-hero', to: '.device .moment-card' }]), 150);
    } else {
      M.ringOut(ringLayer).then(() => { go(); if (!M.reduced()) M.anim(screenEl, [{ opacity: 0, transform: 'scale(.98)' }, { opacity: 1, transform: 'none' }], { spring: 'nav' }); });
    }
    if (a && a.kind === 'group') simulateAfter(a, scope);
  };
  function simulateAfter(a, scope) {
    // 공개 멤버만 시뮬레이션: 민지는 직접 해제, 준호는 (그룹 전달이면) 그룹 명령 적용 / 아니면 스누즈
    later(900, () => store.pubResponse(a.id, 'minji', 'dismiss'));
    if (scope === 'group') {
      if (!U.offline) later(1800, () => deliverDone(a.id));
    } else later(2000, () => store.pubResponse(a.id, 'junho', 'snooze'));
  }
  function deliverDone(aid) {
    const o = store.state.occ[aid]; if (!o) return;
    store.patch((s) => { s.occ[aid].deliver = 'done'; }, 'deliver');
    // 준호(공개·해제 수신 허용 가정, 울리는 중)에게만 적용. 비공개 멤버 결과는 오지 않음.
    store.pubResponse(aid, 'junho', 'group');
    later(4000, () => { if (store.state.occ[aid] && store.state.occ[aid].deliver === 'done') store.patch((s) => { delete s.occ[aid].deliver; }, 'deliver'); });
  }
  function flushDeliver() {
    Object.entries(store.state.occ).forEach(([aid, o]) => { if (o.deliver === 'waiting') { store.patch((s) => { s.occ[aid].deliver = 'pending'; }, 'deliver'); later(1400, () => deliverDone(aid)); } });
  }
  A.doSnooze = function doSnooze(scope) {
    const r = store.state.ring; if (!r) return;
    const a = store.snooze(scope);
    if (!a) return;
    const layer = ringHost.firstChild;
    M.ringOut(layer).then(() => { hideRing(); stack = [{ screen: 'today', params: {} }]; U.focusAlarm = a.id; U.grid = false; paint('none'); });
    A.toast('스누즈 ' + a.snoozeMin + '분 · ' + (scope === 'group' ? '그룹 전체(허용한 멤버)' : '내 기기만') + ' · 남은 ' + (3 - store.state.ring.snoozes) + '회');
    if (a.kind === 'group' && scope !== 'group') later(1600, () => store.pubResponse(a.id, 'minji', 'snooze'));
  };
  A.snoozeSheet = function snoozeSheet() {
    const r = store.state.ring; if (!r) return;
    const a = store.alarm(r.alarmId);
    A.sheet((close) => [
      h('span', { class: 'sh-medal', 'aria-hidden': 'true' }, icon('zz', 30)),
      h('h2', { class: 'sh-title', id: 'sh-title' }, '스누즈 중 · ' + a.name),
      h('p', { class: 'sh-sub' }, h('span', { 'data-snooze-left': '' }, LA.mmss((r.snoozeUntil - Date.now()) * LA.DEMO.SPEED)), ' 뒤 다시 울려요 · 남은 스누즈 ' + (3 - r.snoozes) + '회'),
      h('div', { class: 'sh-actions' },
        LA.c.btn('지금 다시 울리기(시연)', () => { close(); A.ringNow(a.id); }, { kind: 'primary', cls: 'btn--block' }),
        LA.c.btn('스누즈 끝내고 해제(이 기기만)', () => { close(); store.startRing(a.id); A.doDismiss('self', null); }, { kind: 'ghost', cls: 'btn--block' }))
    ], { label: '스누즈' });
  };
  A.testRing = function testRing() {
    A.toast('5초 뒤 시험 울림이 울려요(시연)');
    later(5000, () => {
      ringHost.replaceChildren();
      const layer = h('div', { class: 'ring ring--test', 'data-sky': 'dawn', 'data-theme': 'dark', 'data-test': '1', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'tr-t' },
        h('div', { class: 'ring-bg', 'aria-hidden': 'true' }, h('span', { class: 'ring-glow' })),
        h('div', { class: 'ring-test-body' },
          h('span', { class: 'chip-glass', 'data-rise': '' }, icon('sound', 16), '1분 시험 울림'),
          h('p', { class: 'ring-test-title', id: 'tr-t', 'data-rise': '' }, '지금 소리와 진동이 나야 해요'),
          h('button', { type: 'button', class: 'ring-dismiss', 'data-rise': '', 'aria-label': '시험 울림 끄기', onclick: (e) => { M.flash(dev, e.currentTarget); M.ringOut(layer).then(() => { hideRing(); LA.sheets.heard(); }); } },
            h('span', { class: 'ring-dismiss-core', 'aria-hidden': 'true' }, '끄기'))));
      ringHost.append(layer);
      appLayer.inert = true; tabbar.inert = true;
      M.ringIn(layer);
      layer.querySelector('.ring-dismiss').focus({ preventScroll: true });
    });
  };
  A.launchFrom = function launchFrom(widgetEl) {
    const r = widgetEl.getBoundingClientRect();
    const t = LA.widgets.target();
    stack = [{ screen: 'today', params: {} }];
    U.filter = null; U.grid = false; if (t) U.focusAlarm = t.id;
    paint('none');
    M.launch(appLayer, { getBoundingClientRect: () => r });
  };
  A.refreshWidgets = function refreshWidgets() {
    if (top().screen !== 'widgets') return;
    const host = screenEl.querySelector('.hs-grid');
    if (!host) return;
    const open = (e) => A.launchFrom(e.currentTarget);
    const m = host.querySelector('.hs-cell--m'), s = host.querySelector('.hs-cell--s');
    m.replaceChildren(LA.widgets.medium({ onOpen: open }));
    s.replaceChildren(LA.widgets.small({ onOpen: open }));
    M.widgetUpdate(host);
  };

  /* 상태가 바뀌면(공개 응답 도착 등) 지금 화면을 제자리에서 다시 그림 */
  store.on((what) => {
    if (U.view === 'web') { LA.web.render(webHost); return; }
    if (what === 'pub' || what === 'deliver') {
      const s = top().screen;
      if (s === 'widgets') { A.refreshWidgets(); return; }
      if (['moment', 'today', 'group', 'together'].includes(s) && !sheetClose) A.render('none');
      if (store.state.ring && store.state.ring.phase === 'ringing') repaintRingSoft();
    }
  });
  function repaintRingSoft() { /* 울림 화면은 다른 멤버 상태를 보여 주지 않으므로 다시 그릴 것이 없다 */ }

  /* 1초 4번: 남은 시간 표시·자동 종료·스누즈 재울림·시계 */
  setInterval(() => {
    const r = store.state.ring;
    const now = Date.now();
    LA.$$('[data-clock]').forEach((el) => { el.textContent = LA.fmtDate(new Date()); });
    if (!r) return;
    if (r.phase === 'ringing') {
      LA.$$('[data-auto-left]').forEach((el) => { el.textContent = LA.mmss((r.endsAt - now) * LA.DEMO.SPEED); });
      if (now >= r.endsAt) {
        const layer = ringHost.firstChild;
        const a = store.timeout();
        M.ringOut(layer).then(() => { hideRing(); stack = [{ screen: 'today', params: {} }]; if (a) U.focusAlarm = a.id; paint('none'); });
        A.toast('10분 동안 응답이 없어 자동 종료했어요(미응답)');
      }
    } else if (r.phase === 'snoozed') {
      LA.$$('[data-snooze-left]').forEach((el) => { el.textContent = LA.mmss((r.snoozeUntil - now) * LA.DEMO.SPEED); });
      if (now >= r.snoozeUntil) { if (sheetClose) sheetClose(true); A.ringNow(r.alarmId); }
    }
  }, 250);

  /* ── 라디오 그룹 방향키 ── */
  document.addEventListener('keydown', (e) => {
    const t = e.target;
    if (!t || t.getAttribute('role') !== 'radio') return;
    const g = t.closest('[role=radiogroup]'); if (!g) return;
    const keys = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 };
    if (!(e.key in keys)) return;
    e.preventDefault();
    const rs = LA.$$('[role=radio]', g); const i = rs.indexOf(t);
    const n = rs[(i + keys[e.key] + rs.length) % rs.length];
    n.focus(); n.click();
  });

  /* ── 노트(오른쪽 패널) ── */
  function notes() {
    const id = currentId();
    const n = (LA.NOTES && LA.NOTES[id]) || null;
    notesEl.replaceChildren();
    if (!n) return;
    notesEl.append(h('h2', { class: 'vw-notes-title' }, n.title));
    if (n.lead) notesEl.append(h('p', { class: 'vw-notes-lead' }, n.lead));
    if (n.patterns) notesEl.append(h('h3', null, '빌린 패턴'), h('ul', null, n.patterns.map((p) => h('li', null, p[0], ' ', p.slice(1).map((u, i) => [i ? ' · ' : '', h('a', { href: u, target: '_blank', rel: 'noopener noreferrer' }, 'Mobbin ' + (i + 1))])))));
    if (n.policy) notesEl.append(h('h3', null, '정책'), h('ul', null, n.policy.map((p) => h('li', null, p))));
  }

  /* ── 해시 ── */
  function writeHash() {
    if (!dev) return;
    const t = top();
    const p = new URLSearchParams();
    p.set('screen', currentId());
    if (t.params && t.params.id) p.set('id', t.params.id);
    if (U.theme === 'light') p.set('theme', 'light');
    if (html.dataset.motion === 'reduce' && M.mode() === 'reduce') p.set('motion', 'reduce');
    if (U.offline) p.set('offline', '1');
    if (U.lock) p.set('lock', '1');
    if (U.multi) p.set('multi', '1');
    if (html.classList.contains('is-bare')) p.set('bare', '1');
    const s = '#' + p.toString();
    if (location.hash !== s) history.replaceState(null, '', s);
  }
  function jump(id, params) {
    const s = SCREENS.find((x) => x.id === id);
    if (id === 'web') { closeOverlays(); hideRing(); A.setView('web'); return; }
    if (U.view === 'web') { U.view = 'app'; dev.parentNode.hidden = false; webHost.hidden = true; frameEl.classList.remove('is-web'); fit(); }
    if (id === 'ring') { A.reset('today'); A.ringNow(params && params.id); return; }
    hideRing();
    if (store.state.ring && store.state.ring.phase === 'ringing') store.state.ring = null;
    const pr = Object.assign({}, s && s.params, params || {});
    if (id === 'moment' && !store.state.occ[pr.id]) { store.startRing(pr.id); store.dismiss('self'); }
    if (id === 'edit') U.draft = null;
    A.reset(id, pr);
  }
  A.jump = jump;
  function readHash() {
    const p = new URLSearchParams(location.hash.slice(1));
    const demo = p.get('demo');
    if (demo === 'reset') store.reset(false); else if (demo === 'first') store.reset(true);
    if (p.get('theme') === 'light') { U.theme = 'light'; html.dataset.theme = 'light'; } else html.dataset.theme = 'dark';
    if (p.get('motion') === 'reduce') M.setMode('reduce');
    U.offline = p.get('offline') === '1'; U.lock = p.get('lock') === '1'; U.multi = p.get('multi') === '1';
    const screen = p.get('screen') || (store.state.onboarded ? 'today' : 'welcome');
    const id = p.get('id');
    if (p.get('phase') === 'snoozed') { store.startRing(id || 'a-study'); store.snooze('self'); }
    jump(SCREENS.find((s) => s.id === screen) ? screen : 'today', id ? { id } : null);
  }

  /* ── 시작 ── */
  buildViewer();
  readHash();
  booted = true;
  window.addEventListener('hashchange', () => readHash());
  fit();
  requestAnimationFrame(fit);
})();
