/* 셸: 뷰어 · 내비게이션 스택 · 시트 · 울림 오버레이 · 토스트 · 동작(act) · 해시 */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h, icon } = LA;
  const st = LA.store, M = LA.motion;
  const S = () => st.s;
  const THEME_KEY = 'letsalarm-brand-toss-theme';

  const UI = { stack: [{ name: 'today', key: 'root' }], sheet: null, ring: null, view: 'app', short: 'today' };
  let root, stageEl, notesEl, navEl, vbarEl;
  let screenEl, pagesEl, toastsEl, sbTime, statusEl, ringEl = null, layerEl = null, sheetEl = null;
  const lives = new Map();
  let testTimer = null, lastTick = Date.now();

  const top = () => UI.stack[UI.stack.length - 1];
  const key = () => st.uid('p');
  const hmNow = () => { const d = new Date(); return st.pad(d.getHours()) + ':' + st.pad(d.getMinutes()); };

  /* ───────── 페이지 렌더 ───────── */
  function build(entry) {
    const fn = LA.screens[entry.name] || LA.screens.today;
    if (!entry.key) entry.key = key();
    return fn(entry, ctx);
  }
  function focusHeading(scope) {
    const t = scope && scope.querySelector('h1[tabindex="-1"], h2[tabindex="-1"]');
    if (t) t.focus({ preventScroll: true });
  }
  function activeFk() { const a = document.activeElement; return a && a.dataset ? a.dataset.fk : null; }
  function restoreFk(scope, fk) {
    if (!fk) return false;
    const el = scope.querySelector('[data-fk="' + CSS.escape(fk) + '"]');
    if (el && !el.disabled) { el.focus({ preventScroll: true }); return true; }
    return false;
  }

  function renderStack(mode) {
    // mode: undefined(즉시) | 'fade'
    const pg = build(top());
    pagesEl.replaceChildren(pg);
    if (mode === 'fade') M.fadeIn(pg, 220);
    focusHeading(pg);
    updateViewer();
  }
  function setStack(entries, mode) {
    closeSheet(true);
    UI.stack = entries.map(e => Object.assign({ key: key() }, e));
    renderStack(mode);
  }
  function go(name, params = {}) {
    closeSheet(true);
    const prev = pagesEl.lastElementChild;
    const entry = Object.assign({ name, key: key() }, params);
    UI.stack.push(entry);
    const pg = build(entry);
    pagesEl.appendChild(pg);
    M.push(pg, prev).then(() => { if (prev && prev.isConnected && prev !== pagesEl.lastElementChild) prev.remove(); });
    focusHeading(pg);
    updateViewer();
  }
  function replace(name, params = {}) {
    closeSheet(true);
    UI.stack.pop();
    UI.stack.push(Object.assign({ name, key: key() }, params));
    renderStack('fade');
  }
  function back() {
    if (UI.sheet) { closeSheet(); return; }
    if (UI.stack.length <= 1) return;
    const topEl = pagesEl.lastElementChild;
    UI.stack.pop();
    const below = build(top());
    pagesEl.insertBefore(below, topEl);
    M.pop(topEl, below).then(() => topEl.remove());
    focusHeading(below);
    updateViewer();
  }
  function rootTab(t) { setStack([{ name: t }], 'fade'); }
  function tab(t) {
    if (UI.stack.length === 1 && top().name === t) {
      const sc = pagesEl.querySelector('.page-scroll');
      if (sc) sc.scrollTo({ top: 0, behavior: M.reduced() ? 'auto' : 'smooth' });
      return;
    }
    setStack([{ name: t }]);
    const b = pagesEl.querySelector('[data-fk="tab-' + t + '"]');
    if (b) b.focus({ preventScroll: true });
  }
  function refresh() {
    if (UI.view !== 'app') { if (LA.web) LA.web.refresh(); return; }
    const old = pagesEl.lastElementChild;
    if (!old) return renderStack();
    const fk = activeFk();
    const inPage = old.contains(document.activeElement);
    const sc = old.querySelector('.page-scroll');
    const y = sc ? sc.scrollTop : 0;
    const pg = build(top());
    pagesEl.replaceChild(pg, old);
    const sc2 = pg.querySelector('.page-scroll');
    if (sc2) sc2.scrollTop = y;
    if (inPage) restoreFk(pg, fk) || focusHeading(pg);
    if (UI.ring && ringEl) renderRing(false);
  }
  let soonT = null;
  function refreshSoon() { clearTimeout(soonT); soonT = setTimeout(refresh, M.reduced() ? 0 : 260); }
  function step(mutate, isBack) {
    const old = pagesEl.lastElementChild;
    const ghost = M.snapshot(old && old.querySelector('.step-body'));
    mutate();
    const pg = build(top());
    pagesEl.replaceChild(pg, old);
    M.stepIn(pg.querySelector('.step-body'), ghost, isBack);
    focusHeading(pg);
    updateViewer();
  }

  /* ───────── 시트 ───────── */
  const sctx = {
    get props() { return UI.sheet && UI.sheet.props; },
    close: (imm) => closeSheet(imm),
    refresh() { if (!UI.sheet) return; const fk = activeFk(); fillSheet(); restoreFk(sheetEl, fk) || focusHeading(sheetEl); },
    step(mutate, isBack) {
      if (!UI.sheet) return;
      const old = sheetEl.querySelector('.sheet-scroll');
      const ghost = M.snapshot(old);
      const h0 = sheetEl.getBoundingClientRect().height;
      mutate();
      fillSheet();
      M.sheetResize(sheetEl, h0);
      M.stepIn(sheetEl.querySelector('.sheet-scroll'), ghost, isBack);
      focusHeading(sheetEl);
    },
    get ctx() { return ctx; }
  };
  function fillSheet() {
    const def = LA.sheets[UI.sheet.name](UI.sheet.props, sctx);
    sheetEl.replaceChildren(
      h('div.sheet-scroll', null,
        h('h2.sheet-title', { id: 'sheet-title', tabindex: '-1' }, def.title),
        def.sub ? h('p.sheet-sub', null, def.sub) : null,
        def.body),
      def.actions && def.actions.length ? h('div.sheet-actions', null, def.actions) : h('div', { style: { height: '16px' } }));
  }
  function openSheet(name, props = {}) {
    if (UI.sheet) closeSheet(true);
    const opener = document.activeElement;
    UI.sheet = { name, props, openerFk: opener && opener.dataset ? opener.dataset.fk : null };
    const scrim = h('div.scrim', { onclick: () => closeSheet() });
    sheetEl = h('div.sheet', { role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'sheet-title' });
    layerEl = h('div.layer', null, scrim, sheetEl);
    fillSheet();
    screenEl.insertBefore(layerEl, toastsEl);
    pagesEl.inert = true;
    M.sheetIn(sheetEl, scrim);
    focusHeading(sheetEl);
    updateViewer();
  }
  function closeSheet(immediate) {
    if (!UI.sheet) return;
    const { openerFk } = UI.sheet;
    const layer = layerEl, sh = sheetEl;
    UI.sheet = null; layerEl = null; sheetEl = null;
    pagesEl.inert = !!UI.ring;
    if (immediate) layer.remove();
    else M.sheetOut(sh, layer.querySelector('.scrim')).then(() => layer.remove());
    if (!UI.ring) restoreFk(pagesEl.lastElementChild || pagesEl, openerFk);
    updateViewer();
  }

  /* ───────── 울림 오버레이 ───────── */
  function renderRing(first) {
    const fk = activeFk();
    const el = LA.screens.ring(UI.ring, ctx);
    if (ringEl) ringEl.replaceWith(el); else screenEl.insertBefore(el, toastsEl);
    ringEl = el;
    statusEl.classList.add('on-dark');
    pagesEl.inert = true;
    if (first) { M.ringIn(el); focusHeading(el); } else restoreFk(el, fk) || focusHeading(el);
  }
  function showRing(r) {
    closeSheet(true);
    if (UI.view !== 'app') setView('app');
    UI.ring = r;
    renderRing(true);
    updateViewer();
  }
  function hideRing() {
    if (ringEl) ringEl.remove();
    ringEl = null; UI.ring = null;
    statusEl.classList.remove('on-dark');
    pagesEl.inert = false;
    updateViewer();
  }

  /* ───────── 토스트 ───────── */
  function toast(msg) {
    const host = UI.view === 'web' && LA.web ? LA.web.toastHost() : toastsEl;
    if (!host) return;
    const t = h('div.toast', null, msg);
    host.replaceChildren(t);
    M.toastIn(t);
    clearTimeout(toast._t);
    toast._t = setTimeout(() => { if (t.isConnected) t.remove(); }, 2600);
  }

  /* ───────── 동작 ───────── */
  function markSync(a) { if (!S().online) a.sync = 'pending'; }
  function when(a) { const t = st.nextRing(a); if (!t) return ''; const d = new Date(t); return st.whenLabel(t) + ' ' + st.spoken(d.getHours(), d.getMinutes()); }
  function setOcc(a) {
    const g = st.group(a.groupId);
    if (!g) return null;
    if (!g.occ || g.occ.alarmId !== a.id) { g.occ = { alarmId: a.id, label: '오늘 ' + st.timeLabel(a.h, a.m) }; g.responses = {}; }
    return g;
  }
  function groupRespond(a, resp, fanout) {
    const g = setOcc(a);
    if (!g) return;
    if (g.shareMine) g.responses.me = resp;
    g.updated = hmNow();
    if (!fanout) return;
    if (!S().online) { a.remoteUnverified = true; return; }
    setTimeout(() => {
      g.members.filter(m => !m.me && m.allowRemote && m.share).forEach(m => {
        const cur = g.responses[m.id];
        if (!cur || cur.type !== 'dismiss') g.responses[m.id] = { type: 'applied', by: S().displayName || '나', at: hmNow() };
      });
      g.updated = hmNow();
      st.save();
      if (UI.view === 'app' && !UI.ring) refresh();
    }, 1500);
  }
  function addHist(x) { S().history.push(Object.assign({ id: st.uid('h'), ts: Date.now(), source: '이 기기' }, x)); }

  const act = {
    toggleAlarm(id, on) {
      const a = st.alarm(id); if (!a) return;
      if (a.kind === 'personal') a.enabled = on; else a.joined = on;
      if (!on) { a.snoozedUntil = null; a.snoozeUsed = 0; }
      markSync(a); st.save();
      const nm = a.name ? '‘' + a.name + '’ ' : '';
      if (a.kind === 'group') toast(on ? nm + '참여했어요 · ' + when(a) + '에 울려요' : nm + '참여를 껐어요 · 이 기기에서 울리지 않아요');
      else toast(on ? when(a) + '에 울려요' : nm + '알람을 껐어요');
      refreshSoon();
    },
    createAlarm(d) {
      const a = Object.assign({}, d, { id: st.uid('a'), snoozeUsed: 0, snoozedUntil: null, sync: S().online ? 'synced' : 'pending', rev: 1, remoteUnverified: false });
      if (a.kind === 'personal') { a.enabled = true; delete a.groupId; delete a.dismissScope; delete a.snoozeScope; delete a.allowRemoteDismiss; delete a.allowRemoteSnooze; }
      else a.joined = false; // 만든 사람도 참여 기본 꺼짐
      S().alarms.push(a);
      st.save();
      replace('result', { kind: 'created', id: a.id, firstSave: S().alarms.length === 1, tab: a.kind === 'group' ? 'together' : 'today' });
    },
    updateAlarm(id, patch, msg, popAfter, soon) {
      const a = st.alarm(id); if (!a) return;
      const defChange = 'h' in patch || 'm' in patch || 'days' in patch;
      Object.assign(a, patch);
      if (defChange) { a.snoozedUntil = null; a.snoozeUsed = 0; if (a.kind === 'group') a.rev = (a.rev || 1) + 1; }
      markSync(a); st.save();
      if (msg) toast(msg);
      if (popAfter) back(); else if (soon) refreshSoon(); else refresh();
    },
    deleteAlarm(id) {
      S().alarms = S().alarms.filter(a => a.id !== id);
      st.save(); toast('알람을 삭제했어요');
      if (UI.stack.length > 1) back(); else refresh();
    },
    consent(p, kind) {
      const t = p.draft || st.alarm(p.id); if (!t) return;
      if (kind === 'dismiss') t.allowRemoteDismiss = true; else t.allowRemoteSnooze = true;
      if (p.thenScope) { if (kind === 'dismiss') t.dismissScope = 'group'; else t.snoozeScope = 'group'; }
      if (!p.draft) { markSync(t); st.save(); }
      toast('원격 ' + (kind === 'dismiss' ? '해제' : '스누즈') + '를 허용했어요 · 언제든 끌 수 있어요');
      refresh();
    },
    revoke(id, kind, silent) {
      const a = st.alarm(id); if (!a) return;
      if (kind === 'dismiss') { a.allowRemoteDismiss = false; a.dismissScope = 'self'; }
      else { a.allowRemoteSnooze = false; a.snoozeScope = 'self'; }
      markSync(a); st.save();
      if (!silent) toast('바로 막았어요 · 범위는 ‘내 기기만’으로 돌아갔어요');
      refreshSoon();
    },
    setScope(id, kind, scope) {
      const a = st.alarm(id); if (!a) return;
      if (kind === 'dismiss') a.dismissScope = scope; else a.snoozeScope = scope;
      markSync(a); st.save();
      toast((kind === 'dismiss' ? '해제' : '스누즈') + '하면 ' + st.SCOPE[scope] + (scope === 'group' ? '에 보내요' : '에만 적용돼요'));
      refresh();
    },
    setShare(gid, on) {
      const g = st.group(gid); if (!g) return;
      g.shareMine = on;
      const me = g.members.find(m => m.me); if (me) me.share = on;
      st.save();
      toast(on ? '이제 내 해제·스누즈가 그룹에 보여요' : '공개를 껐어요 · 지난 기록도 그룹에서 숨겼어요');
      refreshSoon();
    },
    startRing(id) { if (UI.ring) return; showRing({ id, start: Date.now() }); },
    testRing() {
      clearTimeout(testTimer);
      toast('5초 뒤에 시험 울림이 울려요');
      testTimer = setTimeout(() => { if (!UI.ring) showRing({ test: true, start: Date.now() }); }, 5000);
    },
    dismiss(mode) {
      const r = UI.ring; if (!r) return;
      hideRing();
      if (r.test) { openSheet('heard'); return; }
      const a = st.alarm(r.id); if (!a) return;
      const scope = mode === 'device' ? 'device' : (a.kind === 'group' ? a.dismissScope : 'self');
      const time = st.timeLabel(a.h, a.m);
      a.snoozeUsed = 0; a.snoozedUntil = null;
      if (!a.days.length && a.kind === 'personal') a.enabled = false;
      addHist({ name: a.name || '알람', kind: a.kind, type: 'dismiss', scope });
      if (a.kind === 'group') groupRespond(a, { type: 'dismiss', at: hmNow() }, scope === 'group');
      st.save();
      setStack([{ name: 'today' }, { name: 'result', kind: 'dismiss', id: a.id, time, scope }], 'fade');
    },
    snooze() {
      const r = UI.ring; if (!r || r.test) return;
      const a = st.alarm(r.id); if (!a || a.snoozeUsed >= 3) return;
      a.snoozeUsed++;
      a.snoozedUntil = Date.now() + a.snoozeMin * st.MIN;
      const scope = a.kind === 'group' ? a.snoozeScope : 'self';
      addHist({ name: a.name || '알람', kind: a.kind, type: 'snooze', n: a.snoozeUsed, scope });
      if (a.kind === 'group') groupRespond(a, { type: 'snooze', count: a.snoozeUsed, at: hmNow() }, scope === 'group');
      st.save();
      hideRing();
      setStack([{ name: 'today' }, { name: 'result', kind: 'snooze', id: a.id, min: a.snoozeMin, scope }], 'fade');
    },
    timeout() {
      const r = UI.ring; if (!r) return;
      hideRing();
      if (r.test) return;
      const a = st.alarm(r.id);
      if (a) { a.snoozeUsed = 0; a.snoozedUntil = null; addHist({ name: a.name || '알람', kind: a.kind, type: 'timeout' }); st.save(); }
      toast('10분 동안 울리고 꺼졌어요 · 기록에 남겼어요');
      refresh();
    },
    heard(yes) {
      addHist({ name: '시험 울림', kind: 'personal', type: 'test', heard: yes });
      st.save();
      setStack([{ name: 'today' }, { name: 'result', kind: 'test', heard: yes }], 'fade');
    },
    acceptInvite(invId, name, pick) {
      const s = S();
      const inv = s.invites.find(i => i.id === invId); if (!inv) return;
      const gid = st.uid('g');
      const others = ['수아', '태오', '나연', '시우'];
      const members = [{ id: 'me', name: name || '나', me: true, role: 'member', share: false }, { id: 'iv', name: inv.inviter, role: 'owner', share: true }];
      for (let i = 0; members.length < inv.members + 1 && i < others.length; i++) members.push({ id: 'o' + i, name: others[i], role: 'member', share: i % 2 === 0 });
      s.groups.push({ id: gid, name: inv.groupName, av: inv.av, role: 'member', shareMine: false, updated: hmNow(), members, occ: null, responses: {} });
      inv.alarms.forEach(x => s.alarms.push({ id: st.uid('a'), kind: 'group', groupId: gid, h: x.h, m: x.m, days: x.days, name: x.name, joined: pick.includes(x.id),
        sound: '새벽 종소리', vibrate: true, snoozeMin: 5, snoozeUsed: 0, snoozedUntil: null, dismissScope: 'self', snoozeScope: 'self',
        allowRemoteDismiss: false, allowRemoteSnooze: false, sync: s.online ? 'synced' : 'pending', rev: 1, remoteUnverified: false }));
      s.invites = s.invites.filter(i => i.id !== invId);
      if (!s.displayName) s.displayName = name;
      st.save();
      setStack([{ name: 'together' }, { name: 'result', kind: 'joined', group: inv.groupName, groupId: gid, count: pick.length, tab: 'together' }], 'fade');
    },
    leaveGroup(gid) {
      const g = st.group(gid); if (!g) return;
      S().groups = S().groups.filter(x => x.id !== gid);
      S().alarms = S().alarms.filter(a => a.groupId !== gid);
      st.save();
      toast('‘' + g.name + '’에서 나왔어요 · 이 기기 예약을 바로 취소했어요');
      setStack([{ name: 'together' }]);
    },
    signIn(moveIds, then) {
      const s = S();
      s.signedIn = true;
      if (!s.displayName) s.displayName = '하늘';
      s.alarms.forEach(a => { if (moveIds.includes(a.id)) a.owner = 'account'; });
      st.save();
      replace('result', { kind: 'login', moved: moveIds.length, then });
    },
    afterLogin(then) {
      if (then === 'together') setStack([{ name: 'together' }], 'fade');
      else if (then === 'settings') setStack([{ name: 'today' }, { name: 'settings' }], 'fade');
      else if (then === 'back') { UI.stack.pop(); renderStack('fade'); }
      else if (then && then.startsWith('invite:')) setStack([{ name: 'together' }, { name: 'invite', id: then.slice(7) }], 'fade');
      else setStack([{ name: 'today' }], 'fade');
    },
    signOut() {
      const s = S();
      s.signedIn = false;
      s.alarms = s.alarms.filter(a => a.kind === 'personal');
      s.groups = [];
      st.save();
      toast('로그아웃했어요 · 계정·그룹 알람 예약을 이 기기에서 취소했어요');
      setStack([{ name: 'today' }], 'fade');
    },
    fixPerm(k) {
      S().perms[k] = true; st.save();
      toast({ exact: '정확한 알람을 허용했어요', notif: '알림을 허용했어요', fullScreen: '전체 화면 알림을 허용했어요', volume: '알람 음량을 높였어요', battery: '배터리 최적화 예외로 설정했어요' }[k] + ' (시스템 설정 모사)');
      refresh();
    },
    setTheme(v) { applyTheme(v); refresh(); }
  };

  const ctx = { go, replace, back, root: rootTab, tab, refresh, refreshSoon, step, sheet: openSheet, closeSheet, toast, act,
    live(el, fn) { lives.set(el, fn); } };
  LA.ctx = ctx;

  /* ───────── 뷰어 ───────── */
  const SHORTS = [
    ['today', '오늘'], ['newAlarm', '새 알람 · 시각 키패드'], ['newScope', '새 그룹 알람 · 해제 범위'], ['alarm', '알람 상세·편집'], ['consent', '원격 해제 동의 시트'],
    ['ring', '울림'], ['dismissed', '해제 결과'], ['together', '함께'], ['group', '그룹 상세'], ['inviteSend', '초대 보내기'], ['invite', '받은 초대'],
    ['history', '기록'], ['ready', '기기·준비 상태'], ['settings', '설정'], ['login', '16+ 확인·로그인'], ['web', '웹 관리']
  ];
  function ensureDemo(ids) {
    if (ids.every(id => st.alarm(id) || st.group(id) || S().invites.some(i => i.id === id))) return;
    st.reset('demo');
    toast('이 화면을 보여 주려고 데모 데이터를 불러왔어요');
  }
  function openShort(k) {
    UI.short = k;
    hideRing();
    closeSheet(true);
    if (k === 'web') { setView('web'); return; }
    setView('app', true);
    const U = LA.screens._;
    switch (k) {
      case 'newAlarm': setStack([{ name: 'today' }, { name: 'newAlarm' }]); break;
      case 'newScope': {
        ensureDemo(['g1']);
        const d = Object.assign(U.newDraft(), { kind: 'group', groupId: 'g1', h: 6, m: 30, days: [1, 3, 5] });
        setStack([{ name: 'together' }, { name: 'group', id: 'g1' }, { name: 'newAlarm', draft: d, step: 'dismiss', tf: U.tfInit(6, 30) }]);
        break;
      }
      case 'alarm': ensureDemo(['a3']); setStack([{ name: 'today' }, { name: 'alarm', id: 'a3' }]); break;
      case 'consent': ensureDemo(['a3']); setStack([{ name: 'today' }, { name: 'alarm', id: 'a3' }]); openSheet('consent', { id: 'a3', kind: 'dismiss' }); break;
      case 'ring': ensureDemo(['a3']); setStack([{ name: 'today' }]); act.startRing('a3'); break;
      case 'dismissed': ensureDemo(['a3']); setStack([{ name: 'today' }, { name: 'result', kind: 'dismiss', id: 'a3', time: st.timeLabel(6, 30), scope: 'self' }]); break;
      case 'group': ensureDemo(['g1']); setStack([{ name: 'together' }, { name: 'group', id: 'g1' }]); break;
      case 'inviteSend': ensureDemo(['g1']); setStack([{ name: 'together' }, { name: 'group', id: 'g1' }]); openSheet('inviteSend', { id: 'g1' }); break;
      case 'invite': ensureDemo(['i1']); setStack([{ name: 'together' }, { name: 'invite', id: 'i1' }]); break;
      case 'ready': setStack([{ name: 'today' }, { name: 'ready' }]); break;
      case 'settings': setStack([{ name: 'today' }, { name: 'settings' }]); break;
      case 'login': setStack([{ name: 'together' }, { name: 'login', then: 'together' }]); break;
      case 'together': case 'history': setStack([{ name: k }]); break;
      default: setStack([{ name: 'today' }]);
    }
    updateViewer();
  }

  function applyTheme(v) {
    document.documentElement.dataset.theme = v === 'dark' ? 'dark' : 'light';
    try { localStorage.setItem(THEME_KEY, document.documentElement.dataset.theme); } catch (e) { /* */ }
    renderVbar();
  }
  function setReduce(on) { document.documentElement.dataset.reduce = on ? '1' : '0'; renderVbar(); }
  function setOnline(on) {
    S().online = on; st.save();
    if (on) {
      toast('다시 연결됐어요 · 바꾼 내용을 보내는 중이에요');
      setTimeout(() => {
        S().alarms.forEach(a => { if (a.sync === 'pending') a.sync = 'synced'; a.remoteUnverified = false; });
        st.save(); refresh();
      }, 1400);
    } else toast('오프라인이에요 · 알람은 이 기기에서 그대로 울려요');
    renderVbar(); refresh();
  }
  function setView(v, silent) {
    UI.view = v;
    root.classList.toggle('view-web', v === 'web');
    if (v === 'web') { hideRing(); closeSheet(true); stageEl.replaceChildren(LA.web.mount(ctx)); }
    else if (!screenEl.isConnected) stageEl.replaceChildren(buildPhone());
    renderVbar();
    if (!silent) { if (v === 'app') renderStack(); updateViewer(); }
  }

  function vToggle(label, pressed, onclick) { return h('button.vbtn', { type: 'button', 'aria-pressed': String(!!pressed), onclick }, label); }
  function renderVbar() {
    if (!vbarEl) return;
    const theme = document.documentElement.dataset.theme;
    const reduce = document.documentElement.dataset.reduce === '1';
    vbarEl.replaceChildren(
      h('div.vbar-title', null, 'Let’s alarm · Toss 패턴 시안', h('small', null, '패턴·원리만 차용, 자체 디자인 · 오프라인')),
      h('div.vseg', { role: 'group', 'aria-label': '보기' },
        h('button', { type: 'button', 'aria-pressed': String(UI.view === 'app'), onclick: () => openShort(UI.short === 'web' ? 'today' : UI.short) }, 'Android 앱'),
        h('button', { type: 'button', 'aria-pressed': String(UI.view === 'web'), onclick: () => openShort('web') }, '웹 관리')),
      h('div.vseg', { role: 'group', 'aria-label': '테마' },
        h('button', { type: 'button', 'aria-pressed': String(theme !== 'dark'), onclick: () => { applyTheme('light'); refresh(); } }, '라이트'),
        h('button', { type: 'button', 'aria-pressed': String(theme === 'dark'), onclick: () => { applyTheme('dark'); refresh(); } }, '다크')),
      vToggle('모션 축소', reduce, () => setReduce(!reduce)),
      vToggle('오프라인', !S().online, () => setOnline(!S().online)),
      vToggle('잠금 화면', S().lock, () => { S().lock = !S().lock; st.save(); renderVbar(); if (UI.ring) renderRing(false); }),
      h('button.vbtn.primary', { type: 'button', onclick: () => { const n = st.upcoming()[0]; if (n) { setView('app', true); if (!UI.ring) { renderStack(); act.startRing(n.a.id); } } else toast('켜진 알람이 없어요'); } }, '울림 시뮬레이션'),
      h('button.vbtn', { type: 'button', onclick: () => { st.reset('demo'); hideRing(); openShort(UI.view === 'web' ? 'web' : 'today'); toast('데모 데이터로 바꿨어요'); } }, '데모 데이터'),
      h('button.vbtn', { type: 'button', onclick: () => { st.reset('first'); hideRing(); openShort('today'); toast('첫 실행 상태예요 · 로그인 없이 시작해요'); } }, '첫 실행부터'));
  }

  function currentNoteKey() {
    if (UI.view === 'web') return 'web';
    if (UI.ring) return 'ring';
    if (UI.sheet && LA.notes && LA.notes['sheet:' + UI.sheet.name]) return 'sheet:' + UI.sheet.name;
    const t = top();
    if (t.name === 'result') return 'result';
    return t.name;
  }
  function updateViewer() {
    if (!notesEl) return;
    const k = currentNoteKey();
    const n = (LA.notes && (LA.notes[k] || LA.notes[top().name])) || null;
    navEl.querySelectorAll('button[data-short]').forEach(b => b.setAttribute('aria-current', String(b.dataset.short === UI.short)));
    notesEl.replaceChildren(h('h2', null, '디자인 노트'), n ? LA.notesRender(n) : h('p', null, '노트 없음'));
  }

  function buildPhone() {
    statusEl = h('div.statusbar', { 'aria-hidden': 'true' }, sbTime = h('span', null, hmNow()),
      h('span.sb-icons', null, h('span', { style: { fontSize: '11px' } }, 'LTE'), icon('battery', 18)));
    pagesEl = h('div.pages');
    toastsEl = h('div.toasts', { role: 'status', 'aria-live': 'polite' });
    screenEl = h('div.screen', null, statusEl, pagesEl, toastsEl);
    return h('div.phone', { role: 'region', 'aria-label': 'Android 휴대폰 화면(412×892dp)' }, screenEl);
  }

  function mount() {
    const saved = (() => { try { return localStorage.getItem(THEME_KEY); } catch (e) { return null; } })();
    document.documentElement.dataset.theme = saved === 'dark' ? 'dark' : 'light';
    document.documentElement.dataset.reduce = '0';
    vbarEl = h('header.vbar');
    navEl = h('nav.vnav', { 'aria-label': '화면 바로가기' }, h('h2', null, '화면'),
      SHORTS.map(([k, l]) => h('button', { type: 'button', 'data-short': k, onclick: () => openShort(k) }, l)));
    stageEl = h('main.vstage', null, buildPhone());
    notesEl = h('aside.vnotes', { 'aria-label': '디자인 노트' });
    root = h('div.viewer', null, vbarEl, h('div.vmain', null, navEl, stageEl, notesEl));
    document.getElementById('viewer').replaceWith(root);
    renderVbar();
    renderStack();
    applyHash();
    window.addEventListener('hashchange', applyHash);
    document.addEventListener('keydown', trapKeys);
    setInterval(tick, 1000);
  }

  function applyHash() {
    const q = new URLSearchParams(location.hash.slice(1));
    if (!q.toString()) return;
    if (q.get('reset')) st.reset(q.get('reset') === 'first' ? 'first' : 'demo');
    if (q.has('theme')) applyTheme(q.get('theme'));
    if (q.has('reduce')) setReduce(q.get('reduce') === '1');
    if (q.has('offline')) { S().online = q.get('offline') !== '1'; st.save(); }
    if (q.has('lock')) { S().lock = q.get('lock') === '1'; st.save(); }
    if (q.has('h12')) { S().h12 = q.get('h12') === '1'; st.save(); }
    openShort(q.get('screen') || UI.short || 'today');
    renderVbar();
  }

  /* 시트·울림 화면 안에서 Tab 가두기, Esc로 시트 닫기 */
  function trapKeys(e) {
    const trapEl = UI.ring ? ringEl : UI.sheet ? sheetEl : null;
    if (!trapEl) return;
    const inPhone = screenEl && (screenEl.contains(document.activeElement) || document.activeElement === document.body);
    if (!inPhone) return;
    if (e.key === 'Escape' && UI.sheet && !UI.ring) { e.preventDefault(); closeSheet(); return; }
    if (e.key !== 'Tab') return;
    const f = [...trapEl.querySelectorAll('button:not(:disabled), input, [href]')].filter(x => x.offsetParent !== null);
    if (!f.length) return;
    const first = f[0], last = f[f.length - 1];
    if (!trapEl.contains(document.activeElement)) { e.preventDefault(); first.focus(); }
    else if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  }

  function tick() {
    const now = Date.now();
    if (sbTime) sbTime.textContent = hmNow();
    for (const [el, fn] of lives) { if (!el.isConnected) lives.delete(el); else fn(); }
    if (UI.ring && now - UI.ring.start >= 10 * st.MIN) act.timeout();
    if (!UI.ring && UI.view === 'app') {
      for (const a of S().alarms) {
        if (!st.isActive(a)) continue;
        const t = st.nextRing(a, lastTick);
        if (t && t <= now) { act.startRing(a.id); break; }
      }
    }
    lastTick = now;
  }

  LA.app = { ui: UI, openShort, setView };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', mount); else mount();
})(window.LA);
