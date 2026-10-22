/* 셸: 뷰어(상단 바·화면 목록·패턴 노트) · 앱 내비 스택 · 웹 라우팅 · 오버레이(시트·대화상자·메뉴·토스트) ·
   울림 화면 · 동작(act). 상태 변화는 해당 화면을 다시 그리고(scroll 유지), 이동할 때만 모션을 쓴다. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h, icon, pageIcon, tag, avatar, callout, btn, iconBtn, clear } = LA.dom;
  const S = LA.store, M = () => LA.mobile, MO = LA.motion;
  const $ = (sel, root) => (root || document).querySelector(sel);

  const app = LA.app = {
    view: { mode: 'app', theme: 'light', offline: false, lock: false, reduce: false, multi: false },
    nav: { tab: 'today', stack: [], first: false },
    web: { page: 'schedule', groupId: null, view: 'table', filter: 'all', sort: 'time', peek: null, calOff: false },
    collapsed: {}, todayView: 'all', histView: 'list', histFilter: 'all', histDay: null, webHistView: 'table',
    draft: null, joinPick: null, ring: null, pendingInvite: null
  };

  /* ════════ 오버레이 ════════ */
  const overlays = [];
  const FOCUSABLE = 'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea, [tabindex]:not([tabindex="-1"])';
  function host() { return app.view.mode === 'web' ? $('.browser .wlayer') : $('.phone .layer'); }
  function focusFirst(root) { const f = root.querySelector('[autofocus]') || root.querySelector(FOCUSABLE); if (f) f.focus({ preventScroll: true }); }
  function pushOverlay(o) { overlays.push(o); }
  function dropOverlay(o) { const i = overlays.indexOf(o); if (i >= 0) overlays.splice(i, 1); }
  function restore(prev) { if (prev && document.contains(prev) && !prev.disabled) prev.focus({ preventScroll: true }); }

  function sheet(build, opts = {}) {
    const hst = host(); if (!hst) return () => {};
    const prev = document.activeElement;
    const panel = h('div', { class: 'sheet' + (opts.tall ? ' sheet-tall' : ''), role: 'dialog', 'aria-modal': 'true', 'aria-label': opts.label || '시트' });
    const scrim = h('div.scrim', { onclick: () => close() });
    const wrap = h('div.ov.ov-sheet', scrim, panel);
    let closed = false;
    const o = { panel, close: () => close() };
    function draw() { clear(panel); panel.append(h('div.grab', { 'aria-hidden': 'true' }), ...[].concat(build(close, rebuild)).filter(Boolean)); }
    function rebuild() {
      const y = panel.scrollTop; draw(); panel.scrollTop = y;
      if (!panel.contains(document.activeElement)) focusFirst(panel);
    }
    function close() {
      if (closed) return; closed = true; dropOverlay(o);
      MO.sheetOut(panel, scrim).then(() => wrap.remove());
      restore(prev);
    }
    draw(); hst.append(wrap); pushOverlay(o);
    MO.sheetIn(panel, scrim); focusFirst(panel);
    return close;
  }
  function dialog(build, opts = {}) {
    const hst = host(); if (!hst) return () => {};
    const prev = document.activeElement;
    const box = h('div', { class: 'dlg' + (opts.system ? ' dlg-system' : ''), role: opts.role || 'dialog', 'aria-modal': 'true', 'aria-label': opts.label || '대화상자' });
    const scrim = h('div.scrim', { onclick: () => { if (!opts.noScrimClose) close(); } });
    const wrap = h('div.ov.ov-dlg', scrim, box);
    let closed = false;
    const o = { panel: box, close: () => close() };
    function close() {
      if (closed) return; closed = true; dropOverlay(o);
      wrap.remove(); restore(prev);
    }
    box.append(...[].concat(build(close)).filter(Boolean));
    hst.append(wrap); pushOverlay(o);
    MO.dialogIn(box, scrim); focusFirst(box);
    return close;
  }
  function actionSheet(title, items) {
    sheet(close => [
      h('div.sheet-h', h('span'), h('h2.sheet-title', title), iconBtn('close', '닫기', close)),
      h('div.menu-list', items.map(it => h('button', { type: 'button', class: 'mi' + (it.danger ? ' mi-danger' : ''), onclick: () => { close(); it.onSelect(); } },
        it.icon ? icon(it.icon) : null, h('span', it.label))))
    ], { label: title });
  }
  /** 팝오버 메뉴 — 단추 기준 위치, 화살표 키 이동, Esc/바깥 클릭 닫힘 */
  function menu(anchor, items, opts = {}) {
    const hst = host(); if (!hst || !anchor) return;
    const prev = document.activeElement;
    const pop = h('div', { class: 'menu' + (opts.wide ? ' menu-wide' : ''), role: opts.build ? 'dialog' : 'menu', 'aria-label': opts.label || '메뉴' });
    const catcher = h('div.menu-catch', { onclick: () => close() });
    const wrap = h('div.ov.ov-menu', catcher, pop);
    let closed = false;
    const o = { panel: pop, close: () => close(), menu: true };
    function close() { if (closed) return; closed = true; dropOverlay(o); MO.menuOut(pop).then(() => wrap.remove()); restore(prev); }
    if (opts.build) pop.append(...[].concat(opts.build(close)).filter(Boolean));
    else {
      for (const it of items) {
        if (it.divider) { pop.append(h('div.menu-div', { role: 'separator' })); continue; }
        if (it.header) { pop.append(h('div.menu-h', { role: 'presentation' }, it.header)); continue; }
        if (it.note) { pop.append(h('p.menu-note', it.note)); continue; }
        const radio = it.checked != null;
        pop.append(h('button', {
          type: 'button', class: 'mi' + (it.danger ? ' mi-danger' : '') + (it.desc ? ' mi-2' : ''), role: radio ? 'menuitemradio' : 'menuitem',
          'aria-checked': radio ? (it.checked ? 'true' : 'false') : null, disabled: it.disabled || null,
          onclick: () => { close(); it.onSelect && it.onSelect(); }
        }, it.icon ? h('span.mi-ic', icon(it.icon)) : null,
          h('span.mi-txt', h('span', it.label), it.desc ? h('span.mi-d', it.desc) : null),
          radio ? h('span.mi-chk', it.checked ? icon('check') : null) : null));
      }
    }
    hst.append(wrap); pushOverlay(o);
    /* 위치 계산(호스트 기준) */
    const hr = hst.getBoundingClientRect(), ar = anchor.getBoundingClientRect();
    const pw = pop.offsetWidth, ph = pop.offsetHeight;
    let left = opts.align === 'right' ? ar.right - hr.left - pw : ar.left - hr.left;
    left = Math.max(8, Math.min(left, hr.width - pw - 8));
    let top = ar.bottom - hr.top + 4;
    const above = top + ph > hr.height - 8 && ar.top - hr.top - ph - 4 > 8;
    if (above) top = ar.top - hr.top - ph - 4;
    top = Math.max(8, Math.min(top, hr.height - ph - 8));
    Object.assign(pop.style, { left: left + 'px', top: top + 'px' });
    MO.menuIn(pop, above);
    const first = pop.querySelector('[aria-checked="true"]') || pop.querySelector(FOCUSABLE);
    if (first) first.focus({ preventScroll: true });
    pop.addEventListener('keydown', e => {
      if (opts.build || (e.key !== 'ArrowDown' && e.key !== 'ArrowUp')) return;
      e.preventDefault();
      const list = [...pop.querySelectorAll('.mi:not([disabled])')];
      const i = list.indexOf(document.activeElement);
      const n = list[(i + (e.key === 'ArrowDown' ? 1 : -1) + list.length) % list.length];
      if (n) n.focus();
    });
  }
  let toastTimer = null;
  function toast(text, opts = {}) {
    const zone = app.view.mode === 'web' ? $('.browser .toasts') : $('.phone .toasts');
    if (!zone) return;
    clear(zone);
    const t = h('div.toast', opts.icon ? icon(opts.icon) : null, h('span.toast-t', text),
      opts.action ? h('button', { type: 'button', class: 'toast-a', onclick: () => { opts.action.fn(); hide(); } }, icon('history'), opts.action.label) : null);
    zone.append(t);
    MO.toastIn(t);
    clearTimeout(toastTimer);
    const hide = () => { MO.toastOut(t).then(() => t.remove()); };
    toastTimer = setTimeout(hide, opts.action ? 5200 : 3400);
  }
  function closeTop() { const o = overlays[overlays.length - 1]; if (o) o.close(); }
  function closeAll() {
    for (let guard = 0; overlays.length && guard < 20; guard++) {
      const o = overlays[overlays.length - 1];
      o.close();
      if (overlays[overlays.length - 1] === o) overlays.pop();
    }
  }
  LA.ui = { sheet, dialog, actionSheet, menu, toast, closeTop, closeAll };

  document.addEventListener('keydown', e => {
    const top = overlays[overlays.length - 1];
    if (!top) return;
    if (e.key === 'Escape') { if (!top.ring) { e.preventDefault(); top.close(); } return; }
    if (e.key === 'Tab') {
      const f = [...top.panel.querySelectorAll(FOCUSABLE)].filter(x => x.offsetParent !== null);
      if (!f.length) return;
      const i = f.indexOf(document.activeElement);
      if (e.shiftKey && (i <= 0)) { e.preventDefault(); f[f.length - 1].focus(); }
      else if (!e.shiftKey && (i === f.length - 1 || i < 0)) { e.preventDefault(); f[0].focus(); }
    }
  });

  /* ════════ 앱 내비게이션 ════════ */
  const showFirst = () => app.nav.first || S.s.onboarded === false;
  function current() {
    const st = app.nav.stack;
    if (st.length) return st[st.length - 1];
    return { s: showFirst() ? 'first' : app.nav.tab, p: {} };
  }
  function renderPhone(dir) {
    const page = $('.phone .app-page');
    if (!page) return;
    const cur = current();
    const isRoot = !app.nav.stack.length;
    const oldScroll = page.querySelector('.app-scroll');
    const y = oldScroll ? oldScroll.scrollTop : 0;
    const fn = { first: M().first, today: M().today, together: M().together, history: M().history, edit: M().edit, group: M().group, invite: M().invite, join: M().join, settings: M().settings }[cur.s] || M().today;
    const content = fn(cur.p || {});
    const scroll = h('div', { class: 'app-scroll' + (isRoot && cur.s !== 'first' ? ' has-bars' : '') }, content);
    clear(page);
    if (isRoot && cur.s !== 'first') page.append(M().topNav(app.nav.tab));
    page.append(scroll);
    if (isRoot && cur.s !== 'first') page.append(M().bottomBar());
    if (dir) {
      scroll.scrollTop = 0;
      if (dir !== 'tab') MO.pageIn(content, dir === 'back');
      const t = content.querySelector('.ph-title, .nb-title');
      if (t && document.activeElement && (document.activeElement === document.body || $('.phone').contains(document.activeElement) || dir)) {
        if (!t.hasAttribute('tabindex')) t.setAttribute('tabindex', '-1');
        t.focus({ preventScroll: true });
      }
    } else scroll.scrollTop = y;
    renderNotes();
    syncList();
  }
  LA.nav = {
    go(s, p) { if (s === 'edit') app.draft = null; app.nav.stack.push({ s, p: p || {} }); renderPhone('fwd'); },
    back() { app.draft = null; if (app.nav.stack.length) app.nav.stack.pop(); renderPhone('back'); },
    tab(t) { app.nav.tab = t; app.nav.stack = []; app.nav.first = false; renderPhone('tab'); },
    replace(s, p) { app.nav.stack.pop(); app.nav.stack.push({ s, p: p || {} }); renderPhone('fwd'); },
    reset(tab, then) { app.nav.tab = tab; app.nav.stack = then ? [then] : []; app.nav.first = false; renderPhone('fwd'); },
    refresh() { if (app.view.mode === 'app') renderPhone(null); else LA.webNav.refresh(); }
  };

  /* ════════ 웹 라우팅 ════════ */
  function renderWeb(focusTitle) {
    const root = $('.browser .bwin');
    if (!root) return;
    const sc = root.querySelector('.wscroll');
    const y = sc ? sc.scrollTop : 0;
    const peekSc = root.querySelector('.peek-body');
    const py = peekSc ? peekSc.scrollTop : 0;
    const active = document.activeElement && root.contains(document.activeElement) ? keyOf(document.activeElement) : null;
    clear(root);
    root.append(LA.web.render());
    const sc2 = root.querySelector('.wscroll');
    if (sc2) sc2.scrollTop = focusTitle ? 0 : y;
    const p2 = root.querySelector('.peek-body'); if (p2) p2.scrollTop = py;
    if (focusTitle) { const t = root.querySelector('.wph-title'); if (t) t.focus({ preventScroll: true }); }
    else if (active) { const el = root.querySelector(active); if (el) el.focus({ preventScroll: true }); }
    renderNotes();
    syncList();
  }
  function keyOf(el) {
    const lab = el.getAttribute('aria-label');
    if (lab) return `[aria-label="${CSS.escape(lab)}"]`;
    return null;
  }
  LA.webNav = {
    go(page, extra) {
      app.web.page = page; app.web.peek = null;
      if (extra && extra.groupId) app.web.groupId = extra.groupId;
      renderWeb(true);
    },
    refresh() { renderWeb(false); }
  };

  app.setMode = mode => {
    if (app.view.mode === mode) return;
    closeAll();
    app.view.mode = mode;
    buildStage();
  };
  app.rerenderAll = () => { if (app.view.mode === 'app') renderPhone(null); else renderWeb(false); };

  /* ════════ 울림 화면 ════════ */
  let ringTimer = null;
  function startRing(id, opts = {}) {
    if (app.view.mode !== 'app') { app.setMode('app'); }
    closeAll();
    let a = id === 'test' ? testAlarm() : S.alarmById(id);
    if (!a) return;
    const ids = [a.id];
    if (app.view.multi && id !== 'test') {
      const other = S.s.alarms.find(x => x.id !== a.id && S.isActive(x));
      if (other) ids.push(other.id);
    }
    app.ring = { id: a.id, ids, test: id === 'test', start: Date.now() };
    renderRing();
  }
  function testAlarm() { return { id: 'test', kind: 'personal', name: '시험 울림', icon: { glyph: 'bell', color: 'gray' }, hour: new Date().getHours(), min: new Date().getMinutes(), snoozeMin: 5, snoozeUsed: 0, dismissScope: 'self', snoozeScope: 'self', days: [] }; }
  function ringAlarm() { return app.ring && (app.ring.test ? testAlarm() : S.alarmById(app.ring.id)); }
  function renderRing() {
    const layer = $('.phone .ring-layer');
    if (!layer) return;
    clear(layer);
    clearInterval(ringTimer);
    const a = ringAlarm();
    if (!a) { layer.hidden = true; return; }
    layer.hidden = false;
    const lock = app.view.lock, off = app.view.offline;
    const g = a.kind === 'group' ? S.group(a.groupId) : null;
    const now = new Date();
    const used = a.snoozeUsed || 0, left = 3 - used;
    const dScope = a.kind === 'group' ? a.dismissScope : 'self';
    const sScope = a.kind === 'group' ? a.snoozeScope : 'self';
    const auto = h('span.ring-auto', '');
    const tick = () => {
      const remain = Math.max(0, 600 - Math.floor((Date.now() - app.ring.start) / 1000));
      auto.textContent = `${Math.floor(remain / 60)}:${S.pad(remain % 60)} 뒤 자동 종료(미응답)`;
      if (remain === 0) { clearInterval(ringTimer); finishRing('timeout'); }
    };
    const title = lock ? '알람' : (a.name || '알람');
    const others = app.ring.ids.length > 1;
    const box = h('div', { class: 'ring', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-title', 'aria-describedby': 'ring-time' },
      h('div.ring-top', h('span.ring-k', icon('bell'), lock ? '알람' : (g ? g.name : app.ring.test ? '시험 울림' : '개인 알람')), auto),
      h('div.ring-head',
        lock ? null : h('div.ring-icon', pageIcon(a.icon, 'l')),
        h('h1', { id: 'ring-title', class: 'ring-title', tabindex: '-1' }, title),
        h('div', { id: 'ring-time', class: 'ring-time' }, M().timeEl(now.getHours(), now.getMinutes(), 'xl')),
        h('p.ring-date', S.fmtDate(now))),
      lock ? h('p.ring-lock', icon('lock'), '잠금을 풀면 그룹 이름과 범위가 보여요.') : h('div.ring-props',
        h('div.rp', h('span.rp-k', '해제하면'), h('span.rp-v', S.SCOPE[dScope])),
        app.ring.test ? null : h('div.rp', h('span.rp-k', '스누즈하면'), h('span.rp-v', S.SCOPE[sScope])),
        app.ring.test ? null : h('div.rp', h('span.rp-k', '남은 스누즈'), h('span.rp-v', h('span.dots', { 'aria-hidden': 'true' }, [0, 1, 2].map(i => h('span', { class: 'sdot' + (i < left ? ' on' : '') }))), `${left}회`))),
      !lock && (off || dScope === 'group' || sScope === 'group') ? h('div.ring-note', icon(off ? 'wifiOff' : 'info'),
        h('span', off ? '오프라인이에요. 해제·스누즈는 이 기기에 바로 적용돼요. 그룹 전달은 연결된 뒤 시도하고 ‘원격 미확인’으로 표시해요.'
          : '그룹 전체는 받기로 한 멤버에게만 전달돼요. 전달·즉시 반영은 보장되지 않아요.')) : null,
      h('div.ring-actions',
        h('button', { type: 'button', class: 'rbtn rbtn-dismiss', onclick: () => finishRing('dismiss') }, h('span.rbtn-l', '해제'), h('span.rbtn-s', lock ? '' : S.SCOPE[dScope] + '에 적용')),
        app.ring.test ? null : h('button', { type: 'button', class: 'rbtn rbtn-snooze', disabled: left <= 0 || null, onclick: () => finishRing('snooze') },
          h('span.rbtn-l', left > 0 ? `스누즈 ${a.snoozeMin}분` : '스누즈를 모두 썼어요'), h('span.rbtn-s', left > 0 && !lock ? S.SCOPE[sScope] + '에 적용' : '')),
        h('button', { type: 'button', class: 'rlink', onclick: () => finishRing('device') }, '이 기기만 해제'),
        others ? h('button', { type: 'button', class: 'rlink', onclick: () => finishRing('all') }, `내 현재 알람 모두 해제(이 기기만) · ${app.ring.ids.length}개`) : null),
      h('p.ring-foot', '해제는 기상 증명이 아니에요.'));
    layer.append(box);
    const o = { panel: box, close: () => closeRing(), ring: true };
    pushOverlay(o);
    app.ring.overlay = o;
    tick(); ringTimer = setInterval(tick, 1000);
    const t = box.querySelector('.rbtn-dismiss'); if (t) t.focus({ preventScroll: true });
    if (!MO.reduced()) box.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 200, easing: 'linear' });
    renderNotes(); syncList();
  }
  function closeRing() {
    clearInterval(ringTimer);
    const layer = $('.phone .ring-layer');
    if (app.ring && app.ring.overlay) dropOverlay(app.ring.overlay);
    app.ring = null;
    if (layer) { clear(layer); layer.hidden = true; }
  }
  function meName(g) { const m = g && g.members.find(x => x.me); return m ? m.name : '나'; }
  function nowHM() { const d = new Date(); return S.fmtTime(d.getHours(), d.getMinutes()); }
  function finishRing(kind) {
    const r = app.ring; if (!r) return;
    const a = ringAlarm();
    const s = S.s;
    const test = r.test;
    if (kind === 'snooze' && !test) {
      a.snoozeUsed = (a.snoozeUsed || 0) + 1;
      a.snoozedUntil = Date.now() + a.snoozeMin * 60000;
      s.history.push({ id: S.uid('h'), ts: Date.now(), type: 'snooze', alarm: a.name, glyph: a.icon.glyph, n: a.snoozeUsed, source: 'this', scope: a.kind === 'group' ? a.snoozeScope : 'self' });
      markMe(a, { t: 'snooze', n: a.snoozeUsed, at: nowHM() });
      const at = new Date(a.snoozedUntil);
      closeRing(); S.save(); LA.nav.refresh();
      toast(`스누즈 · ${S.fmtTime(at.getHours(), at.getMinutes())}에 다시 울려요` + (a.kind === 'group' && a.snoozeScope === 'group' ? ' · 지금 울리는 동의 멤버에게만 전달' : ''), { icon: 'snooze' });
      if (a.kind === 'group' && a.snoozeScope === 'group') groupFanout(a, 'snooze');
      return;
    }
    if (kind === 'timeout') {
      if (!test) s.history.push({ id: S.uid('h'), ts: Date.now(), type: 'timeout', alarm: a.name, glyph: a.icon.glyph, source: 'this' });
      closeRing(); S.save(); LA.nav.refresh(); toast('10분이 지나 자동으로 멈췄어요(미응답)', { icon: 'pending' }); return;
    }
    const ids = kind === 'all' ? r.ids : [r.id];
    for (const id of ids) {
      const x = id === 'test' ? a : S.alarmById(id);
      if (!x) continue;
      const scope = kind === 'dismiss' ? (x.kind === 'group' ? x.dismissScope : 'self') : 'device';
      if (!test) {
        s.history.push({ id: S.uid('h'), ts: Date.now(), type: 'dismiss', alarm: x.name, glyph: x.icon.glyph, source: 'this', scope });
        x.snoozeUsed = 0; x.snoozedUntil = null;
        markMe(x, { t: 'dismiss', at: nowHM() });
        if (scope === 'group') groupFanout(x, 'dismiss');
      }
    }
    closeRing(); S.save(); LA.nav.refresh();
    if (test) {
      dialog(close => [
        h('h2.dlg-title', '실제로 들렸나요?'),
        h('p.dlg-body', '예약이 성공해도 소리가 안 날 수 있어요. 직접 들은 결과만 기록해요.'),
        h('div.dlg-actions',
          btn('네, 들렸어요', () => { close(); s.history.push({ id: S.uid('h'), ts: Date.now(), type: 'test', alarm: '시험 울림', glyph: 'bell', heard: true, source: 'this' }); S.save(); LA.nav.refresh(); toast('시험 울림 성공을 기록했어요', { icon: 'check' }); }, 'btn-primary btn-block'),
          btn('아니요, 안 들렸어요', () => { close(); s.history.push({ id: S.uid('h'), ts: Date.now(), type: 'test', alarm: '시험 울림', glyph: 'bell', heard: false, source: 'this' }); S.save(); LA.nav.go('settings'); toast('준비 상태에서 음량·방해 금지를 확인해 보세요', { icon: 'alert' }); }, 'btn-secondary btn-block'))
      ], { label: '시험 울림 확인', role: 'alertdialog', noScrimClose: true });
      return;
    }
    if (kind === 'all') toast(`${ids.length}개 알람을 이 기기에서만 해제했어요`, { icon: 'check' });
    else if (kind === 'device') toast('이 기기에서만 해제했어요 · 다른 기기·그룹엔 전달 안 함', { icon: 'check' });
    else if (a.kind !== 'group' || a.dismissScope === 'self') toast('해제했어요 · 내 기기만', { icon: 'check' });
  }
  function markMe(a, status) {
    if (a.kind !== 'group') return;
    const g = S.group(a.groupId); if (!g) return;
    const me = g.members.find(m => m.me);
    if (me) me.status = status;
    g.current = { alarmId: a.id, updated: nowHM() };
  }
  function groupFanout(a, kind) {
    const g = S.group(a.groupId); if (!g) return;
    if (app.view.offline) {
      a.remotePending = true; S.save(); LA.nav.refresh();
      toast('오프라인 · 그룹 전달은 연결되면 시도해요 (원격 미확인)', { icon: 'wifiOff' });
      return;
    }
    const targets = g.members.filter(m => !m.me && m.consent);
    targets.forEach(m => { m.status = { t: 'pending' }; });
    a.remotePending = true;
    S.save(); LA.nav.refresh();
    if (kind === 'dismiss') toast('그룹 전체(동의한 멤버)에 전달 중…', { icon: 'send' });
    setTimeout(() => {
      targets.forEach(m => { m.status = { t: 'applied', by: meName(g), at: nowHM() }; });
      a.remotePending = false;
      g.current = { alarmId: a.id, updated: nowHM() };
      S.save(); LA.nav.refresh();
      toast(`전달됨 · 받기로 한 멤버 ${targets.length}명에게 적용(공개한 멤버만 표시)`, { icon: 'check' });
    }, 1800);
  }

  /* ════════ 동작 ════════ */
  const act = LA.act = {
    toggleAlarm(id, v) {
      const a = S.alarmById(id); if (!a) return;
      if (a.kind === 'personal') { a.enabled = v; if (app.view.offline) a.sync = 'pending'; }
      else a.join = v;
      if (!v) { a.snoozedUntil = null; }
      if (app.view.mode === 'web' && v) { a.applied = 'saving'; setTimeout(() => { a.applied = 'all'; S.save(); LA.nav.refresh(); morphApply(a.id); }, 2200); }
      S.save(); LA.nav.refresh();
      const n = v && S.nextRing(a);
      if (a.kind === 'group') toast(v ? '참여를 켰어요 · 이 기기에 예약했어요' : '참여를 껐어요 · 내 기기 예약만 취소돼요', { icon: v ? 'bell' : 'bellOff' });
      else toast(v ? `켰어요 · 다음 울림 ${n ? S.relDay(n) + ' ' + S.fmtTime(n.getHours(), n.getMinutes()) : '없음'}` : '껐어요 · 예약을 취소했어요', { icon: v ? 'bell' : 'bellOff' });
    },
    saveAlarm(d, isNew) {
      const s = S.s;
      const fields = ['name', 'hour', 'min', 'days', 'zone', 'sound', 'vibrate', 'snoozeMin', 'icon'];
      let a;
      if (isNew) {
        a = S.alarm({ kind: d.kind, groupId: d.groupId, join: false, rev: 1, applied: d.kind === 'group' ? 'pending' : 'all' });
        fields.forEach(f => { a[f] = JSON.parse(JSON.stringify(d[f])); });
        a.enabled = true;
        a.sync = app.view.offline ? 'pending' : (s.account ? 'synced' : 'local');
        s.alarms.push(a);
      } else {
        a = S.alarmById(d._for);
        if (!a) return;
        const changed = fields.some(f => JSON.stringify(a[f]) !== JSON.stringify(d[f]));
        fields.forEach(f => { a[f] = JSON.parse(JSON.stringify(d[f])); });
        if (changed && app.view.offline && a.kind === 'personal') a.sync = 'pending';
        if (changed && a.kind === 'group') {
          a.rev++; a.applied = 'pending';
          const g = S.group(a.groupId);
          if (g) g.log.unshift({ who: meName(g), when: '방금', text: [`‘${a.name || '이름 없는 알람'}’ 일정을 바꿨어요.`], rev: a.rev, applied: false });
          setTimeout(() => { a.applied = 'all'; if (g && g.log[0] && g.log[0].rev === a.rev) g.log[0].applied = true; S.save(); LA.nav.refresh(); }, 2400);
        }
      }
      if (a.kind === 'group' && isNew) {
        const g = S.group(a.groupId);
        if (g) g.log.unshift({ who: meName(g), when: '방금', text: [`‘${a.name || '이름 없는 알람'}’을 만들었어요. 참여는 멤버가 각자 켜요.`], rev: 1, applied: false });
      }
      const firstTime = !s.firstSaved;
      s.firstSaved = true; s.onboarded = true; app.nav.first = false;
      app.draft = null;
      S.save();
      if (app.nav.stack.length) app.nav.stack.pop();
      renderPhone('back');
      const n = S.isActive(a) && S.nextRing(a);
      toast(a.kind === 'group' && isNew ? '저장했어요 · 내 참여는 꺼진 채 시작해요' : `저장했어요 · 다음 울림 ${n ? S.relDay(n) + ' ' + S.fmtTime(n.getHours(), n.getMinutes()) : '없음'}`, { icon: 'check' });
      if (firstTime) setTimeout(readinessSheet, 300);
    },
    deleteAlarm(id) {
      const s = S.s;
      const i = s.alarms.findIndex(a => a.id === id); if (i < 0) return;
      const [gone] = s.alarms.splice(i, 1);
      S.save();
      if (app.nav.stack.length) { app.nav.stack.pop(); renderPhone('back'); } else LA.nav.refresh();
      toast('알람을 삭제했어요', { icon: 'trash', action: { label: '실행 취소', fn: () => { s.alarms.splice(i, 0, gone); S.save(); LA.nav.refresh(); } } });
    },
    setScope(id, kind, v) {
      const a = S.alarmById(id); if (!a) return;
      if (kind === 'dismiss') a.dismissScope = v; else a.snoozeScope = v;
      S.save(); LA.nav.refresh();
      toast(`${kind === 'dismiss' ? '해제' : '스누즈'} 범위: ${S.SCOPE[v]}`, { icon: 'check' });
    },
    setConsent(id, kind, on) {
      const a = S.alarmById(id); if (!a) return;
      const key = kind === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze';
      const verb = kind === 'dismiss' ? '해제' : '스누즈';
      if (!on) {
        a[key] = false;
        const scopeKey = kind === 'dismiss' ? 'dismissScope' : 'snoozeScope';
        const back = a[scopeKey] === 'group';
        a[scopeKey] = 'self';
        S.save(); LA.nav.refresh();
        toast(`${verb} 받기를 껐어요 · 이 기기에서 바로 막혔어요${back ? ' · 범위도 내 기기만으로' : ''}`, { icon: 'shield' });
        return;
      }
      LA.nav.refresh();
      dialog(close => {
        const ok = btn('허용하기', () => { close(); a[key] = true; S.save(); LA.nav.refresh(); toast(`다른 멤버의 ${verb}를 받아요 · 언제든 끌 수 있어요`, { icon: 'shield' }); }, 'btn-primary btn-block');
        ok.disabled = true;
        return [
          h('h2.dlg-title', `다른 멤버가 내 알람을 ${verb}하도록 허용할까요?`),
          h('ul.bul',
            h('li', `‘그룹 전체’로 ${verb}한 멤버가 있으면 내 기기의 이 알람도 ${verb}돼요.`),
            kind === 'snooze' ? h('li', '지금 울리는 중일 때만, 회차당 최대 2회 적용돼요. 내가 직접 쓸 1회는 남겨 둬요.') : null,
            h('li', '언제든 끌 수 있어요. 끄면 이 기기에서 바로 막히고, 오프라인 기기에는 연결된 뒤 반영돼요.')),
          callout('alert', [h('strong', '늦잠 위험'), h('span.co-sub', `내가 일어나지 않았어도 소리가 ${kind === 'dismiss' ? '꺼질' : '잠시 멈출'} 수 있어요. 해제는 기상 증명이 아니에요.`)], 'warn'),
          h('label.check', h('input', { type: 'checkbox', onchange: e => { ok.disabled = !e.target.checked; } }), h('span', '위험을 이해했어요')),
          h('div.dlg-actions', ok, btn('취소', close, 'btn-secondary btn-block'))
        ];
      }, { label: `원격 ${verb} 허용`, role: 'alertdialog' });
    },
    setShare(gid, v, confirmed) {
      const g = S.group(gid); if (!g) return;
      const me = g.members.find(m => m.me);
      const apply = () => { me.share = v; g.share = v; S.save(); LA.nav.refresh(); toast(v ? '응답을 공개해요 · 이 그룹 멤버에게만' : '비공개로 바꿨어요 · 과거 응답도 그룹에서 숨겨요', { icon: v ? 'eye' : 'eyeOff' }); };
      if (!v || confirmed) { apply(); return; }
      LA.nav.refresh();
      dialog(close => [
        h('h2.dlg-title', `‘${g.name}’에 내 응답을 공개할까요?`),
        h('p.dlg-body', '내 해제·스누즈와 그룹 명령 적용이 이 그룹 멤버에게 보여요. 원격 해제·스누즈 허용과는 별개예요.'),
        h('ul.bul', h('li', '정확한 수면 상태나 순위는 보이지 않아요.'), h('li', '끄면 과거 응답도 그룹 화면에서 숨겨요.')),
        h('div.dlg-actions', btn('공개하기', () => { close(); apply(); }, 'btn-primary btn-block'), btn('취소', close, 'btn-secondary btn-block'))
      ], { label: '응답 공개' });
    },
    setLink(gid, patch) { const g = S.group(gid); if (!g) return; Object.assign(g.link, patch); S.save(); LA.nav.refresh(); },
    setRole(gid, mid, role) {
      const g = S.group(gid); const m = g && g.members.find(x => x.id === mid); if (!m) return;
      m.role = role; S.save(); LA.nav.refresh();
      toast(`${m.name}님의 역할을 ${S.ROLE[role]}(으)로 바꿨어요`, { icon: 'key' });
    },
    createGroup(name, web) {
      const g = { id: S.uid('g'), name, icon: { glyph: 'users', color: 'lilac' }, cover: 'lilac', role: 'owner', share: false, created: '오늘', link: { on: true, expires: '3일' },
        members: [{ id: 'me', name: '나', role: 'owner', me: true, share: false, joined: 0 }], current: null, log: [{ who: '나', when: '방금', text: ['그룹을 만들었어요.'] }] };
      S.s.groups.push(g); S.save();
      if (web) LA.webNav.go('group', { groupId: g.id });
      else LA.nav.go('group', { id: g.id });
      toast('그룹을 만들었어요 · 초대 링크로 멤버를 불러요', { icon: 'users' });
    },
    leaveGroup(gid) {
      const s = S.s;
      s.groups = s.groups.filter(g => g.id !== gid);
      s.alarms = s.alarms.filter(a => a.groupId !== gid);
      S.save();
      LA.nav.reset('together');
      toast('그룹에서 나왔어요 · 이 기기의 그룹 예약을 취소했어요', { icon: 'logout' });
    },
    startLogin() {
      dialog(close => [
        h('div.dlg-ic', icon('shield')),
        h('h2.dlg-title.center', '만 16세 이상인가요?'),
        h('p.dlg-body.center', '계정과 그룹은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 묻지 않아요.'),
        h('div.dlg-actions',
          btn('네, 만 16세 이상이에요', () => { close(); googleMock(); }, 'btn-primary btn-block'),
          btn('아니요', () => { close(); app.pendingInvite = null; toast('알람은 로그인 없이 이 기기에서 계속 쓸 수 있어요', { icon: 'info' }); }, 'btn-secondary btn-block'))
      ], { label: '연령 확인' });
    },
    logout() {
      dialog(close => [
        h('h2.dlg-title', '로그아웃할까요?'),
        h('p.dlg-body', '이 기기에서 계정·그룹 알람 예약을 바로 지워요. 계정에 옮기지 않은 로컬 알람은 남아요.'),
        h('div.dlg-actions', btn('로그아웃', () => {
          close();
          const s = S.s;
          s._stash = { groups: s.groups, alarms: s.alarms.filter(a => a.sync !== 'local') };
          s.alarms = s.alarms.filter(a => a.sync === 'local');
          s.groups = []; s.account = null;
          S.save();
          if (app.view.mode === 'web') LA.webNav.refresh(); else LA.nav.reset('today');
          toast('로그아웃했어요 · 계정 예약을 이 기기에서 지웠어요', { icon: 'logout' });
        }, 'btn-danger btn-block'), btn('취소', close, 'btn-secondary btn-block'))
      ], { label: '로그아웃 확인', role: 'alertdialog' });
    },
    acceptInvite(invId, display) {
      const s = S.s;
      if (!s.account) { app.pendingInvite = { id: invId, display }; act.startLogin(); return; }
      const inv = s.invites.find(i => i.id === invId); if (!inv) return;
      const names = [inv.inviter, '가온', '보라', '시우', '다인'];
      const g = { id: S.uid('g'), name: inv.group, icon: inv.icon, cover: inv.cover, role: 'member', share: false, created: '오늘',
        link: { on: true, expires: '3일' },
        members: [{ id: 'me', name: (display || '나').trim() || '나', role: 'member', me: true, share: false, joined: 0 }]
          .concat(names.slice(0, inv.members - 1).map((n, i) => ({ id: 'x' + i, name: n, role: i === 0 ? 'owner' : 'member', share: i % 2 === 0, joined: 1, status: null }))),
        current: null, log: [{ who: inv.inviter, when: '방금', text: [{ m: (display || '나') }, '님이 가입했어요.'] }] };
      s.groups.push(g);
      inv.alarms.forEach(x => s.alarms.push(S.alarm({ kind: 'group', groupId: g.id, name: x.name, hour: x.hour, min: x.min, days: x.days.slice(), icon: x.icon, join: false, rev: 3 })));
      s.invites = s.invites.filter(i => i.id !== invId);
      s.onboarded = true; app.nav.first = false;
      S.save();
      app.joinPick = {};
      LA.nav.replace('join', { groupId: g.id });
      toast(`‘${g.name}’에 가입했어요 · 알람은 모두 꺼져 있어요`, { icon: 'users' });
    },
    finishJoin(gid) {
      const picked = app.joinPick || {};
      let n = 0;
      S.s.alarms.filter(a => a.groupId === gid).forEach(a => { if (picked[a.id]) { a.join = true; n++; } });
      const g = S.group(gid); const me = g && g.members.find(m => m.me); if (me) me.joined = n;
      app.joinPick = null; S.save();
      LA.nav.reset('together', { s: 'group', p: { id: gid } });
      toast(n ? `${n}개 알람에 참여해요 · 이 기기에 예약했어요` : '아무 알람도 켜지 않았어요 · 언제든 켤 수 있어요', { icon: 'bell' });
    },
    testRing() {
      toast('3초 뒤 시험 울림이 울려요(실제 앱은 1분 뒤)', { icon: 'bell' });
      setTimeout(() => startRing('test'), 3000);
    },
    startRing,
    fixReady(k) {
      if (k === 'notif') { systemNotifDialog(); return; }
      S.s.readiness[k] = true; S.save(); LA.nav.refresh();
      toast('시스템 설정으로 이동했다가 돌아온 상태(시안) · 다시 확인했어요', { icon: 'check' });
    },
    webSave() {
      const pk = app.web.peek; if (!pk) return;
      const d = pk.draft, s = S.s;
      const fields = ['name', 'hour', 'min', 'days', 'zone', 'icon'];
      let a;
      if (pk.isNew) {
        a = S.alarm({ kind: d.kind, groupId: d.groupId, join: false, rev: 1, sync: 'synced' });
        fields.forEach(f => { a[f] = JSON.parse(JSON.stringify(d[f])); });
        s.alarms.push(a);
      } else {
        a = S.alarmById(pk.id); if (!a) return;
        fields.forEach(f => { a[f] = JSON.parse(JSON.stringify(d[f])); });
        a.rev++;
        if (a.kind === 'group') { const g = S.group(a.groupId); if (g) g.log.unshift({ who: meName(g), when: '방금', text: [`웹에서 ‘${a.name}’ 일정을 바꿨어요.`], rev: a.rev, applied: false }); }
      }
      a.applied = 'saving';
      app.web.peek = null;
      S.save(); LA.webNav.refresh();
      toast('저장했어요 · Android 기기 적용 대기', { icon: 'sync' });
      setTimeout(() => {
        a.applied = 'all';
        S.s.devices.forEach(dv => { if (dv.type !== 'web') dv.rev = Math.max(dv.rev, a.rev); });
        if (a.kind === 'group') { const g = S.group(a.groupId); if (g && g.log[0] && g.log[0].rev === a.rev) g.log[0].applied = true; }
        S.save(); LA.nav.refresh(); morphApply(a.id);
        toast(S.isActive(a) ? 'Android 기기 2대에 적용됐어요' : '저장됐어요 · 켜져 있지 않아 예약은 없어요', { icon: 'check' });
      }, 2400);
    },
    webDelete(id) {
      const s = S.s; const i = s.alarms.findIndex(a => a.id === id); if (i < 0) return;
      const [gone] = s.alarms.splice(i, 1);
      app.web.peek = null; S.save(); LA.webNav.refresh();
      toast('일정을 삭제했어요', { icon: 'trash', action: { label: '실행 취소', fn: () => { s.alarms.splice(i, 0, gone); S.save(); LA.webNav.refresh(); } } });
    },
    webLogin() { act.startLogin(); }
  };
  function morphApply(id) {
    const el = document.querySelector(`tr[data-id="${id}"] .td-apply .tag`) || document.querySelector('.peek-status');
    MO.tagMorph(el);
  }
  function googleMock() {
    dialog(close => [
      h('h2.dlg-title', '계정 선택'),
      h('p.dlg-body', '실제 앱은 Android Credential Manager의 Google 계정 선택기를 써요(시안 모사).'),
      h('button', { type: 'button', class: 'acct-pick', onclick: () => { close(); login(); } }, avatar('나'), h('span', h('strong', '나'), h('span.acct-d', 'Google 계정(시안)'))),
      h('div.dlg-actions', btn('취소', close, 'btn-secondary btn-block'))
    ], { label: 'Google 계정 선택' });
  }
  function login() {
    const s = S.s;
    s.account = { name: '나' };
    s.onboarded = true; app.nav.first = false;
    if (s._stash) {
      const keep = s.alarms;
      s.groups = s._stash.groups; s.alarms = s._stash.alarms.concat(keep); delete s._stash;
    }
    S.save();
    const local = s.alarms.filter(a => a.sync === 'local');
    const after = () => {
      if (app.pendingInvite) { const p = app.pendingInvite; app.pendingInvite = null; act.acceptInvite(p.id, p.display || '나'); return; }
      if (app.view.mode === 'web') LA.webNav.go('schedule'); else LA.nav.reset('together');
    };
    toast('로그인했어요', { icon: 'check' });
    if (local.length && app.view.mode === 'app') migrateSheet(local, after); else after();
  }
  function migrateSheet(local, after) {
    const pick = {}; local.forEach(a => { pick[a.id] = true; });
    sheet((close, rebuild) => [
      h('div.sheet-h', h('span'), h('h2.sheet-title', '이 기기 알람 옮기기'), h('span')),
      h('p.muted.pad-x', '옮긴 알람은 내 계정의 다른 기기에도 동기화돼요. 옮기지 않으면 이 기기에만 남아요.'),
      h('div', { class: 'todos pad-x', role: 'group', 'aria-label': '옮길 알람' }, local.map(a => h('button', {
        type: 'button', role: 'checkbox', class: 'todo todo-btn' + (pick[a.id] ? ' done' : ''), 'aria-checked': pick[a.id] ? 'true' : 'false',
        onclick: () => { pick[a.id] = !pick[a.id]; rebuild(); }
      }, h('span', { class: 'todo-box', 'aria-hidden': 'true' }, pick[a.id] ? icon('check') : null),
        h('span.todo-txt', h('span.todo-t', S.fmtTime(a.hour, a.min) + ' ' + (a.name || '이름 없는 알람')), h('span.todo-d', S.daysLabel(a.days)))))),
      h('div.stack.pad-x', btn('옮기기', () => {
        local.forEach(a => { if (pick[a.id]) a.sync = 'synced'; });
        S.save(); close(); after();
        toast(`${local.filter(a => pick[a.id]).length}개를 계정으로 옮겼어요`, { icon: 'sync' });
      }, 'btn-primary btn-block'))
    ], { label: '로컬 알람 이전' });
  }
  function readinessSheet() {
    if (app.view.mode !== 'app') return;
    sheet((close, rebuild) => {
      const s = S.s;
      return [
        h('div.sheet-h', h('span'), h('h2.sheet-title', '울림 준비 상태'), iconBtn('close', '닫기', close)),
        h('p.muted.pad-x', '첫 알람을 저장했어요. 이 기기에서 제때 울리는지 확인해요. 거부해도 알람 편집은 계속할 수 있어요.'),
        h('div.props.pad-x', LA.READY.map(([k, ic, l, why]) => h('div.prop.prop-ready', h('span.prop-k', icon(ic), h('span', l)),
          h('span.prop-v', s.readiness[k] ? tag('정상', 'sage', 'check') : tag('확인 필요', 'sand', 'alert'), h('span.prop-why', why)),
          s.readiness[k] ? null : btn('해결', () => { if (k === 'notif') systemNotifDialog(rebuild); else { s.readiness[k] = true; S.save(); rebuild(); LA.nav.refresh(); } }, 'btn-small')))),
        h('div.stack.pad-x', btn('1분 시험 울림', () => { close(); act.testRing(); }, 'btn-primary btn-block', 'bell'), btn('나중에', close, 'btn-ghost btn-block'))
      ];
    }, { label: '울림 준비 상태', tall: true });
  }
  function systemNotifDialog(after) {
    dialog(close => [
      h('div.sys-ic', icon('bell')),
      h('p.sys-t', 'Let’s alarm에서 알림을 보내도록 허용하시겠습니까?'),
      h('div.sys-actions',
        h('button', { type: 'button', class: 'sys-b', onclick: () => { close(); S.s.readiness.notif = true; S.save(); LA.nav.refresh(); after && after(); toast('알림을 허용했어요', { icon: 'check' }); } }, '허용'),
        h('button', { type: 'button', class: 'sys-b', onclick: () => { close(); toast('알림이 꺼져 있으면 울림 화면이 안 뜰 수 있어요', { icon: 'alert' }); } }, '허용 안함'))
    ], { label: 'Android 시스템 권한 대화상자(모사)', system: true, noScrimClose: true });
  }

  /* ════════ 뷰어 ════════ */
  const L = (label, url) => [label, url];
  const MB = id => 'https://mobbin.com/screens/' + id;
  const NOTES = {
    first: { t: '첫 시작', prd: 'PRD 4절 첫 시작 · FR-001/026', p: [
      ['‘Welcome to Notion’ 문서 + 체크 블록 → 환영 문서와 할 일 목록으로 첫 단계를 안내', [L('Notion 웹 환영 페이지', MB('44650693-5283-421a-b978-d4cf1a8de987'))]],
      ['커버 + 큰 페이지 아이콘 + 제목', [L('웹 커버·아이콘', MB('47f4f9f7-a92a-4d5c-872b-e07655765f96')), L('iOS 페이지', MB('96e2efe2-c304-4a6c-91cd-ba59175dbaf2'))]],
      ['로그인 없는 ‘바로 알람 만들기’가 주 버튼, 계정(16+)은 두 번째', []]] },
    today: { t: '오늘', prd: 'PRD 4절 오늘 · FR-001/002/015', p: [
      ['위쪽 알약 탭(활성 탭만 칠함) + 아바타 = 계정', [L('iOS 홈', MB('d6f67603-7bc9-47d0-ba17-6740a5d3964d')), L('다크', MB('d4cb108c-790e-4e1c-88ce-b727e817adb4'))]],
      ['아래 떠 있는 바: 알약(빠른 동작·제안) + 원형 새로 만들기', [L('iOS 홈 하단', MB('56bedefe-9bc9-4103-a9cb-b1433206ffa1'))]],
      ['다음 울림 = 속성 행이 있는 콜아웃, 알람 = 목록 보기 데이터베이스 + 보기 탭 + 토글 묶음', [L('모바일 인라인 DB', MB('50c18234-0645-48b1-a580-e2ebf95efa26')), L('정렬 팝오버', MB('fe199502-0dd2-44d7-8000-901596adb1fd'))]],
      ['오프라인 = 회색 한 줄 상태(마지막 동기화 시각)', [L('Working offline', MB('a335360d-a12e-4032-8d58-c465a9fc181a'))]],
      ['상태는 색 태그(꺼짐·동기화 대기·스누즈 중·원격 미확인·다른 시간대)', [L('보드 카드 태그', MB('22e09ab9-e9e1-4568-8b58-a8f583d2241e'))]]] },
    edit: { t: '알람 편집', prd: 'PRD 4절 알람 편집 · 3.1 행동별 범위·수신 동의', p: [
      ['알람 = 문서: 아이콘 + 제목(이름) + 속성 행(반복·시간대·종류·소리·스누즈·다음 울림·적용 기기)', [L('iOS 속성 행', MB('16ddd22c-d559-4bd7-ab48-9557843441f9')), L('속성 시트', MB('7f2dbda0-d1e7-4086-8ef8-fe998e0f6174'))]],
      ['값 선택 = ‘Change access’ 시트(제목+설명, 체크, 고를 수 없는 이유)', [L('Change access', MB('f38ef962-54e7-4987-8aab-14d083028b18')), L('만료·제거', MB('5f81b365-9ff7-4d05-9ba5-512534bac006'))]],
      ['권한 없음 = 위쪽 한 줄 ‘보기·참여만 가능’', [L('You have full access', 'https://mobbin.com/flows/a522739e-a050-4636-b700-92cbfdbb3eda'), L('Template in 띠', MB('3f8aeae7-855a-48d8-9c22-3b9e16b315f3'))]],
      ['그룹: ‘나에게만 적용’ 묶음 — 참여·해제 범위·스누즈 범위·원격 받기 2종(기본 꺼짐, 위험 확인 후 켬)', []],
      ['아이콘 고르기(이모지 대신 직접 그린 글리프)', [L('아이콘 고르기', MB('fb444dc7-3d55-4361-8c3a-f23d9d285096'))]]] },
    ring: { t: '울림', prd: 'PRD 4절 울림 화면 원칙 · FR-009/010/011', p: [
      ['Notion에 없는 화면 — 문서 원칙(제목·속성 행)만 유지하고 잉크 배경·큰 숫자로 바꿈', []],
      ['해제(큰 흰 버튼)·스누즈(테두리) 분리, 버튼 아래 현재 범위, 남은 스누즈 점, 10분 자동 종료', []],
      ['항상 ‘이 기기만 해제’, 동시 울림이면 ‘내 현재 알람 모두 해제(이 기기만)’, 잠금이면 일반 이름 ‘알람’', []],
      ['오프라인·그룹 전달 한계는 회색 콜아웃', [L('상태 토스트', MB('a483c1af-bd45-4751-aa6b-d510acd34ac2'))]]] },
    together: { t: '함께', prd: 'PRD 4절 함께 · FR-005', p: [
      ['그룹 = 사이드바의 팀스페이스 목록처럼(아이콘 + 이름 + 회색 메타)', [L('iOS 홈 목록', MB('d6f67603-7bc9-47d0-ba17-6740a5d3964d'))]],
      ['받은 초대 = 콜아웃 카드', [L('iOS 알림 카드', MB('df07ac21-f57d-43e4-8668-c0e0cdc3a457'))]],
      ['빈 상태 = 작은 아이콘 + 굵은 한 줄 + 회색 설명 + 글자 링크 하나', [L('No chats yet', MB('dd3458f6-5d45-41f3-a44f-3065215bf6f6')), L('No pages', MB('e186b09b-f60d-4f28-9344-85683722e2ad'))]]] },
    group: { t: '그룹 상세', prd: 'PRD 4절 함께 상세 · FR-012 · 3.1 기록 표현', p: [
      ['커버 + 아이콘 + 제목 + 속성(내 역할·멤버·내 응답 공개·업데이트)', [L('웹 커버 문서', MB('c50943fc-0717-4026-a7d3-22700c066813'))]],
      ['현재 회차 = 사람 목록 + 상태 태그, 비공개 멤버는 ‘비공개’ 태그', []],
      ['변경 내역 = 댓글 스레드(아바타·이름·시각·@멘션) + 적용 revision 태그', [L('댓글', MB('2c1900c8-c7d2-4559-aa5a-4f468674c901')), L('스레드', MB('03943fe2-9af9-43a3-996c-77a494633c51'))]],
      ['‘…’ = 동작 시트(빨간 위험 항목은 맨 아래)', [L('Actions 시트', MB('ee317f0a-d52d-4dee-98db-60918c55de7b'))]]] },
    share: { t: '멤버와 권한 시트', prd: 'FR-005/006 · 3.1 응답 공유·관리자 지위 ≠ 동의', p: [
      ['Share settings: 세그먼트(멤버/초대 링크) + 사람별 권한 + ‘General access’', [L('Share settings', MB('80450381-9922-4123-b6d2-b3b624b4c3d9')), L('Members 흐름', 'https://mobbin.com/flows/a84378f8-c0c9-4955-9aeb-6d5379620882')]],
      ['역할 바꾸기 = 설명 달린 권한 목록(Owner/Admin/Member)', [L('Change access', MB('f38ef962-54e7-4987-8aab-14d083028b18')), L('현재 권한 출처', MB('0152dd19-0a9e-487d-8cce-8ebcf62f9b0d'))]],
      ['링크 만료 선택·회수(빨강)', [L('Link expires', MB('cfca14fb-a833-4bf6-b549-9e646bac5ec9'))]]] },
    invite: { t: '초대 미리보기 → 알람 고르기', prd: 'PRD 4절 초대 미리보기 · FR-005/008', p: [
      ['초대 = 커버 문서 + 속성(초대한 사람 @멘션·멤버 수·만료) + 공유 정보 글머리', [L('Invite a person', MB('42c70a6f-1dcc-4823-9cd5-a94a6d1d1574'))]],
      ['알람 고르기 = 할 일(to-do) 블록, 전부 꺼진 채 시작', []],
      ['16+ 확인 = 가운데 모달(아이콘 + 제목 + 설명 + 버튼 두 개)', [L('Connect calendar 모달', MB('ffe6cfb5-227d-4cfd-9d20-9d8da267b935'))]]] },
    history: { t: '기록', prd: 'PRD 4절 기록 · FR-013', p: [
      ['보기 탭(목록/캘린더) + 필터 칩 + 날짜별 묶음(개수)', [L('DB 캘린더 보기', MB('5b3dd0a5-2981-487b-9510-c7d46f221c53')), L('필터 팝오버', MB('f81b9c00-c675-40ab-9e05-037c9fabb01e'))]],
      ['결과 = 색 태그(해제·스누즈·자동 종료·미확인·그룹 명령 적용·시험)', []],
      ['‘해제는 기상 증명이 아님’을 콜아웃으로 고정', []]] },
    settings: { t: '설정 · 준비 상태', prd: 'PRD 4절 기기/준비 상태·계정·설정 · FR-002/004/019', p: [
      ['속성 행 묶음(계정·형식·준비 상태·기기·데이터), 위험 동작은 빨간 글자', [L('Actions 시트', MB('daec87cc-e96b-4046-b14c-eff3ac281e29'))]],
      ['계정 시트 = 워크스페이스 전환 시트(현재 계정 + 항목 + 빨간 로그아웃)', [L('Accounts 시트', MB('fd81a99c-88ed-4274-a3cd-dfb4c04ad275'))]]] },
    join: null,
    webSchedule: { t: '웹 · 일정 데이터베이스', prd: 'PRD 4절 Web · 6.5 · FR-029', p: [
      ['사이드바(계정 전환 · 메뉴 · ‘그룹’ = 팀스페이스) + 경로 + 고정 배너', [L('웹 공유 화면 사이드바', MB('c50943fc-0717-4026-a7d3-22700c066813')), L('게시 배너', MB('427fb870-9f77-4075-b78b-d465925bcbc8'))]],
      ['보기 탭 표/보드/캘린더/목록 + 필터·정렬 + ‘새로 만들기’', [L('표 + 보기 설정', MB('e3ebbca9-048c-4025-931e-3d4038ef82e5')), L('보드', MB('0b10f8d0-2acb-4d7f-87f4-0bfd14e463bc')), L('캘린더', MB('5b3dd0a5-2981-487b-9510-c7d46f221c53'))]],
      ['열 머리 = 속성 아이콘 + 이름, 행 hover ‘열기’ → 사이드 피크(오른쪽 문서)', [L('열 메뉴', MB('fffb95e6-b486-471e-936a-fdfec96f1039')), L('속성 메뉴', MB('fb9142f9-c78f-4f2b-82a0-f3e35fb94ec1'))]],
      ['저장 → ‘적용 대기’ → ‘적용됨 r13’ 상태 태그(서버 projection), 해제·스누즈 UI 없음', []]] },
    webGroup: { t: '웹 · 그룹 공유·권한', prd: 'FR-005/006/012 · 3.1', p: [
      ['멤버 표 + 사람별 역할 드롭다운(설명 + 체크)', [L('권한 드롭다운', MB('24044826-a40f-440e-92f8-d4e8ab1190c2')), L('People 설정', MB('bc4d8998-2ffe-4921-bc3f-8b82b08d06b2'))]],
      ['공유 팝오버(사람별 권한 + 일반 접근 + 링크 복사)', [L('공유 팝오버', MB('c50943fc-0717-4026-a7d3-22700c066813')), L('게스트 표시', MB('96246e2c-bfae-4bc1-807d-769e8b09f1c1'))]],
      ['초대 링크 켜기·만료·회수', [L('Members 흐름', 'https://mobbin.com/flows/a84378f8-c0c9-4955-9aeb-6d5379620882'), L('공유 범위 라디오', MB('e38b5407-ffab-4687-9307-f98de674919a'))]],
      ['현재 회차 응답은 조회 전용 표(비공개 → ‘비공개’)', []]] },
    webHistory: { t: '웹 · 기록', prd: 'FR-013 · 3.1 기록 표현', p: [
      ['표 보기 + 날짜 묶음 머리(개수) / 월 캘린더 보기', [L('DB 캘린더', MB('5b3dd0a5-2981-487b-9510-c7d46f221c53'))]],
      ['필터는 버튼 → 체크 메뉴', [L('필터 팝오버', MB('f81b9c00-c675-40ab-9e05-037c9fabb01e'))]]] },
    webDevices: { t: '웹 · 기기', prd: 'FR-004', p: [['기기 표: 알람 받기 스위치 · 적용 버전 · 마지막 접속, 웹은 ‘알람 기기 아님’', []]] },
    webAccount: { t: '웹 · 계정·데이터', prd: 'FR-016/019', p: [['속성 행 + 빨간 위험 동작, 내보내기는 본인 데이터만', []]] }
  };
  NOTES.join = NOTES.invite;
  function notesKey() {
    if (app.view.mode === 'web') {
      return { schedule: 'webSchedule', group: 'webGroup', history: 'webHistory', devices: 'webDevices', account: 'webAccount' }[app.web.page] || 'webSchedule';
    }
    if (app.ring) return 'ring';
    return current().s;
  }
  function renderNotes() {
    const box = $('.vw-notes'); if (!box) return;
    const n = NOTES[notesKey()];
    clear(box);
    if (!n) return;
    box.append(h('h2.vn-t', n.t), h('p.vn-prd', n.prd), h('h3.vn-h', '차용한 Notion 패턴'),
      h('ul.vn-list', n.p.map(([txt, links]) => h('li', h('span', txt), links.length ? h('span.vn-links', links.map(([l, u]) => h('a', { href: u, target: '_blank', rel: 'noopener noreferrer' }, l))) : null))),
      h('h3.vn-h', '모션'),
      h('p.vn-m', '① 페이지·사이드 피크 220ms · ② 메뉴 120ms/시트 260ms · ③ 토글 180ms · ④ 뷰 전환 160ms(View Transitions) · ⑤ 토스트·상태 태그 180ms. 값은 이 시안이 정한 것(Mobbin은 정지 이미지).'));
  }

  const SHORTCUTS = [
    ['앱(Android)', [['first', '첫 시작'], ['today', '오늘'], ['edit', '알람 편집 · 개인'], ['editGroup', '알람 편집 · 그룹'], ['ring', '울림'], ['together', '함께'], ['group', '그룹 상세'], ['share', '멤버와 권한 시트'], ['invite', '초대 미리보기'], ['history', '기록'], ['historyCal', '기록 · 캘린더'], ['settings', '설정·준비 상태']]],
    ['웹 관리', [['web', '일정 · 표'], ['webBoard', '일정 · 보드'], ['webCalendar', '일정 · 캘린더'], ['webPeek', '일정 · 사이드 피크'], ['webGroup', '그룹 공유·권한(Owner)'], ['webGroupMember', '그룹 현황(Member)'], ['webHistory', '기록 · 표'], ['webHistoryCal', '기록 · 캘린더'], ['webDevices', '기기']]]
  ];
  let curShortcut = 'today';
  function syncList() {
    document.querySelectorAll('.vw-list button[data-sc]').forEach(b => {
      const on = b.dataset.sc === curShortcut;
      b.classList.toggle('on', on);
      if (on) b.setAttribute('aria-current', 'true'); else b.removeAttribute('aria-current');
    });
  }
  function openShortcut(sc) {
    curShortcut = sc;
    closeAll(); closeRing();
    const s = S.s;
    if (sc.startsWith('web')) {
      if (!s.account) { S.reset('demo'); }
      const w = app.web;
      w.peek = null;
      const map = { web: ['schedule', 'table'], webBoard: ['schedule', 'board'], webCalendar: ['schedule', 'calendar'], webPeek: ['schedule', 'table'], webGroup: ['group'], webGroupMember: ['group'], webHistory: ['history'], webHistoryCal: ['history'], webDevices: ['devices'] }[sc];
      w.page = map[0];
      if (map[1]) w.view = map[1];
      if (sc === 'webGroup') w.groupId = (s.groups.find(g => g.role === 'owner') || s.groups[0] || {}).id;
      if (sc === 'webGroupMember') w.groupId = (s.groups.find(g => g.role === 'member') || s.groups[0] || {}).id;
      if (sc === 'webHistory') app.webHistView = 'table';
      if (sc === 'webHistoryCal') app.webHistView = 'calendar';
      if (app.view.mode !== 'web') { app.view.mode = 'web'; buildStage(); } else renderWeb(true);
      if (sc === 'webPeek') { const a = s.alarms.find(x => x.kind === 'group' && S.canEditSchedule(x)) || s.alarms[0]; if (a) LA.openPeek(a.id); }
      syncList();
      return;
    }
    if (app.view.mode !== 'app') { app.view.mode = 'app'; buildStage(); }
    const needDemo = ['edit', 'editGroup', 'ring', 'group', 'share'].includes(sc) && !s.alarms.length;
    if (needDemo) S.reset('demo');
    const s2 = S.s;
    app.nav.first = false; app.nav.stack = []; app.draft = null;
    const g1 = s2.groups.find(g => g.role === 'member') || s2.groups[0];
    switch (sc) {
      case 'first': app.nav.first = true; app.nav.tab = 'today'; renderPhone('tab'); break;
      case 'today': case 'together': case 'history': app.nav.tab = sc; renderPhone('tab'); break;
      case 'historyCal': app.nav.tab = 'history'; app.histView = 'cal'; renderPhone('tab'); break;
      case 'settings': app.nav.tab = 'today'; LA.nav.go('settings'); break;
      case 'edit': { app.nav.tab = 'today'; const a = s2.alarms.find(x => x.kind === 'personal') || s2.alarms[0]; LA.nav.go('edit', { id: a.id }); break; }
      case 'editGroup': { app.nav.tab = 'today'; const a = s2.alarms.find(x => x.kind === 'group' && x.join) || s2.alarms[0]; LA.nav.go('edit', { id: a.id }); break; }
      case 'ring': { app.nav.tab = 'today'; renderPhone('tab'); const a = s2.alarms.find(x => x.kind === 'group' && x.join) || s2.alarms.find(S.isActive) || s2.alarms[0]; startRing(a.id); break; }
      case 'group': app.nav.tab = 'together'; if (g1) LA.nav.go('group', { id: g1.id }); else renderPhone('tab'); break;
      case 'share': app.nav.tab = 'together'; if (g1) { LA.nav.go('group', { id: g1.id }); LA.shareSheetMobile(g1); } else renderPhone('tab'); break;
      case 'invite': {
        app.nav.tab = 'together';
        if (!s2.invites.length) { const fresh = S.reset('demo'); fresh.invites = fresh.invites; }
        LA.nav.go('invite', { id: S.s.invites[0].id }); break;
      }
      default: renderPhone('tab');
    }
    syncList();
  }

  function brandMark() {
    const NS = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(NS, 'svg');
    svg.setAttribute('viewBox', '0 0 32 32'); svg.setAttribute('class', 'mark'); svg.setAttribute('aria-hidden', 'true');
    const add = (tagName, attrs) => { const e = document.createElementNS(NS, tagName); for (const k in attrs) e.setAttribute(k, attrs[k]); svg.appendChild(e); };
    add('rect', { x: 1, y: 1, width: 30, height: 30, rx: 7, fill: 'none', stroke: 'currentColor', 'stroke-width': 2 });
    add('path', { d: 'M8 21.5a6 6 0 0 1 12 0', fill: 'none', stroke: 'currentColor', 'stroke-width': 2.2, 'stroke-linecap': 'round' });
    add('path', { d: 'M13 21.5a6 6 0 0 1 11 0', fill: 'none', stroke: 'var(--accent)', 'stroke-width': 2.2, 'stroke-linecap': 'round' });
    add('path', { d: 'M6.5 25h19', stroke: 'currentColor', 'stroke-width': 2.2, 'stroke-linecap': 'round' });
    return svg;
  }
  function toggleBtn(label, key, fn) {
    const b = h('button', { type: 'button', class: 'vw-tg', 'aria-pressed': app.view[key] ? 'true' : 'false', onclick: () => { app.view[key] = !app.view[key]; b.setAttribute('aria-pressed', app.view[key] ? 'true' : 'false'); fn && fn(); } }, label);
    b.dataset.key = key;
    return b;
  }
  function syncToggles() { document.querySelectorAll('.vw-tg[data-key]').forEach(b => b.setAttribute('aria-pressed', app.view[b.dataset.key] ? 'true' : 'false')); }
  function applyTheme() { document.documentElement.dataset.theme = app.view.theme; }
  function buildViewer() {
    const root = $('#viewer');
    clear(root);
    const modeSeg = h('div', { class: 'vw-seg', role: 'radiogroup', 'aria-label': '화면 종류' },
      [['app', '앱(Android)'], ['web', '웹 관리']].map(([id, l]) => h('button', {
        type: 'button', role: 'radio', class: 'vw-segb', dataset: { mode: id }, 'aria-checked': app.view.mode === id ? 'true' : 'false',
        onclick: () => { if (id === 'web' && !S.s.account) { /* 로그인 전 웹 = 로그인 게이트 */ } curShortcut = id === 'web' ? 'web' : 'today'; app.setMode(id); }
      }, l)));
    root.append(
      h('header', { class: 'vw-bar' },
        h('div.vw-brand', brandMark(), h('span', h('strong', 'let’s alarm'), h('span.vw-sub', ' · Notion 패턴 시안'))),
        modeSeg,
        h('div', { class: 'vw-ctrls', role: 'group', 'aria-label': '시안 설정' },
          h('button', { type: 'button', class: 'vw-tg', 'aria-pressed': app.view.theme === 'dark' ? 'true' : 'false', id: 'vw-theme', onclick: e => { app.view.theme = app.view.theme === 'dark' ? 'light' : 'dark'; e.currentTarget.setAttribute('aria-pressed', app.view.theme === 'dark' ? 'true' : 'false'); applyTheme(); } }, '다크'),
          toggleBtn('오프라인', 'offline', () => app.rerenderAll()),
          toggleBtn('잠금 화면', 'lock', () => { if (app.ring) renderRing(); }),
          toggleBtn('동시 울림', 'multi'),
          toggleBtn('모션 축소', 'reduce', () => MO.setSim(app.view.reduce)),
          h('button', { type: 'button', class: 'vw-tg', 'aria-pressed': S.s.h12 ? 'true' : 'false', id: 'vw-h12', onclick: e => { S.s.h12 = !S.s.h12; S.save(); e.currentTarget.setAttribute('aria-pressed', S.s.h12 ? 'true' : 'false'); app.rerenderAll(); } }, '12시간제'),
          h('button', { type: 'button', class: 'vw-btn vw-ring', onclick: () => { const s = S.s; const a = s.alarms.find(x => x.kind === 'group' && x.join) || s.alarms.find(S.isActive); if (a) { curShortcut = 'ring'; startRing(a.id); } else toast('켜진 알람이 없어요'); } }, icon('bell'), '울림 시뮬레이션'),
          h('button', { type: 'button', class: 'vw-btn', onclick: () => { S.reset('demo'); app.nav = { tab: 'today', stack: [], first: false }; closeAll(); closeRing(); curShortcut = app.view.mode === 'web' ? 'web' : 'today'; app.rerenderAll(); syncH12(); } }, '데모 데이터'),
          h('button', { type: 'button', class: 'vw-btn', onclick: () => { S.reset('first'); app.nav = { tab: 'today', stack: [], first: false }; closeAll(); closeRing(); curShortcut = 'first'; app.setMode('app'); app.rerenderAll(); syncH12(); } }, '첫 실행부터'))),
      h('div.vw-main',
        h('nav', { class: 'vw-list', 'aria-label': '화면 바로가기' }, SHORTCUTS.map(([sec, items]) => h('div.vw-sec', h('h2.vw-sec-t', sec),
          items.map(([id, l]) => h('button', { type: 'button', dataset: { sc: id }, onclick: () => openShortcut(id) }, l))))),
        h('main', { class: 'vw-stage', 'aria-label': '시안 화면' }),
        h('aside', { class: 'vw-notes', 'aria-label': '패턴 노트' })));
  }
  function syncH12() { const b = $('#vw-h12'); if (b) b.setAttribute('aria-pressed', S.s.h12 ? 'true' : 'false'); }
  function buildStage() {
    const stage = $('.vw-stage');
    clear(stage);
    document.querySelectorAll('.vw-segb').forEach(b => b.setAttribute('aria-checked', b.dataset.mode === app.view.mode ? 'true' : 'false'));
    $('.vw-main').classList.toggle('is-web', app.view.mode === 'web');
    if (app.view.mode === 'web') {
      stage.append(h('div.browser',
        h('div.br-chrome', { 'aria-hidden': 'true' }, h('span.br-dots', h('i'), h('i'), h('i')), h('span.br-url', icon('lock'), 'letsalarm.app/manage')),
        h('div.br-body', h('div.bwin'), h('div.wlayer'), h('div', { class: 'toasts', role: 'status', 'aria-live': 'polite' }))));
      renderWeb(true);
    } else {
      stage.append(h('div', { class: 'phone', 'aria-label': 'Android 기기 화면(412dp)' },
        h('div.status', { 'aria-hidden': 'true' }, h('span.st-time', ''), h('span.st-ic', icon(app.view.offline ? 'wifiOff' : 'globe'), icon('battery'))),
        h('div.app', h('div.app-page'), h('div.layer'), h('div', { class: 'toasts', role: 'status', 'aria-live': 'polite' })),
        h('div', { class: 'ring-layer', hidden: true })));
      renderPhone(null);
      if (app.ring) renderRing();
      tickClock();
    }
  }
  function tickClock() {
    const t = $('.phone .st-time'); if (!t) return;
    const d = new Date(); t.textContent = `${d.getHours()}:${S.pad(d.getMinutes())}`;
    const ic = $('.phone .st-ic'); if (ic) { clear(ic); ic.append(icon(app.view.offline ? 'wifiOff' : 'globe'), icon('battery')); }
  }
  setInterval(tickClock, 30000);

  /* 해시: #screen=today&theme=dark&offline=1&lock=1&h12=1&reduce=1&multi=1&reset=demo|first */
  function applyHash() {
    const q = new URLSearchParams(location.hash.slice(1));
    if (![...q.keys()].length) return false;
    if (q.get('reset') === 'first') S.reset('first');
    else if (q.get('reset') === 'demo') S.reset('demo');
    if (q.has('theme')) { app.view.theme = q.get('theme') === 'dark' ? 'dark' : 'light'; applyTheme(); const b = $('#vw-theme'); if (b) b.setAttribute('aria-pressed', app.view.theme === 'dark' ? 'true' : 'false'); }
    ['offline', 'lock', 'multi', 'reduce'].forEach(k => { if (q.has(k)) app.view[k] = q.get(k) === '1'; });
    if (q.has('h12')) { S.s.h12 = q.get('h12') === '1'; S.save(); syncH12(); }
    MO.setSim(app.view.reduce);
    syncToggles();
    const sc = q.get('screen') || (app.view.mode === 'web' ? 'web' : 'today');
    openShortcut(sc);
    return true;
  }
  window.addEventListener('hashchange', applyHash);

  function boot() {
    S.load();
    applyTheme();
    buildViewer();
    buildStage();
    if (!applyHash()) { curShortcut = S.s.onboarded === false ? 'first' : 'today'; syncList(); }
    MO.setSim(app.view.reduce);
  }
  boot();
})(window.LA);
