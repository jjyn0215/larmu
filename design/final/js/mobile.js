/* 알람 앱 최종 시안 — Android 앱: 내비게이션(시스템 뒤로 포함)·오늘·편집·울림·기록·첫 시작·저장 결과·일정 충돌(409).
   그룹 화면은 js/social.js, 설정·계정 데이터·기기는 js/settings.js, 시트·대화상자는 js/sheets.js. */
(function () {
  'use strict';
  const { h, s, icon, t, fmt, ui: UI } = LA;
  const M = (LA.mobile = {});
  const S = () => LA.store.s;
  const U = () => LA.store.ui;
  const rerender = () => LA.app.render();
  const save = () => LA.store.save();
  M.S = S; M.U = U; M.rerender = rerender; M.save = save;
  LA.SCREENS = {};
  LA.SHEETS = {};
  LA.DIALOGS = {};

  /* ---------- 내비게이션 ---------- */
  const TABS = ['today', 'together', 'history'];
  M.TABS = TABS;
  M.go = function (name, params, opts) {
    const ui = U();
    if (opts && opts.replace) { /* 현재 화면 교체 */ }
    else if (TABS.indexOf(name) >= 0) ui.stack = [];
    else ui.stack.push(ui.route);
    ui.route = Object.assign({ name }, params || {});
    ui.sheet = null; ui.dialog = null;
    if (name === 'edit' && !(params && params.keep)) startDraft(params && params.id);
    if (name === 'invite') ui.inviteStep = 'preview';
    rerender();
  };
  M.back = function () {
    const ui = U();
    ui.route = ui.stack.pop() || { name: S().onboarded || S().alarms.length ? 'today' : 'welcome' };
    if (ui.route.name === 'ring' || ui.route.name === 'result') ui.route = { name: 'today' };
    if (ui.route.name === 'edit' && !ui.draft) ui.route = { name: 'today' };
    ui.sheet = null; ui.dialog = null;
    rerender();
  };
  /* 시스템 뒤로(제스처·3버튼 ◁·Esc)가 무엇을 할지: 대화상자 → 시트 → 화면 → 탭 → 앱 닫기 */
  M.backKind = function () {
    const ui = U();
    if (ui.view !== 'app') return null;
    if (ui.dialog) return 'dialog';
    if (ui.sheet) return 'sheet';
    const r = ui.route.name;
    if (r === 'ring') return 'blocked';
    if (r === 'edit' && draftDirty()) return 'confirm';
    if (r === 'today' || r === 'welcome') return 'home';
    if (TABS.indexOf(r) >= 0) return 'tab';
    return 'screen';
  };
  M.systemBack = function () {
    const ui = U(), k = M.backKind();
    if (k === 'dialog') { M.closeDialog(); return k; }
    if (k === 'sheet') { M.closeSheet(); return k; }
    if (k === 'blocked') { M.toast(t('ring.backBlocked')); return k; }
    if (k === 'confirm') { M.dialog('discard'); return k; }
    if (k === 'tab') { M.go('today'); return k; }
    if (k === 'home') { M.toast(t('nav.homeDemo')); return k; }
    if (k === 'screen') { if (ui.route.name === 'edit') ui.draft = null; M.back(); }
    return k;
  };
  M.toast = function (msg, action) {
    const ui = U();
    ui.toast = { msg, id: Date.now() + Math.random(), action: action || null };
    rerender();
    const id = ui.toast.id;
    setTimeout(() => { if (U().toast && U().toast.id === id) { U().toast = null; rerender(); } }, action ? 5200 : 3400);
  };
  /* 일정 외 서버 쓰기(그룹 만들기·초대·역할·승계·나가기·초대 수락·기기/공개 켜기·그룹 알람 삭제·로그인)는 온라인 전용.
     오프라인이면 성공처럼 보이지 않게 막고 사유를 알린다(입력은 그대로). 끄기·철회류는 로컬 즉시 반영 + 철회 outbox */
  M.requireOnline = function (key) { if (S().online) return true; M.toast(t(key || 'offline.write')); return false; };
  // 그룹 알람 삭제는 모든 멤버의 일정을 지우므로 온라인 전용(삭제 대기 초안을 두지 않음). 보내지 않은 신규 초안은 이 기기 것만이라 예외
  M.needsOnlineDelete = (a) => !!a && a.kind === 'group' && !a.draftOnly;
  M.sheet = function (name, args) { U().sheet = { name, args: args || {}, key: name + ':' + Date.now() }; U().dialog = null; rerender(); };
  M.closeSheet = function () { U().sheet = null; rerender(); };
  M.dialog = function (name, args) { U().dialog = { name, args: args || {}, key: name + ':' + Date.now() }; rerender(); };
  M.closeDialog = function () { U().dialog = null; rerender(); };

  /* ---------- 공통 ---------- */
  M.alarmName = function (a) { return LA.loc(a.name) || t(a.kind === 'group' ? 'alarm.groupDefault' : 'alarm.default'); };
  M.groupName = function (a) { const g = a.groupId && LA.group(a.groupId); return g ? LA.loc(g.name) : ''; };
  M.scopeLabel = (v) => t(v === 'group' ? 'scope.group' : v === 'device' ? 'scope.device' : 'scope.self');
  const alarmName = M.alarmName, groupName = M.groupName, scopeLabel = M.scopeLabel;
  M.headActs = function () {
    const issues = LA.readyIssues();
    const st = S();
    return [
      UI.iconBtn('shield', issues.length ? t('ready.a11yIssues', { n: issues.length }) : t('ready.a11yOk'), () => M.sheet('readiness'), 'hd-ready',
        issues.length ? h('span', { class: 'pip', 'aria-hidden': 'true' }) : null),
      h('button', { class: 'avatar', 'aria-label': st.loggedIn ? t('head.meIn', { name: LA.loc(st.user.name) }) : t('head.meOut'), 'data-k': 'hd-me', onclick: () => M.go('settings') },
        st.loggedIn ? LA.loc(st.user.initial) : icon('user', 22))
    ];
  };
  function todayKicker(phase) { return fmt.dateLong(LA.nowMs()) + ' · ' + t('phase.' + phase); }
  M.tzBadges = function (a, b) {
    if (a.tz === LA.TZ) return;
    const o = LA.nextOcc(a);
    b.append(UI.badge(t('badge.otherTz', { zone: fmt.zone(a.tz), time: o ? fmt.msTime(o.ms) : '—', here: fmt.zone(LA.TZ) }), 'tz', icon('globe', 14)));
    const ch = LA.dstChange(a.tz, 14);
    if (ch) b.append(UI.badge(t(ch.deltaMin < 0 ? 'badge.dstEnd' : 'badge.dstStart', { date: fmt.shortDate(ch.ms) }), 'warn', icon('clock', 14)));
  };

  /* ---------- 오늘 ---------- */
  M.nextArmed = function () {
    let best = null;
    S().alarms.forEach((a) => {
      if (!LA.armed(a)) return;
      const o = LA.nextOcc(a);
      if (o && (!best || o.ms < best.occ.ms)) best = { a, occ: o };
    });
    return best;
  };
  const READY_KEYS = ['exact', 'notif', 'fullscreen', 'volume', 'battery', 'dnd'];
  M.READY_KEYS = READY_KEYS;
  LA.SCREENS.today = function (phase) {
    const st = S(), ui = U();
    const root = h('div', { class: 'scr tabbed' });
    root.append(UI.appHead(todayKicker(phase), t('today.title'), M.headActs()));
    if (!st.alarms.length) {
      const d = UI.dial24({ nowMin: UI.nowMinLocal(), targetMin: UI.nowMinLocal(), showArc: false });
      root.append(h('section', { class: 'empty' },
        h('div', { class: 'dial', style: { width: '220px', height: '220px' } }, d.svg,
          h('div', { class: 'dial-center' }, UI.big() ? null : h('span', { class: 'k' }, t('today.now')), UI.bigTime(...hmNow(), { class: 'tm thin tm-md' }))),
        h('h2', null, t('empty.title')),
        h('p', null, t('empty.body')),
        h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'empty-add', onclick: () => M.go('edit', {}) }, icon('plus'), t('empty.cta'))));
      return root;
    }
    root.append(hero(M.nextArmed()));
    const issues = LA.readyIssues();
    // 사용자 결정 2026-11-29: 확인할 것이 있을 때만 띄운다. 모두 준비되면 머리의 방패(문제 있으면 점)가 진입점이고 1분 시험 울림도 그 시트에 있다.
    if (issues.length) root.append(h('button', { class: 'ready-strip glass' + (issues.length ? ' issue' : ''), 'data-k': 'ready-strip', onclick: () => M.sheet('readiness') },
      h('span', { class: 'lead', 'aria-hidden': 'true' }, icon(issues.length ? 'alert' : 'shield', 20)),
      h('span', { class: 'grow' }, issues.length ? t('ready.stripIssue', { n: issues.length }) : t('ready.stripOk'),
        h('span', null, issues.length ? issues.map((k) => t('ready.' + k)).join(', ') + ' — ' + t('ready.tapFix') : t('ready.stripOkSub'))),
      icon('chev', 20)));
    root.append(h('div', { class: 'section' }, UI.seg(t('today.filter'), [{ v: 'all', label: t('filter.all') }, { v: 'personal', label: t('filter.personal') }, { v: 'group', label: t('filter.group') }], ui.filter,
      (v) => { ui.filter = v; rerender(); }, 'flt')));
    const list = st.alarms.filter((a) => ui.filter === 'all' || a.kind === ui.filter)
      .map((a) => ({ a, o: LA.nextOcc(a) }))
      .sort((x, y) => (LA.armed(y.a) - LA.armed(x.a)) || ((x.o ? x.o.ms : 9e15) - (y.o ? y.o.ms : 9e15)));
    const wrap = h('section', { class: 'alist', 'aria-label': t('today.list') });
    list.forEach(({ a }) => wrap.append(alarmCard(a)));
    if (!list.length) wrap.append(h('p', { class: 'muted center pad' }, t('today.noneOfKind')));
    root.append(wrap);
    return root;
  };
  function hmNow() { const z = LA.zoned(LA.TZ, LA.nowMs()); return [z.h, z.mi]; }
  function hero(nx) {
    const sec = h('section', { class: 'hero', 'aria-labelledby': 'hero-k' });
    const big = UI.big();
    if (!nx) {
      const d = UI.dial24({ nowMin: UI.nowMinLocal(), targetMin: UI.nowMinLocal(), showArc: false });
      sec.append(h('p', { class: 'hero-k', id: 'hero-k' }, t('hero.next')),
        h('div', { class: 'dial', style: { width: '232px', height: '232px' } }, d.svg, h('div', { class: 'dial-center' }, h('span', { class: 'tm thin tm-md' }, t('hero.none')))),
        h('p', { class: 'hero-rm' }, t('hero.noneSub')));
      return sec;
    }
    const { a, occ } = nx;
    const tz = LA.zoned(LA.TZ, occ.ms);
    const targetMin = tz.h * 60 + tz.mi;
    const within = occ.ms - LA.nowMs() < 86400000;
    const size = big ? 212 : 244;
    const d = UI.dial24({ nowMin: UI.nowMinLocal(), targetMin, showArc: within });
    const kText = occ.snoozed ? t('hero.snoozed') : t('hero.nextOn', { day: fmt.date(occ.ms) });
    const tm = UI.bigTime(tz.h, tz.mi, { 'aria-label': fmt.spoken(tz.h, tz.mi) });
    const center = big ? h('div', { class: 'dial-center' }, tm)
      : h('div', { class: 'dial-center' }, h('span', { class: 'k', id: 'hero-k' }, kText), tm, h('span', { class: 'rm' }, fmt.remain(occ.ms)));
    if (big) sec.append(h('p', { class: 'hero-k', id: 'hero-k' }, kText));
    sec.append(h('div', { class: 'dial', style: { width: size + 'px', height: size + 'px' } }, d.svg, center));
    if (big) sec.append(h('p', { class: 'hero-rm' }, fmt.remain(occ.ms)));
    sec.append(h('p', { class: 'hname' }, alarmName(a)));
    const b = h('div', { class: 'badges' });
    b.append(a.kind === 'group' ? UI.badge(t('badge.groupOf', { name: groupName(a) }), 'group') : UI.badge(t('badge.personal'), null));
    b.append(UI.badge(deviceSummary(a), null));
    const sum = LA.applySummary(a);
    if (a.draftError) b.append(UI.badge(t('badge.draftRejected'), 'danger'));
    else if (a.draftDef) b.append(UI.badge(t('badge.draftDef', { time: fmt.time(a.draftDef.draft.hour, a.draftDef.draft.minute) }), 'warn', icon('sync', 14)));
    if (sum === 'queued') b.append(UI.badge(t('badge.syncWait'), 'warn'));
    if (sum === 'failed') b.append(UI.badge(t('badge.applyFail'), 'danger'));
    M.stateBadges(a, b, sum);
    if (a.remoteUnconfirmed) b.append(UI.badge(t('badge.remoteUnconfirmed'), 'warn'));
    M.tzBadges(a, b);
    sec.append(b);
    if (occ.snoozed) {
      sec.append(h('div', { class: 'snz' },
        h('span', { class: 'muted small' }, t('hero.snzLine', { n: a.occ.count, time: fmt.msTime(occ.ms) })),
        h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'ring-again', onclick: () => M.ring(a.id) }, icon('bell', 20), t('hero.ringAgain'))));
    }
    return sec;
  }
  function deviceSummary(a) {
    const n = LA.alarmDevices(a).length;
    return n > 1 ? t('badge.myDevices', { n }) : t('badge.thisDevice');
  }
  function alarmCard(a) {
    const armed = LA.armed(a);
    const g = a.kind === 'group' ? LA.group(a.groupId) : null;
    const card = h('article', { class: 'acard glass' + (armed ? '' : ' is-off'), 'data-id': a.id });
    const b = h('span', { class: 'badges' });
    if (g) b.append(UI.badge(LA.loc(g.name), 'group'));
    if (!a.enabled) b.append(UI.badge(t('badge.off'), 'off'));
    else if (g && !a.participating) b.append(UI.badge(t('badge.notJoined'), 'off'));
    if (a.occ && a.occ.state === 'snoozed' && a.occ.until > LA.nowMs()) b.append(UI.badge(t('badge.snoozing', { time: fmt.msTime(a.occ.until) }), 'warn'));
    const sum = LA.applySummary(a);
    if (a.draftError) b.append(UI.badge(t('badge.draftRejected'), 'danger'));
    else if (a.draftOnly) b.append(UI.badge(t('badge.draftNew'), 'warn', icon('wifiOff', 14)));
    else if (a.draftDef) b.append(UI.badge(t('badge.draftDef', { time: fmt.time(a.draftDef.draft.hour, a.draftDef.draft.minute) }), 'warn', icon('sync', 14)));
    if (sum === 'queued' && !a.draftOnly) b.append(UI.badge(t('badge.syncWait'), 'warn'));
    if (sum === 'failed') b.append(UI.badge(t('badge.applyFail'), 'danger'));
    M.stateBadges(a, b, sum);
    if (a.remoteUnconfirmed) b.append(UI.badge(t('badge.remoteUnconfirmed'), 'warn'));
    M.tzBadges(a, b);
    const main = h('button', { class: 'acard-main', 'data-k': 'row-' + a.id, onclick: () => M.go('edit', { id: a.id }),
      'aria-label': t('card.a11y', { time: fmt.spoken(a.hour, a.minute), name: alarmName(a), days: fmt.days(a.days), state: armed ? '' : t('card.a11yOff') }) },
      UI.bigTime(a.hour, a.minute, { 'data-vt-time': a.id }),
      h('span', { class: 'nm' }, alarmName(a), h('span', { class: 'muted' }, ' · ' + fmt.days(a.days))),
      b.childNodes.length ? b : null);
    const on = g ? a.participating && a.enabled : a.enabled;
    card.append(main, UI.sw(on, alarmName(a) + ' ' + t(g ? 'sw.join' : 'sw.on'), (v) => M.toggleAlarm(a.id, v), { k: 'sw-' + a.id, disabled: g && !a.enabled }));
    return card;
  }
  M.toggleAlarm = function (id, v) {
    const a = LA.alarm(id);
    if (!a) return;
    const prev = a.kind === 'group' ? a.participating : a.enabled;
    const undo = { label: t('snack.undo'), fn: () => M.toggleAlarm(id, prev) };
    if (a.kind === 'group') {
      a.participating = v;
      const revoked = v ? 0 : M.optOutRevoke(a);
      M.markSync(a);
      save();
      M.toast(v ? t('toast.joined') : t(revoked ? 'toast.unjoinedRevoked' : 'toast.unjoined'), undo);
    } else {
      a.enabled = v;
      if (!v) a.occ = { state: 'idle', count: 0, until: 0 };
      M.markSync(a);
      save();
      const o = v && LA.nextOcc(a);
      M.toast(v ? t('toast.onIn', { when: fmt.remain(o.ms) }) : t('toast.off'), undo);
    }
  };
  /* 동기화 시연: 이 기기는 바로 예약(단말 권위), 다른 기기는 서버 저장 → 전달됨 → 적용됨. 오프라인이면 저장 대기.
     최근 RECENT_MIN분 안에 연결된 기기만 곧 적용된다고 본다(저장 결과 화면 판정과 같은 기준) */
  const RECENT_MIN = 60;
  M.lagging = (a, d) => !d.current && ((a.apply || {})[d.id] === 'queued' || !(d.seenMin < RECENT_MIN));
  // 그룹 알람의 최신 변경이 아직 닿지 않은 내 기기(대기·오래 연결되지 않음). 결과 화면은 기기별 1회, 그 뒤에는 카드 배지
  M.lagDevices = (a) => (a.kind === 'group' && LA.armed(a) && S().loggedIn ? LA.alarmDevices(a).filter((d) => M.lagging(a, d) && (a.apply || {})[d.id] !== 'applied') : []);
  M.stateBadges = function (a, b, sum) {
    const lag = sum === 'queued' || sum === 'failed' ? [] : M.lagDevices(a);
    if (lag.length) b.append(UI.badge(t('badge.lagging', { n: lag.length }), 'warn'));
    if ((a.consentRejected || []).length) b.append(UI.badge(t('badge.consentRejected'), 'warn'));
  };
  M.markSync = function (a) {
    const st = S();
    if (!st.loggedIn || a.owner === 'local') return;
    a.apply = a.apply || {};
    const devs = st.devices.filter((d) => !d.web && d.receive);
    devs.forEach((d) => { a.apply[d.id] = d.current ? 'applied' : st.online ? 'saved' : 'queued'; });
    if (!st.online) return;
    const step = (state, ms, pred) => setTimeout(() => {
      if (!S().online) return;
      devs.forEach((d) => { if (!d.current && pred(d)) a.apply[d.id] = state; });
      save(); rerender();
    }, ms);
    step('delivered', 900, (d) => d.seenMin < 60 * 24);
    step('applied', 1900, (d) => d.seenMin < RECENT_MIN);
  };

  /* ---------- 알람 편집 ---------- */
  let dialMem = null;
  const D = LA.model;
  function startDraft(id) {
    const a = id && LA.alarm(id);
    const d = a ? JSON.parse(JSON.stringify(a)) : LA.newAlarm({ owner: S().loggedIn ? 'account' : 'local', tz: S().settings.tz });
    if (a) {
      const pending = D.begin(a);
      Object.assign(d, pending.draft, { _baseDef: pending.baseDef, _baseRev: pending.baseRev });
    }
    d._isNew = !a;
    d._orig = JSON.stringify(Object.assign({}, d, { _orig: null }));
    U().draft = d;
  }
  function draftDirty() {
    const d = U().draft;
    if (!d) return false;
    return d._orig !== JSON.stringify(Object.assign({}, d, { _orig: null }));
  }
  M.draftDirty = draftDirty;
  M.draftPhase = function () { const d = U().draft; return d ? LA.phaseOf(d.hour) : 'dawn'; };
  LA.SCREENS.edit = function () {
    const ui = U(), d = ui.draft, st = S();
    if (!d) return LA.SCREENS.today(LA.phaseOf(LA.zoned(LA.TZ, LA.nowMs()).h));
    const canDef = d._isNew || LA.canEditDef(d);
    const isGroup = d.kind === 'group';
    const root = h('div', { class: 'scr' });
    root.append(UI.subbar(t(d._isNew ? 'edit.titleNew' : 'edit.title'),
      UI.iconBtn('close', t('a11y.close'), () => M.systemBack(), 'ed-close'),
      h('button', { class: 'btn btn-primary btn-sm', 'data-k': 'ed-save', onclick: saveDraft }, t('common.save'))));

    const saved = d._isNew ? null : LA.alarm(d.id);
    if (saved && (saved.draftDef || (saved.draftOnly && saved.draftError))) {
      // 거절된 초안은 ‘연결될 때까지’ 문구 대신 거절 사유를 보이고, 보관한 초안을 버릴 수 있게 한다(신규 초안은 이 기기에서 삭제)
      const drop = () => {
        if (saved.draftOnly) { st.alarms = st.alarms.filter((x) => x.id !== saved.id); save(); ui.draft = null; ui.route = { name: 'today' }; ui.stack = []; rerender(); M.toast(t('draft.droppedNew')); return; }
        saved.draftDef = null; saved.draftError = null; save(); ui.draft = null; startDraft(saved.id); rerender(); M.toast(t('draft.dropped'));
      };
      const keep = saved.draftOnly ? t('draft.resNewSubRejected') : t('draft.resKeepRejected', { time: fmt.time(saved.hour, saved.minute), rev: saved.revision });
      root.append(h('div', { class: 'note glass draft-note' }, icon('sync', 20), h('span', null, saved.draftError ? t('draft.rejected') + ' ' + keep : [h('b', null, t('draft.editingB')),
        t('draft.editing', { time: fmt.time(saved.hour, saved.minute), rev: saved.revision })]),
      h('button', { class: 'btn btn-text btn-inline', 'data-k': 'ed-drop-draft', onclick: drop }, t('draft.drop'))));
    } else if (!st.online && isGroup && canDef) {
      root.append(h('div', { class: 'note glass draft-note' }, icon('wifiOff', 20), h('span', null, h('b', null, t('draft.offlineB')), t('draft.offline'))));
    }
    // 시각: 다이얼(끌기·관성·키보드 화살표) ⇄ 숫자 직접 입력(M3 time picker의 키보드 전환)
    const kb = ui.timeInput === 'keyboard';
    const sec = h('section', { class: 'edit-time' + (kb ? ' kb' : '') });
    const phaseEl = h('p', { class: 'phase' }, '');
    const toggle = h('button', { class: 'icon-btn mode-btn', 'data-k': 'ed-mode', 'aria-label': t(kb ? 'edit.toDial' : 'edit.toKeyboard'),
      onclick: () => { ui.timeInput = kb ? 'dial' : 'keyboard'; rerender(); } }, icon(kb ? 'dialMode' : 'keyboard'));
    if (!kb) {
      const dialEl = buildDial(d, canDef, phaseEl);
      sec.append(dialEl);
    }
    sec.append(phaseEl);
    if (canDef) sec.append(h('div', { class: 'time-entry' }, toggle, timeFields(d, kb)));
    else sec.append(h('div', { class: 'note glass', style: { 'margin-top': '16px' } }, icon('lock', 20),
      h('span', null, h('b', null, t('edit.lockedB')), t('edit.locked'))));
    root.append(sec);
    phaseEl.textContent = t('phase.desc.' + LA.phaseOf(d.hour));
    if (kb) LA.app.setSky(LA.phaseOf(d.hour), null);

    // 요일
    const daysSec = h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('edit.repeat')), h('span', { class: 'muted' }, fmt.days(d.days))));
    const dayRow = h('div', { class: 'days', role: 'group', 'aria-label': t('edit.repeatDays') });
    fmt.weekOrder().forEach((i) => {
      const on = d.days.indexOf(i) >= 0;
      dayRow.append(h('button', { class: 'day', 'aria-pressed': on ? 'true' : 'false', 'aria-label': fmt.dowFull(i), disabled: !canDef, 'data-k': 'day-' + i,
        onclick: () => { d.days = on ? d.days.filter((x) => x !== i) : d.days.concat(i); rerender(); } }, fmt.dow(i)));
    });
    daysSec.append(dayRow);
    if (canDef) {
      const pre = h('div', { class: 'chips', style: { 'margin-top': '10px' } });
      [['every', [0, 1, 2, 3, 4, 5, 6]], ['weekdays', [1, 2, 3, 4, 5]], ['weekend', [0, 6]], ['once', []]].forEach(([k, v]) => {
        const on = d.days.slice().sort().join() === v.slice().sort().join();
        pre.append(h('button', { class: 'chip', 'aria-pressed': on ? 'true' : 'false', 'data-k': 'pre-' + k, onclick: () => { d.days = v.slice(); rerender(); } }, t('days.' + k)));
      });
      daysSec.append(pre);
    }
    root.append(daysSec);

    // 이름·시간대
    root.append(h('section', { class: 'section' }, h('label', { class: 'lbl', for: 'ed-name' }, t('edit.name')),
      h('input', { class: 'field', id: 'ed-name', 'data-k': 'ed-name', maxlength: '40', placeholder: t('edit.namePh'), value: LA.loc(d.name), disabled: !canDef, autocomplete: 'off',
        oninput: (e) => { d.name = e.target.value; } }),
      h('button', { class: 'row row-btn glass tz-row', 'data-k': 'ed-tz', disabled: !canDef, onclick: () => M.sheet('tz', { target: 'draft' }) },
        icon('tz', 22), h('span', { class: 'grow' }, h('span', { class: 't1' }, t('edit.tz')), h('span', { class: 't2' }, fmt.zoneLong(d.tz))), icon('chev', 20))));

    // 종류
    const kindSec = h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('edit.who'))));
    const groupsAdmin = st.groups.filter((g) => g.role === 'owner' || g.role === 'admin');
    const groupWhy = !st.loggedIn ? t('edit.groupNeedLogin') : !groupsAdmin.length ? t('edit.groupNoAdmin') : null;
    const fixed = t('edit.kindFixed');
    kindSec.append(UI.seg(t('edit.kind'), [{ v: 'personal', label: t('filter.personal'), disabled: !d._isNew && d.kind !== 'personal', why: fixed },
      { v: 'group', label: t('filter.group'), disabled: !d._isNew || !!groupWhy, why: !d._isNew ? fixed : groupWhy }], d.kind,
    (v) => {
      d.kind = v;
      if (v === 'group') { d.groupId = d.groupId || groupsAdmin[0].id; d.participating = false; d.owner = 'group'; }
      else { d.groupId = null; d.participating = true; d.owner = st.loggedIn ? 'account' : 'local'; d.dismissScope = 'self'; d.snoozeScope = 'self'; d.allowRemoteDismiss = false; d.allowRemoteSnooze = false; }
      rerender();
    }, 'kind'));
    if (groupWhy && d._isNew) {
      kindSec.append(h('p', { class: 'muted small hint' }, groupWhy),
        !st.loggedIn ? h('button', { class: 'btn btn-text', 'data-k': 'ed-login', onclick: () => M.sheet('google', { then: 'edit' }) }, t('common.startAccount')) : '');
    }
    if (isGroup && d._isNew) {
      const gc = h('div', { class: 'chips', role: 'radiogroup', 'aria-label': t('edit.pickGroup'), style: { 'margin-top': '10px' } });
      groupsAdmin.forEach((g) => gc.append(h('button', { class: 'chip', role: 'radio', 'aria-checked': d.groupId === g.id ? 'true' : 'false', 'data-k': 'gpick-' + g.id,
        tabindex: d.groupId === g.id ? '0' : '-1', onclick: () => { d.groupId = g.id; rerender(); }, onkeydown: (e) => UI.radioKeys(e, gc) }, LA.loc(g.name))));
      kindSec.append(gc, h('p', { class: 'muted small hint' }, t('edit.groupHint')));
    } else if (isGroup) {
      kindSec.append(h('p', { class: 'muted small hint' }, t('edit.groupRev', { name: groupName(d), rev: d.revision })));
    }
    root.append(kindSec);

    // 다음 울림 미리보기(알람 시간대 → 이 기기 시간대 환산, DST 표시)
    const occs = LA.nextOccs(Object.assign({}, d, { occ: null }), 3);
    const prev = h('div', { class: 'card glass' });
    occs.forEach((o) => prev.append(h('div', { class: 'occ-row' }, h('span', { class: 'num' }, fmt.date(o.ms) + ' ' + fmt.msTime(o.ms)),
      h('span', { class: 'r' }, o.kind === 'gap' ? t('dst.gapRow') : o.kind === 'overlap' ? t('dst.overlapRow') : fmt.remain(o.ms)))));
    if (!occs.length) prev.append(h('p', { class: 'desc' }, t('edit.noDays')));
    const ch = LA.dstChange(d.tz, 14);
    if (ch) {
      const after = LA.nextOccs(Object.assign({}, d, { occ: null }), 12).find((o) => o.ms > ch.ms);
      prev.append(h('div', { class: 'dst-note' }, icon('clock', 18), h('span', null,
        t(ch.deltaMin < 0 ? 'dst.endNote' : 'dst.startNote', { zone: fmt.zone(d.tz), date: fmt.shortDate(ch.ms) }) +
        (after && d.tz !== LA.TZ ? ' ' + t('dst.after', { date: fmt.shortDate(after.ms), time: fmt.msTime(after.ms), here: fmt.zone(LA.TZ) }) : ''))));
    }
    if (d.tz !== LA.TZ) prev.append(h('p', { class: 'desc', style: { 'margin-top': '8px' } }, t('edit.tzConv', { zone: fmt.zone(d.tz), time: fmt.time(d.hour, d.minute), here: fmt.zone(LA.TZ) })));
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('edit.next')), h('span', { class: 'muted' }, fmt.zone(d.tz))), prev));

    // 소리·스누즈
    const snd = h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('edit.how')), h('span', { class: 'muted' }, t('edit.mine'))));
    snd.append(UI.seg(t('edit.sound'), [{ v: 'both', label: t('sound.both') }, { v: 'sound', label: t('sound.sound') }, { v: 'vibrate', label: t('sound.vibrate') }], d.sound, (v) => { d.sound = v; rerender(); }, 'snd'));
    snd.append(h('div', { style: { height: '10px' } }), UI.seg(t('edit.snoozeGap'), [5, 10, 15].map((v) => ({ v, label: t('common.min', { n: v }) })), d.snoozeMin, (v) => { d.snoozeMin = v; rerender(); }, 'snzmin'));
    snd.append(h('p', { class: 'muted small hint' }, t('edit.snoozeRule')));
    root.append(snd);

    if (isGroup) root.append(groupScopeSection(d));
    else root.append(h('section', { class: 'section' }, h('div', { class: 'note glass' }, icon('phone', 20), h('span', null, h('b', null, t('edit.personalScopeB')), t('edit.personalScope')))));

    // 울릴 기기와 기기별 적용 상태(Linear 차용: 저장 대기 → 서버 저장 → 전달됨 → 적용됨, 실패)
    const base = d._isNew ? null : LA.alarm(d.id);
    const devs = LA.alarmDevices(d);
    const dl = h('div', { class: 'list glass' });
    devs.forEach((x) => {
      const state = base ? LA.applyOf(base, x) : x.current ? 'applied' : 'queued';
      dl.append(UI.listRow(x.kind === 'tablet' ? 'tablet' : 'phone', x.name + (x.current ? ' · ' + t('dev.this') : ''),
        x.current && !base ? t('edit.devOnSave') : (t('st.' + state) + (base && x.rev && state === 'applied' ? ' · rev ' + base.revision : '')),
        h('span', { class: 'st-wrap' }, UI.statusIcon(state, { key: 'ed-' + d.id + '-' + x.id })), { 'data-dev': x.id }));
      if (state === 'failed') dl.append(h('div', { class: 'row sub-row' }, h('span', { class: 'grow t2' }, t('st.failedWhy')),
        h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'resend-' + x.id, onclick: () => { base.apply[x.id] = 'saved'; save(); rerender(); setTimeout(() => { base.apply[x.id] = 'delivered'; rerender(); }, 800); setTimeout(() => { base.apply[x.id] = 'applied'; save(); rerender(); }, 1700); } }, icon('send', 18), t('st.resend'))));
    });
    if (st.loggedIn && st.devices.some((x) => x.web)) dl.append(UI.listRow('globe', t('dev.webName'), t('dev.webNever')));
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('edit.devices')), h('span', { class: 'muted' }, t('st.notRing'))), dl));

    if (!d._isNew && canDef) {
      root.append(h('div', { class: 'section center' }, h('button', { class: 'btn btn-danger', 'data-k': 'ed-del', onclick: () => { if (M.needsOnlineDelete(saved) && !M.requireOnline('offline.groupDelete')) return; M.dialog('deleteAlarm', { id: d.id }); } }, icon('trash', 20), t('edit.delete'))));
    }
    return root;
  };
  function buildDial(d, canDef, phaseEl) {
    const big = UI.big();
    const nm = UI.nowMinLocal();
    const tmin = d.hour * 60 + d.minute;
    const dl = UI.dial24({ nowMin: nm, targetMin: tmin, showArc: true, handle: canDef });
    const tmEl = UI.bigTime(d.hour, d.minute, { 'data-vt-time': d.id });
    const rmEl = h('span', { class: 'rm' }, '');
    let lastMin = tmin;
    const center = h('div', { class: 'dial-center' }, big ? null : h('span', { class: 'k' }, t('edit.ringAt')), tmEl, big ? null : rmEl);
    const size = big ? 236 : 280;
    const dialEl = h('div', { class: 'dial', style: { width: size + 'px', height: size + 'px' }, role: canDef ? 'slider' : 'img', tabindex: canDef ? '0' : null, 'data-k': 'ed-dial',
      'data-vt-dial': d._isNew ? 'new' : null,
      'aria-label': canDef ? t('edit.dialA11y') : t('edit.ringAt') + ' ' + fmt.spoken(d.hour, d.minute),
      'aria-valuemin': canDef ? '0' : null, 'aria-valuemax': canDef ? '1435' : null }, dl.svg, center);
    const wrapEl = h('div', { class: 'edit-dial-wrap' }, dialEl, big ? rmEl : null);
    /* vis: 손잡이·호만 그릴 실수 분(관성·보간 중). 하늘은 움직인 방향(시계/반시계)의 경로로 바뀐다 */
    function refresh(full, vis) {
      const cur = center.querySelector('.tm');
      if (cur) cur.replaceWith(UI.bigTime(d.hour, d.minute, { 'data-vt-time': d.id }));
      const o = LA.nextOcc(Object.assign({}, d, { occ: null }));
      rmEl.textContent = o ? t('edit.ringsIn', { when: fmt.remain(o.ms) }) : '';
      const ph = LA.phaseOf(d.hour);
      phaseEl.textContent = t('phase.desc.' + ph);
      dl.update(vis != null ? vis : d.hour * 60 + d.minute, true);
      dialEl.setAttribute('aria-valuenow', String(d.hour * 60 + d.minute));
      dialEl.setAttribute('aria-valuetext', fmt.spoken(d.hour, d.minute));
      const curMin = d.hour * 60 + d.minute;
      const delta = ((curMin - lastMin + 720 + 1440) % 1440) - 720;
      lastMin = curMin;
      LA.app.setSky(ph, delta ? { dir: delta > 0 ? 1 : -1 } : null);
      if (full) rerender();
    }
    if (canDef) {
      const wrap = (m) => ((m % 1440) + 1440) % 1440;
      const setMin = (m, full, track, vis) => {
        m = wrap(Math.round(m)); d.hour = Math.floor(m / 60); d.minute = m % 60;
        if (track) dialMem = { id: d.id, min: m };
        refresh(full, vis != null ? wrap(vis) : null);
      };
      const rawMin = (e) => {
        const r = dialEl.getBoundingClientRect();
        const x = e.clientX - (r.left + r.width / 2), y = e.clientY - (r.top + r.height / 2);
        let ang = Math.atan2(y, x) + Math.PI / 2; if (ang < 0) ang += Math.PI * 2;
        return (ang / (Math.PI * 2)) * 1440;
      };
      let dragging = false, samples = [], spin = null;
      const move = (e) => {
        const m = rawMin(e);
        const ref = samples.length ? samples[samples.length - 1].m : m;
        samples.push({ t: e.timeStamp, m: m + Math.round((ref - m) / 1440) * 1440 });
        if (samples.length > 8) samples.shift();
        setMin(Math.round(m / 5) * 5, false, true);
      };
      dialEl.addEventListener('pointerdown', (e) => {
        if (spin) { spin.cancel(); spin = null; }
        dragging = true; samples = []; dialEl.setPointerCapture(e.pointerId); move(e);
      });
      dialEl.addEventListener('pointermove', (e) => { if (dragging) move(e); });
      const end = (e) => {
        if (!dragging) return;
        dragging = false;
        const rec = samples.filter((p) => e.timeStamp - p.t < 100);
        let v = 0;
        if (rec.length >= 2) { const a0 = rec[0], a1 = rec[rec.length - 1]; if (a1.t > a0.t) v = (a1.m - a0.m) / (a1.t - a0.t); }
        if (e.type === 'pointerup' && Math.abs(v) > 0.12 && !LA.motion.reduced()) {
          spin = LA.motion.decay({ from: samples[samples.length - 1].m, v, max: 240, snap: (x) => Math.round(x / 5) * 5,
            onFrame: (x) => { if (!dialEl.isConnected) { if (spin) spin.cancel(); return; } setMin(Math.round(x / 5) * 5, false, true, x); },
            onEnd: (x) => { spin = null; if (dialEl.isConnected) setMin(Math.round(x / 5) * 5, true, true); } });
          return;
        }
        rerender();
      };
      dialEl.addEventListener('pointerup', end);
      dialEl.addEventListener('pointercancel', end);
      dialEl.addEventListener('keydown', (e) => {
        const cur = d.hour * 60 + d.minute;
        const step = { ArrowRight: 5, ArrowUp: 5, ArrowLeft: -5, ArrowDown: -5, PageUp: 60, PageDown: -60 }[e.key];
        if (step) { e.preventDefault(); if (spin) { spin.cancel(); spin = null; } setMin(cur + step, true); }
      });
    }
    refresh(false);
    const prevMin = dialMem && dialMem.id === d.id ? dialMem.min : null;
    dialMem = { id: d.id, min: tmin };
    if (prevMin != null && prevMin !== tmin) {
      const diff = ((tmin - prevMin + 720 + 1440) % 1440) - 720;
      LA.motion.tween(tmin - diff, tmin, 300, (m) => dl.update(((m % 1440) + 1440) % 1440, true));
    }
    return wrapEl;
  }
  /* 숫자 직접 입력: 다이얼 모드에서는 ▲▼ + 칸, 키보드 모드에서는 큰 시:분 칸(M3 TimeInput). 12시간제면 오전/오후 */
  function timeFields(d, kb) {
    const h12 = LA.h12();
    const pm = d.hour >= 12;
    const hv = h12 ? (d.hour % 12) || 12 : d.hour;
    const setHour = (v) => { d.hour = h12 ? (v % 12) + (pm ? 12 : 0) : v; rerender(); };
    const field = (unit, val, min, max, set, k) => {
      const inp = h('input', { type: 'text', inputmode: 'numeric', pattern: '[0-9]*', maxlength: '2', value: LA.pad(val), 'aria-label': t('edit.unit.' + unit) + ' (' + min + '–' + max + ')',
        class: 'thin num tfield', 'data-k': 'st-' + k, id: 'tf-' + k,
        onchange: (e) => { let v = parseInt(e.target.value, 10); if (isNaN(v)) v = val; v = Math.max(min, Math.min(max, v)); set(v); },
        onkeydown: (e) => { if (e.key === 'ArrowUp' || e.key === 'ArrowDown') { e.preventDefault(); const n = val + (e.key === 'ArrowUp' ? 1 : -1); set(n > max ? min : n < min ? max : n); } } });
      if (kb) return h('label', { class: 'tf-big glass' }, inp, h('span', { class: 'unit' }, t('edit.unit.' + unit)));
      return h('div', { class: 'stepper glass' },
        UI.iconBtn('minus', t('edit.dec', { unit: t('edit.unit.' + unit) }), () => set(val - 1 < min ? max : val - 1), 'st-' + k + '-m'),
        inp, h('span', { class: 'unit', 'aria-hidden': 'true' }, t('edit.unit.' + unit)),
        UI.iconBtn('plus', t('edit.inc', { unit: t('edit.unit.' + unit) }), () => set(val + 1 > max ? min : val + 1), 'st-' + k + '-p'));
    };
    const box = h('div', { class: 'steppers' + (kb ? ' big' : '') },
      field('h', hv, h12 ? 1 : 0, h12 ? 12 : 23, setHour, 'h'), kb ? h('span', { class: 'colon thin', 'aria-hidden': 'true' }, ':') : null,
      field('m', d.minute, 0, 59, (v) => { d.minute = v; rerender(); }, 'm'));
    if (h12) box.append(UI.seg(t('edit.ampm'), [{ v: 'am', label: t('time.am') }, { v: 'pm', label: t('time.pm') }], pm ? 'pm' : 'am',
      (v) => { d.hour = (d.hour % 12) + (v === 'pm' ? 12 : 0); rerender(); }, 'ampm'));
    return box;
  }
  function groupScopeSection(d) {
    const sec = h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('edit.groupMine')), h('span', { class: 'muted' }, t('edit.onlyMe'))));
    const card = h('div', { class: 'card glass' });
    card.append(h('div', { class: 'opt' },
      h('div', { class: 'grow' }, h('div', { class: 't1' }, t('edit.join')), h('div', { class: 't2' }, t('edit.joinSub'))),
      UI.sw(d.participating, t('edit.join'), (v) => { d.participating = v; rerender(); }, { k: 'ed-part' })));
    const cur = !d._isNew && LA.alarm(d.id);
    if (!d.participating && cur && (cur.allowRemoteDismiss || cur.allowRemoteSnooze)) card.append(h('p', { class: 'small muted', style: { margin: '8px 0 0' }, 'data-k': 'ed-part-note' }, t('edit.optOutRevokes')));
    sec.append(card);
    const sc = h('div', { class: 'card glass', style: { 'margin-top': '12px' } });
    sc.append(h('h3', null, t('scope.title')), h('p', { class: 'desc' }, t('scope.desc')));
    const blk = (key, consentKey, what) => {
      const can = d[consentKey];
      const why = t('scope.needConsent', { what: t('act.' + what) });
      const descId = 'why-' + key;
      return h('div', { class: 'scope-blk' }, h('div', { class: 't1' }, t('scope.' + what)),
        UI.seg(t('scope.' + what), [{ v: 'self', label: t('scope.selfShort') }, { v: 'group', label: t('scope.groupShort'), disabled: !can, why, desc: can ? null : descId }], d[key],
          (v) => { d[key] = v; rerender(); }, 'sc-' + key),
        h('p', { class: 't2', id: descId }, can ? (d[key] === 'group' ? t('scope.groupMeans') : t('scope.selfMeans')) : why));
    };
    sc.append(blk('dismissScope', 'allowRemoteDismiss', 'dismiss'), blk('snoozeScope', 'allowRemoteSnooze', 'snooze'));
    sec.append(sc);
    const cc = h('div', { class: 'card glass', style: { 'margin-top': '12px' } });
    cc.append(h('h3', null, t('consent.title')), h('p', { class: 'desc' }, t('consent.desc')));
    const base = d._isNew ? null : LA.alarm(d.id);
    const stateLine = (type, allowed) => {
      const pend = base ? (S().remoteEffects || []).filter((e) => e.alarmId === base.id && e.type === type && e.status === 'pending').length : 0;
      const rv = base && base.revoke && base.revoke[type];
      // 거절 뒤 다시 켠 상태면 거절 문구 대신 다음 동작을 알린다
      if (base && base.consentRejected && base.consentRejected.indexOf(type) >= 0) return h('p', { class: 'consent-state' }, t(allowed ? 'consent.retry' : 'consent.casRejected'));
      if (allowed && base && base.consentPending && base.consentPending[type]) return h('p', { class: 'consent-state' }, t('consent.provisional'));
      if (allowed && pend) return h('p', { class: 'consent-state', 'data-k': 'cst-' + type }, icon('info', 16), t('consent.pendingLine', { n: pend, what: t('act.' + type) }));
      if (!allowed && rv) {
        return h('div', { class: 'consent-state revoked', 'data-k': 'cst-' + type },
          h('p', null, icon('shield', 16), t('consent.revokedLine', { what: t('act.' + type), n: rv.voided })),
          h('p', null, UI.statusIcon(rv.server, { label: false, key: 'rv-' + base.id + '-' + type }), t('consent.revokeSync.' + rv.server)));
      }
      return null;
    };
    cc.append(h('div', { class: 'opt' }, h('div', { class: 'grow' }, h('div', { class: 't1' }, t('consent.dismiss')), h('div', { class: 't2' }, t('consent.dismissSub'))),
      UI.sw(d.allowRemoteDismiss, t('consent.dismissA11y'), (v) => consentChange(d, 'dismiss', v), { k: 'ed-rd' })), stateLine('dismiss', d.allowRemoteDismiss) || '');
    cc.append(h('div', { class: 'opt' }, h('div', { class: 'grow' }, h('div', { class: 't1' }, t('consent.snooze')), h('div', { class: 't2' }, t('consent.snoozeSub'))),
      UI.sw(d.allowRemoteSnooze, t('consent.snoozeA11y'), (v) => consentChange(d, 'snooze', v), { k: 'ed-rs' })), stateLine('snooze', d.allowRemoteSnooze) || '');
    cc.append(h('p', { class: 'muted small hint' }, t('consent.revokeRule')));
    sec.append(cc);
    return sec;
  }
  /* 수신 동의: 켜기는 2단계 확인 후 초안(저장해야 적용, 새 consentEpoch), 끄기(철회)는 저장 버튼과 무관하게 즉시 실제 상태에 반영(FR-025).
     철회하면 이 기기는 바로 차단하고 나를 대상으로 대기 중인 원격 명령을 무효화한다. 편집을 버려도 철회는 되돌아가지 않는다 */
  const CKEY = D.consentKeys;
  function syncConsentEditor(a, type) {
    const d = U().draft, [key, scope] = CKEY[type];
    if (d && d.id === a.id) {
      const sync = (x) => {
        x[key] = a[key]; x[scope] = a[scope];
        x.consentEpoch = Object.assign({}, x.consentEpoch, { [type]: a.consentEpoch[type] });
        x.revoke = a.revoke ? D.copy(a.revoke) : null;
      };
      sync(d);
      if (d._orig) { const orig = JSON.parse(d._orig); sync(orig); d._orig = JSON.stringify(orig); }
    }
  }
  M.revokeConsent = function (a, type) {
    const st = S();
    const n = D.revoke(a, type);
    syncConsentEditor(a, type);
    M.markSync(a);
    if (st.online) setTimeout(() => { if (a.revoke && a.revoke[type] && a.revoke[type].server === 'saved') { a.revoke[type].server = 'applied'; save(); rerender(); } }, 1400);
    save(); rerender();
    return n;
  };
  /* 참여 끄기 = 그 알람의 원격 해제·스누즈 수신 동의 철회(서버 S1 결정, 웹 포함). 철회한 종류 수를 돌려준다 */
  M.optOutRevoke = function (a) {
    let n = 0;
    Object.keys(CKEY).forEach((type) => { if (a.kind === 'group' && a[CKEY[type][0]]) { M.revokeConsent(a, type); n++; } });
    return n;
  };
  function consentChange(d, type, v) {
    if (v) { M.sheet('consent', { type, step: 'risk', checked: [] }); return; }
    const [key, sk] = CKEY[type];
    d[key] = false; d[sk] = 'self';
    const a = d._isNew ? null : LA.alarm(d.id);
    if (a && a[key]) {
      const n = M.revokeConsent(a, type);
      // 해당 행동의 기준만 syncConsentEditor에서 갱신한다. 다른 행동의 오래된 ON은 CAS로 거절한다.
      M.toast(t(S().online ? 'consent.revokedNow' : 'consent.revokedOffline', { n, what: t('act.' + type) }));
    } else { rerender(); M.toast(t('consent.draftOff')); }
  }
  /* 저장: 409는 비교, 일반 저장은 스낵바, 첫 저장·위험·그룹 미적용은 결과 화면. 예약은 울림 성공이 아니다. */
  M.defPick = D.defPick;
  const pendingOf = (d, old) => D.pending(d._baseDef || old || d, d._baseRev == null ? (old ? old.revision : 0) : d._baseRev, d);
  const cleanDraft = (d) => { const clean = D.copy(d); ['_isNew', '_orig', '_baseDef', '_baseRev'].forEach((k) => delete clean[k]); return clean; };
  /* 다른 관리자가 먼저 저장한 최신(시연) */
  M.simTheirs = function (base) {
    const th = Object.assign(M.defPick(base), { minute: base.hour === 7 && base.minute === 40 ? 45 : 40, hour: 7, revision: base.revision + 1, by: 'm1', atMs: LA.nowMs() - 3 * 60000 });
    return th;
  };
  M.definitionConflict = function (a, pending) {
    if (U().conflictNext && a.revision === pending.baseRev) {
      const th = M.simTheirs(a);
      Object.assign(a, D.defPick(th), { revision: th.revision, lastBy: th.by });
    }
    U().conflictNext = false;
    if (!D.conflicts(a, pending)) return null;
    return { id: a.id, base: pending.baseRev, baseDef: D.copy(pending.baseDef),
      theirs: Object.assign(D.defPick(a), { revision: a.revision, by: a.lastBy || null, atMs: LA.nowMs() - 60000 }), mine: D.copy(pending.draft), pick: {} };
  };
  function saveDraft() {
    const ui = U(), d = ui.draft, st = S();
    if (!d) return;
    const old = d._isNew ? null : LA.alarm(d.id);
    const defChanged = old && !D.sameDef(pendingOf(d, old).baseDef, d);
    // 오프라인에서 그룹 정의를 바꾸면: 확정 일정은 그대로 울리고 변경은 ‘보내기 대기 초안’으로만 보관
    if (!st.online && d.kind === 'group' && (d._isNew || old.draftOnly || ((defChanged || old.draftDef) && LA.canEditDef(d)))) { queueGroupDraft(d, old); return; }
    commitDraft(d, old);
  }
  function queueGroupDraft(d, old) {
    const ui = U(), st = S();
    if (!old) {
      const clean = cleanDraft(d);
      const initial = LA.newAlarm(); D.applyMember(initial, d);
      ['consentEpoch', 'consentSource', 'consentPending'].forEach((k) => { clean[k] = initial[k]; });
      Object.assign(clean, { enabled: true, draftOnly: true, revision: 0, apply: {} });
      st.alarms.push(clean);
      save(); ui.draft = null; ui.stack = [{ name: 'today' }];
      ui.route = { name: 'result', kind: 'draftQueuedNew', id: clean.id };
      rerender(); return;
    }
    if (old.draftOnly) Object.assign(old, D.defPick(d));
    else old.draftDef = pendingOf(d, old);
    D.applyMember(old, d); // 온라인·오프라인 모두 같은 OFF→ON epoch 전이
    save(); ui.draft = null; ui.stack = [{ name: 'today' }];
    ui.route = { name: 'result', kind: old.draftOnly ? 'draftQueuedNew' : 'draftQueued', id: old.id };
    rerender();
  }
  /* 재연결: 보내기 대기 초안 전송(서버가 바뀌었으면 409 비교), 그룹 행동 전달(2분 안이면 수락, 지나면 보내지 않음), 저장 대기 동기화 */
  M.onReconnect = function () {
    const st = S(), ui = U();
    if (!st.online) return;
    D.flushRevokes(); // 재동의·일정 전송보다 철회가 항상 먼저
    const consentRejected = [];
    st.alarms.forEach((a) => Object.keys(a.consentPending || {}).forEach((type) => {
      if (a.consentPending[type].epoch !== a.consentEpoch[type]) {
        // CAS 거절: 서버 최신 snapshot을 채택(시안의 서버 최신 = 지금 아는 epoch, 값 OFF) → OFF·SELF·출처 snapshot
        D.adoptSnapshot(a, type, { on: false, epoch: a.consentEpoch[type] });
        a.consentRejected = (a.consentRejected || []).filter((x) => x !== type).concat(type);
        if (consentRejected.indexOf(a) < 0) consentRejected.push(a);
        syncConsentEditor(a, type);
      }
      delete a.consentPending[type];
    }));
    st.history.forEach((e) => { if (e.delivery === 'pending') e.delivery = LA.nowMs() - e.at <= 120000 ? 'accepted' : 'expired'; });
    st.alarms.forEach((a) => { if (a.apply && Object.values(a.apply).indexOf('queued') >= 0) M.markSync(a); if (a.revoke) ['dismiss', 'snooze'].forEach((k) => { if (a.revoke[k] && a.revoke[k].server === 'queued') a.revoke[k].server = 'applied'; }); });
    let sent = 0, conflict = null, rejected = 0;
    const completed = {};
    st.alarms.forEach((a) => {
      if ((a.draftOnly || a.draftDef) && !LA.canEditDef(a)) { a.draftError = 'permission'; rejected++; return; }
      a.draftError = null;
      if (a.draftOnly) { completed[a.id] = null; a.draftOnly = false; a.revision = 1; M.markSync(a); sent++; return; }
      if (!a.draftDef) return;
      const cf = M.definitionConflict(a, a.draftDef);
      if (cf) { if (!conflict) conflict = cf; return; }
      completed[a.id] = D.copy(a);
      D.commitDef(a, a.draftDef); M.markSync(a); sent++;
    });
    save();
    if (conflict) {
      ui.stack = [{ name: 'today' }];
      ui.route = Object.assign({ name: 'conflict', source: 'draft' }, conflict);
      ui.sheet = null; ui.dialog = null;
      rerender(); return;
    }
    // 초안 결과 화면에서 바로 재연결한 경우에도 사라진 draftDef를 렌더하지 않는다.
    const result = ui.route, current = result.name === 'result' && LA.alarm(result.id);
    if (current && !current.draftDef && !current.draftOnly && /^draftQueued/.test(result.kind)) {
      completeSave(current, completed[current.id]);
      if (!rejected && !consentRejected.length) return;
    }
    rerender();
    if (rejected) M.toast(t('draft.rejected'));
    else if (consentRejected.length) {
      // 한 문장 + 보기(편집기). 자세한 안내는 카드 배지·편집기 상태 줄·결과 화면이 맡는다
      const first = consentRejected[0];
      M.toast(consentRejected.length > 1 ? t('consent.casRejectedN', { n: consentRejected.length }) : t('consent.casRejectedOne', { name: M.alarmName(first) }),
        { label: t('common.view'), fn: () => { U().sheet = null; U().dialog = null; if (LA.alarm(first.id)) M.go('edit', { id: first.id }); } });
    } else if (sent) M.toast(t('draft.sent', { n: sent }));
  };
  function commitDraft(d, old) {
    const ui = U(), st = S();
    const pending = pendingOf(d, old);
    if (old && st.online && LA.canEditDef(d)) {
      const cf = M.definitionConflict(old, pending);
      if (cf) { M.go('conflict', Object.assign(cf, { source: 'app' })); return; }
    }
    const clean = old ? D.copy(old) : cleanDraft(d);
    clean.occ = { state: 'idle', count: 0, until: 0 };
    if (!old) {
      const initial = LA.newAlarm(); D.applyMember(initial, d);
      ['consentEpoch', 'consentSource', 'consentPending'].forEach((k) => { clean[k] = initial[k]; });
      clean.enabled = true; st.alarms.push(clean);
    }
    else {
      const i = st.alarms.findIndex((x) => x.id === d.id);
      if (LA.canEditDef(d) && (st.online || d.kind !== 'group')) D.commitDef(clean, pending);
      clean.occ = old.occ;
      D.applyMember(clean, d);
      st.alarms[i] = clean;
    }
    const a = LA.alarm(clean.id);
    M.markSync(a);
    completeSave(a, old);
  }
  function completeSave(a, old) {
    const ui = U(), st = S();
    const first = st.hasSavedAlarm === false || (!st.onboarded && st.hasSavedAlarm == null);
    st.onboarded = true; st.hasSavedAlarm = true;
    save();
    ui.draft = null;
    ui.stack = [{ name: 'today' }];
    const risk = ['exact', 'notif', 'fullscreen', 'volume', 'dnd'].some((k) => st.readiness[k] !== 'ok');
    // 그룹 미적용은 저장 시점에 이미 아는 것만: 대기(오프라인)·오래 연결되지 않은 내 기기. 최근 연결 기기로 전송 중이면 평소 저장(스낵바).
    // 정의(시각·요일·이름·시간대)가 바뀐 저장만 대상이고, 같은 기기는 다시 연결될 때까지 1회만(그 뒤에는 카드 배지). 내 설정만 바꾸면 스낵바
    st.lagShown = st.lagShown || {};
    st.devices.forEach((x) => { if (x.seenMin < RECENT_MIN) delete st.lagShown[x.id]; });
    const defChanged = !old || !D.sameDef(old, a);
    const lagging = defChanged ? M.lagDevices(a).map((x) => x.id).filter((id) => !st.lagShown[id]) : [];
    lagging.forEach((id) => { st.lagShown[id] = true; });
    if (lagging.length) save();
    const rejected = (a.consentRejected || []).length > 0; // 재동의 CAS 거절은 그룹 일정 일부 실패로 결과 화면에 표시
    ui.route = first || risk || lagging.length || rejected ? { name: 'result', kind: old ? 'updated' : 'created', id: a.id, first, risk, lagging } : { name: 'today' };
    LA.motion.markNew(a.id);
    rerender();
    if (ui.route.name === 'today') {
      const stamp = (x) => JSON.stringify([D.defPick(x), x.revision, x.participating, x.sound, x.snoozeMin, x.draftDef, x.draftOnly]);
      const saved = stamp(a), before = old && D.copy(old);
      const o = LA.armed(a) && LA.nextOcc(a);
      const msg = t(o ? 'res.snack' : 'res.snackOff', o ? { when: fmt.date(o.ms) + ' ' + fmt.msTime(o.ms) } : {});
      M.toast(msg, {
        label: t('snack.undo'), fn: () => {
          const current = LA.alarm(a.id);
          if (current && current.kind === 'group' && (!S().online || !LA.canEditDef(current))) { M.toast(t(!S().online ? 'save.needConnection' : 'draft.rejected')); return; }
          if (S() !== st || !current || stamp(current) !== saved) { M.toast(t('res.undoStale')); return; }
          if (!before) st.alarms = st.alarms.filter((x) => x.id !== a.id);
          else {
            D.commitDef(current, D.pending(current, current.revision, before));
            ['participating', 'sound', 'snoozeMin'].forEach((k) => { current[k] = before[k]; });
            M.markSync(current);
          }
          save(); M.toast(t('res.undone'));
        }
      });
    }
  }
  M.commitDraft = commitDraft;
  M.saveDraft = saveDraft;

  /* ---------- 저장 결과(Toss 차용 → 시안 A 링으로): “예약했어요”는 예약 성공이지 울림 성공이 아니다 ---------- */
  LA.SCREENS.result = function () {
    const ui = U(), r = ui.route, a = LA.alarm(r.id);
    if (!a) return LA.SCREENS.today(LA.phaseOf(LA.zoned(LA.TZ, LA.nowMs()).h));
    const root = h('div', { class: 'scr result' });
    const o = LA.armed(a) ? LA.nextOcc(a) : null;
    const tz = o ? LA.zoned(LA.TZ, o.ms) : { h: a.hour, mi: a.minute };
    const d = UI.dial24({ nowMin: UI.nowMinLocal(), targetMin: tz.h * 60 + tz.mi, showArc: !!o && o.ms - LA.nowMs() < 86400000 });
    root.append(h('div', { class: 'res-dial dial', style: { width: '196px', height: '196px' } }, d.svg,
      h('div', { class: 'dial-center' }, h('span', { class: 'res-mark' }, s('svg', { viewBox: '0 0 24 24', width: 30, height: 30, class: 'res-check', 'aria-hidden': 'true' },
        s('path', { d: 'M5 12.5l4.5 4.5L19 7', pathLength: 1 }))))));
    if (a.consentRejected && a.consentRejected.length) root.append(h('p', { class: 'note glass' }, t('consent.casRejected')));
    if (a.consentPending && Object.keys(a.consentPending).length) root.append(h('p', { class: 'note glass' }, t('consent.provisional')));
    if (a.draftError) root.append(h('p', { class: 'note glass' }, t('draft.rejected')));
    if (r.kind === 'draftQueued' || r.kind === 'draftQueuedNew') return draftResult(root, a, r);
    if (r.risk) root.append(h('p', { class: 'note glass' }, t('res.risk')));
    const lagNames = (r.lagging || []).map((id) => (S().devices.find((x) => x.id === id) || {}).name).filter(Boolean);
    if (lagNames.length) root.append(h('p', { class: 'note glass' }, t('res.lagging', { names: lagNames.join(', ') })));
    const time = h('span', { class: 'em' }, fmt.time(a.hour, a.minute));
    const title = r.kind === 'updated' ? t('res.updated', { time: '\u0000' }) : t('res.created', { days: fmt.days(a.days), time: '\u0000' });
    const [pre, post] = title.split('\u0000');
    root.append(h('h1', { class: 'res-line res-title', id: 'scr-title', tabindex: '-1' }, pre, time, post));
    let sub;
    if (a.kind === 'group' && !a.participating) sub = t('res.groupJoinOff');
    else if (!S().loggedIn || a.owner === 'local') sub = t('res.thisDevice');
    else sub = t('res.myDevices', { n: LA.alarmDevices(a).length });
    root.append(h('p', { class: 'res-line res-sub' }, o ? t('res.nextRing', { day: fmt.date(o.ms), time: fmt.msTime(o.ms), when: fmt.remain(o.ms) }) : t('res.noNext')),
      h('p', { class: 'res-line res-sub' }, sub));
    if (S().loggedIn && a.owner !== 'local' && LA.armed(a)) {
      const sum = LA.applySummary(a);
      root.append(h('p', { class: 'res-line res-status' }, UI.statusLine(sum, null, 'res-' + a.id)));
    }
    if (LA.canEditDef(a)) {
      root.append(h('div', { class: 'res-line chips center-chips' }, h('button', { class: 'chip', 'data-k': 'res-name', onclick: () => (a.kind === 'group' ? M.go('edit', { id: a.id }) : M.sheet('name', { id: a.id })) },
        icon('edit', 18), LA.loc(a.name) ? t('res.nameIs', { name: LA.loc(a.name) }) : t('res.addName'))));
    }
    const acts = h('div', { class: 'res-acts res-line' });
    if (r.first || r.risk) {
      acts.append(h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'res-ready', onclick: () => { M.go('today'); M.sheet('readiness', { first: true }); } }, t('res.checkReady')),
        h('button', { class: 'btn btn-text', 'data-k': 'res-later', onclick: () => M.go('today') }, t('common.later')));
    } else acts.append(h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'res-ok', onclick: () => M.go('today') }, t('common.ok')));
    acts.append(h('p', { class: 'res-foot' }, t('res.foot'), ' ', h('button', { class: 'btn btn-text btn-inline', 'data-k': 'res-test', onclick: () => M.ring(null, { test: true }) }, t('res.test'))));
    root.append(acts);
    return root;
  };

  /* 오프라인 그룹 일정: 예약이 아니라 ‘보내기 대기’. 확정 일정으로 계속 울린다.
     재연결 전송이 거절되면(권한 상실) 같은 화면을 ‘보내지 못함’으로 바꾸고 초안은 보관한다 */
  function draftResult(root, a, r) {
    const isNew = r.kind === 'draftQueuedNew', no = !!a.draftError;
    const dd = isNew ? a : a.draftDef.draft;
    root.firstElementChild.remove();
    root.prepend(h('div', { class: 'res-dial', style: { width: '196px', height: '196px' } }, h('span', { class: 'big-ic draft-ic' }, icon('wifiOff', 32))));
    const title = t(isNew ? (no ? 'draft.resNewRejected' : 'draft.resNew') : (no ? 'draft.resRejected' : 'draft.res'), { time: '\u0000' }).split('\u0000');
    root.append(h('h1', { class: 'res-line res-title', id: 'scr-title', tabindex: '-1' }, title[0], h('span', { class: 'em' }, fmt.time(dd.hour, dd.minute)), title[1] || ''),
      h('p', { class: 'res-line res-sub' }, isNew ? t(no ? 'draft.resNewSubRejected' : 'draft.resNewSub') : t(no ? 'draft.resKeepRejected' : 'draft.resKeep', { time: fmt.time(a.hour, a.minute), rev: a.revision })),
      h('p', { class: 'res-line res-sub' }, t('draft.resNotShared')),
      h('p', { class: 'res-line res-status' }, UI.statusLine(no ? 'failed' : 'queued', t(no ? 'draft.rejectedShort' : 'draft.whenOnline'), 'res-d-' + a.id)));
    root.append(h('div', { class: 'res-acts res-line' }, h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'res-ok', onclick: () => M.go('today') }, t('common.ok')),
      no ? null : h('p', { class: 'res-foot' }, t('draft.resFoot'))));
    return root;
  }

  /* ---------- 일정 충돌(409): 자동 병합·LWW 없이 최신과 내 변경을 비교해 고른 값만 다시 적용 ----------
     앱 저장(source app)·재연결한 오프라인 초안(source draft)·웹 사이드 피크(web.js)가 같은 비교 규칙(M.cfModel)을 쓴다 */
  const CF_ROWS = [
    ['time', (x) => fmt.time(x.hour, x.minute)],
    ['days', (x) => fmt.days(x.days)],
    ['name', (x) => LA.loc(x.name) || '—'],
    ['tz', (x) => fmt.zone(x.tz)]
  ];
  M.cfModel = function (baseDef, theirs, mine, pick) {
    return D.compare(baseDef, theirs, mine, pick).map((row) => {
      const show = CF_ROWS.find(([k]) => k === row.k)[1];
      return Object.assign(row, { bv: show(baseDef), tv: show(theirs), mv: show(mine) });
    });
  };
  M.cfMerge = D.merge;
  M.canConfirmConflict = function (r, a) {
    if (!S().online) { M.toast(t('save.needConnection')); return false; }
    if (!LA.canEditDef(a)) { M.toast(t('draft.rejected')); return false; }
    if (a.revision === r.theirs.revision) return true;
    const fresh = M.definitionConflict(a, D.pending(r.baseDef, r.base, r.mine || U().draft));
    Object.assign(r, fresh); rerender(); return false;
  };
  M.cfList = function (rows, byName, prefix, onPick) {
    const list = h('div', { class: 'cf-list' });
    rows.forEach((r) => {
      const card = h('div', { class: 'card glass cf-row' + (r.both ? ' both' : '') },
        h('div', { class: 'cf-lbl' }, h('span', null, t('cf.f.' + r.k)), h('span', { class: 'muted small' }, t('cf.base', { v: r.bv }))));
      if (r.both) {
        const opts = h('div', { class: 'cf-opts', role: 'radiogroup', 'aria-label': t('cf.f.' + r.k) });
        [['theirs', t('cf.keepTheirs', { name: byName }), r.tv], ['mine', t('cf.useMine'), r.mv]].forEach(([v, lbl, val]) => {
          opts.append(h('button', { class: 'cf-opt', role: 'radio', 'aria-checked': r.choice === v ? 'true' : 'false', 'data-k': prefix + r.k + '-' + v, tabindex: r.choice === v ? '0' : '-1',
            onclick: () => onPick(r.k, v), onkeydown: (e) => UI.radioKeys(e, opts) },
          h('span', { class: 'cf-o-l' }, lbl), h('span', { class: 'cf-o-v' + (r.k === 'time' ? ' thin' : '') }, val)));
        });
        card.append(opts);
      } else {
        card.append(h('div', { class: 'cf-one' }, h('span', { class: 'cf-o-v' + (r.k === 'time' ? ' thin' : '') }, r.theyChanged ? r.tv : r.mv),
          h('span', { class: 'muted small' }, r.theyChanged && r.iChanged ? t('cf.same') : r.theyChanged ? t('cf.onlyTheirs', { name: byName }) : t('cf.onlyMine'))));
      }
      list.append(card);
    });
    return list;
  };
  LA.SCREENS.conflict = function () {
    const ui = U(), r = ui.route, base = LA.alarm(r.id);
    const src = r.source || 'app';
    const mine = r.mine || ui.draft;
    if (!mine || !base) return LA.SCREENS.today('dawn');
    const baseDef = r.baseDef || M.defPick(base);
    const g = LA.group(base.groupId);
    const by = g && r.theirs.by && g.members.find((m) => m.id === r.theirs.by);
    const byName = by ? LA.loc(by.name) : t('cf.someone');
    r.pick = r.pick || {};
    const rows = M.cfModel(baseDef, r.theirs, mine, r.pick);
    const nextRevision = r.theirs.revision + (D.sameDef(r.theirs, D.merge(r.theirs, mine, r.pick)) ? 0 : 1);
    const root = h('div', { class: 'scr' });
    root.append(UI.subbar(t('cf.title'), UI.iconBtn('back', t('cf.reedit'), () => reedit(), 'cf-back')));
    root.append(h('div', { class: 'cf-head card glass' }, g ? UI.orb(g.orb, 44, by ? LA.loc(by.ini) : '') : null,
      h('div', { class: 'grow' }, h('div', { class: 't1' }, t('cf.who', { name: byName, rev: r.theirs.revision, ago: fmt.ago(Math.round((LA.nowMs() - r.theirs.atMs) / 60000)) })),
        h('div', { class: 't2' }, t(src === 'draft' ? 'cf.mineDraft' : 'cf.mineBase', { rev: r.base }))), h('span', { class: 'badge b-warn' }, h('span', { class: 'dot', 'aria-hidden': 'true' }), '409')));
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, t('cf.compare')), h('span', { class: 'muted' }, t('cf.nConflicts', { n: rows.filter((x) => x.both).length }))),
      M.cfList(rows, byName, 'cf-', (k, v) => { r.pick[k] = v; rerender(); })));
    root.append(h('div', { class: 'note glass section' }, icon('merge', 20), h('span', null, h('b', null, t('cf.ruleB')), t('cf.rule', { rev: r.theirs.revision, next: nextRevision }))));
    function reedit() {
      if (src === 'draft') { ui.stack = [{ name: 'today' }]; ui.route = { name: 'today' }; M.go('edit', { id: base.id }); return; }
      M.back();
    }
    root.append(h('div', { class: 'section stack-acts' },
      h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'cf-apply', onclick: () => {
        if (!M.canConfirmConflict(r, base)) return;
        const merged = M.cfMerge(r.theirs, mine, r.pick);
        if (src === 'draft') {
          const before = D.copy(base);
          D.commitDef(base, D.pending(r.theirs, r.theirs.revision, merged));
          M.markSync(base); completeSave(base, before); return;
        }
        commitDraft(Object.assign({}, ui.draft, merged, { _baseDef: D.defPick(r.theirs), _baseRev: r.theirs.revision }), base);
      } }, t('cf.apply', { rev: nextRevision })),
      h('button', { class: 'btn btn-glass btn-lg btn-block', 'data-k': 'cf-theirs', onclick: () => {
        base.draftDef = null;
        M.markSync(base); save(); ui.draft = null; ui.stack = []; ui.route = { name: 'today' }; rerender(); M.toast(t('cf.keptToast', { rev: base.revision }));
      } }, t('cf.discardMine')),
      h('button', { class: 'btn btn-text', 'data-k': 'cf-reedit', onclick: reedit }, t('cf.reedit'))));
    return root;
  };

  /* ---------- 울림 ----------
     동시 울림: 지금 화면의 알람 하나를 해제·스누즈하면 그것만 기록하고, 나머지는 계속 울리며 다음 알람의 조작 화면이 나온다.
     ‘내 현재 알람 모두 해제(이 기기만)’만 전부 멈추고 각 회차를 따로 기록한다(그룹 전파 없음). */
  M.ring = function (id, opts) {
    const st = S(), ui = U();
    let aid = id;
    if (!aid && !(opts && opts.test)) { const nx = M.nextArmed(); aid = nx ? nx.a.id : (st.alarms[0] && st.alarms[0].id); }
    if (!aid && !(opts && opts.test)) { M.toast(t('ring.noneToRing')); return; }
    if (ui.route.name !== 'ring') ui.stack.push(ui.route);
    const now = Date.now();
    const others = [], starts = {};
    if (ui.ringMulti && !(opts && opts.test)) {
      const o = st.alarms.find((x) => x.id !== aid && LA.armed(x));
      if (o) { others.push(o.id); starts[o.id] = now; o.occ = Object.assign({ count: 0 }, o.occ, { state: 'ringing' }); }
    }
    ui.ring = { alarmId: aid, test: !!(opts && opts.test), started: now, others, starts };
    ui.route = { name: 'ring' };
    ui.sheet = null; ui.dialog = null;
    const a = aid && LA.alarm(aid);
    if (a) a.occ = Object.assign({ count: 0 }, a.occ, { state: 'ringing' });
    rerender();
  };
  LA.SCREENS.ring = function () {
    const ui = U(), st = S(), R = ui.ring;
    if (!R) return LA.SCREENS.today('dawn');
    const a = R.test ? { name: t('test.name'), kind: 'personal', hour: 0, minute: 0, snoozeMin: 5, occ: { count: 0 }, dismissScope: 'self', snoozeScope: 'self', days: [] } : LA.alarm(R.alarmId);
    const z = LA.zoned(LA.TZ, LA.nowMs());
    const hh = R.test ? z.h : a.hour, mm = R.test ? z.mi : a.minute;
    const locked = ui.ringLocked;
    const g = a.kind === 'group' ? LA.group(a.groupId) : null;
    const used = (a.occ && a.occ.count) || 0;
    const left = 3 - used;
    const elapsed = Math.floor((Date.now() - R.started) / 1000);
    const big = UI.big();
    const root = h('div', { class: 'ring-scr' + (big ? ' big' : ''), role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-title', 'aria-describedby': 'ring-meta' });
    const top = h('div', { class: 'ring-top' }, UI.badge(t('ring.ringing'), 'warn'));
    if (!locked) top.append(g ? UI.badge(t('badge.groupOf', { name: LA.loc(g.name) }), 'group') : UI.badge(R.test ? t('badge.test') : t('badge.personal'), null));
    if (!st.online) top.append(UI.badge(t('badge.offline'), 'warn'));
    root.append(top);
    const p = LA.fmt.timeParts(hh, mm);
    const H = LA.h12() ? LA.pad((hh % 12) || 12) : LA.pad(hh);
    const svg = s('svg', { viewBox: '0 0 292 292', 'aria-hidden': 'true', focusable: 'false' },
      s('circle', { class: 'track', cx: 146, cy: 146, r: 140, pathLength: 1, transform: 'rotate(-90 146 146)' }));
    root.append(h('div', { class: 'ring-dial' }, svg,
      h('span', { class: 'ring-halo', 'aria-hidden': 'true' }),
      h('span', { class: 'ring-orbit-in', 'aria-hidden': 'true' },
        h('span', { class: 'ring-orbit', style: { 'animation-delay': '-' + elapsed + 's' } }, h('i', { class: 'ring-sun' }))),
      h('div', { class: 'ring-time', role: 'img', 'aria-label': fmt.spoken(hh, mm) }, p.ap ? h('span', { class: 'ring-ap' }, p.ap) : null,
        h('span', { class: 'hh num' }, H), h('span', { class: 'mm num' }, LA.pad(mm)))));
    root.append(h('h1', { class: 'ring-name', id: 'ring-title', tabindex: '-1' }, locked ? t('ring.generic') : M.alarmName(a)));
    root.append(h('p', { class: 'ring-meta', id: 'ring-meta' }, locked ? t('ring.unlockForMore') : (R.test ? t('test.meta') : fmt.days(a.days) + ' · ' + t('ring.snzUsed', { n: used }))));
    if (R.others.length) {
      root.append(h('div', { class: 'ring-others glass' }, h('div', { class: 'ro-h' }, t('ring.alsoRinging', { n: R.others.length })),
        R.others.map((id) => { const o = LA.alarm(id); return o ? h('div', { class: 'ro-row' }, h('span', { class: 'thin' }, fmt.time(o.hour, o.minute)), h('span', null, locked ? t('ring.generic') : M.alarmName(o))) : null; })));
    }
    // 안내: 그룹 범위면 동의 멤버만·원격 스누즈 한도, 오프라인이면 이 기기는 바로·그룹은 연결되면(2분 지나면 보내지 않음)
    let note = null;
    const grp = !R.test && a.kind === 'group' && (a.dismissScope === 'group' || a.snoozeScope === 'group');
    if (!locked && grp) {
      const parts = [st.online ? t('ring.groupNote') : t('ring.groupOffline')];
      if (a.snoozeScope === 'group') parts.push(t('ring.groupSnzLimit'));
      note = h('p', { class: 'ring-note glass' }, parts.join(' '));
    } else if (!st.online && !locked) note = h('p', { class: 'ring-note glass' }, t('ring.offline'));
    if (note && !big) root.append(note);

    const acts = h('div', { class: 'ring-actions' });
    if (!R.test) {
      const dots = h('span', { class: 'snz-dots', 'aria-hidden': 'true' }, [0, 1, 2].map((i) => h('i', { class: i < used ? 'used' : '' })));
      const snzScope = locked ? '' : scopeLabel(a.snoozeScope) + (a.snoozeScope === 'group' && !st.online ? ' · ' + t('ring.whenOnline') : '') + ' · ';
      acts.append(h('button', { class: 'rbtn rbtn-snooze', 'data-k': 'ring-snooze', disabled: left <= 0, onclick: (e) => { LA.motion.mark('snooze', e.currentTarget); M.snooze(); },
        'aria-label': left > 0 ? t('ring.snoozeA11y', { min: a.snoozeMin, scope: locked ? '' : scopeLabel(a.snoozeScope), n: left }) : t('ring.snoozeSpent') },
      h('span', { class: 'l1' }, left > 0 ? t('ring.snooze', { min: a.snoozeMin }) : t('ring.snoozeSpentShort')),
      h('span', { class: 'l2' }, snzScope + t('ring.left', { n: left }), dots)));
    }
    const dScope = R.test ? t('scope.device') : locked ? '' : scopeLabel(a.dismissScope) + (a.dismissScope === 'group' && !st.online ? ' · ' + t('ring.whenOnline') : '');
    acts.append(h('button', { class: 'rbtn rbtn-dismiss', 'data-k': 'ring-dismiss', onclick: (e) => { LA.motion.mark('dismiss', e.currentTarget); M.dismiss(R.test ? 'device' : a.dismissScope); },
      'aria-label': t('ring.dismiss') + (dScope ? ', ' + dScope : '') },
    h('span', { class: 'l1' }, t('ring.dismiss')), dScope ? h('span', { class: 'l2' }, dScope) : null));
    // 탈출 동작: 범위와 무관하게 항상 ‘이 기기만 해제’
    const esc = h('div', { class: 'ring-escape' });
    if (!R.test && R.others.length) esc.append(h('button', { class: 'btn btn-glass ring-all', 'data-k': 'ring-all', onclick: (e) => { LA.motion.mark('dismiss', e.currentTarget); M.dismiss('device', { all: true }); } },
      h('span', null, t('ring.dismissAll', { n: 1 + R.others.length })), h('small', null, t('ring.dismissAllSub'))));
    if (!R.test) esc.append(h('button', { class: 'btn btn-text', 'data-k': 'ring-device', onclick: (e) => { LA.motion.mark('dismiss', e.currentTarget); M.dismiss('device'); } }, t('ring.deviceOnly')));
    acts.append(esc);
    acts.append(h('p', { class: 'ring-foot' }, t('ring.autoStop', { time: '\u0000' }).split('\u0000').reduce((acc, part, i) => { if (i) acc.push(h('span', { 'data-live': 'countdown' }, countdownText(elapsed))); acc.push(part); return acc; }, [])));
    root.append(acts);
    if (note && big) root.append(note);
    return root;
  };
  function countdownText(elapsed) { const r = Math.max(0, 600 - elapsed); return Math.floor(r / 60) + ':' + LA.pad(r % 60); }
  M.tickRing = function () {
    const R = U().ring;
    if (!R || U().route.name !== 'ring') return;
    const el = document.querySelector('[data-live=countdown]');
    const elapsed = Math.floor((Date.now() - R.started) / 1000);
    if (el) el.textContent = countdownText(elapsed);
    if (elapsed >= 600) M.timeout();
  };
  /* 기록: 계정 알람의 기록은 계정 캐시(store account — 로그아웃·삭제 때 지움), 로그인 전·로컬 알람은 이 기기 기록(store local) */
  function addHist(e) {
    const st = S();
    const al = e.alarmId && LA.alarm(e.alarmId);
    const store = e.store || (st.loggedIn && al && al.owner !== 'local' ? 'account' : 'local');
    st.history.unshift(Object.assign({ id: LA.uid('h'), at: LA.nowMs(), source: 'device', store }, e));
  }
  M.addHist = addHist;
  function leaveRing() {
    const ui = U();
    ui.ring = null;
    let prev = ui.stack.pop();
    while (prev && (prev.name === 'ring' || prev.name === 'edit' || prev.name === 'result')) prev = ui.stack.pop();
    ui.route = prev || { name: 'today' };
  }
  /* 남은 울림이 있으면 그 알람의 조작 화면으로, 없으면 울림 화면을 닫는다 */
  function nextRingOrLeave() {
    const ui = U(), R = ui.ring;
    if (R && R.others.length) {
      const nid = R.others.shift();
      LA.motion.takeMark();
      ui.ring = { alarmId: nid, test: false, started: R.starts[nid] || Date.now(), others: R.others, starts: R.starts };
      return LA.alarm(nid);
    }
    leaveRing();
    return null;
  }
  function myGroupResponse(a, resp) {
    const g = a.kind === 'group' && LA.group(a.groupId);
    const occ = g && S().groupOcc[g.id];
    if (occ && occ.alarmId === a.id) occ.responses.me = resp; // 서버에는 기록. 그룹 화면 노출은 공개 설정이 정한다
    return g;
  }
  M.dismiss = function (scope, opts) {
    const ui = U(), st = S(), R = ui.ring;
    if (!R) return;
    if (R.test) { leaveRing(); save(); M.sheet('heard'); return; }
    const a = LA.alarm(R.alarmId);
    const all = !!(opts && opts.all);
    const real = scope === 'device' ? 'device' : a.dismissScope;
    const g = myGroupResponse(a, { kind: 'dismiss', at: LA.nowMs() });
    const groupSend = real === 'group' && !!g;
    a.occ = { state: 'done', count: 0, until: 0 };
    addHist({ alarmId: a.id, name: a.name, kind: 'dismiss', scope: real, all, delivery: groupSend ? (st.online ? 'accepted' : 'pending') : undefined });
    let n = 1;
    if (all) {
      R.others.forEach((id) => { const x = LA.alarm(id); if (x) { x.occ = { state: 'done', count: 0, until: 0 }; addHist({ alarmId: x.id, name: x.name, kind: 'dismiss', scope: 'device', all: true }); n++; } });
      R.others = [];
    }
    const next = nextRingOrLeave();
    save();
    if (groupSend && st.online) {
      // 서버 fan-out 시연: 동의한 참여 멤버 중 지금 울리는 사람에게 적용. 결과는 공개 멤버의 것만 그룹 화면에 보이고,
      // 발신자에게도 개별 적용 여부를 알려 주지 않는다(집계 수락만).
      setTimeout(() => {
        const o = st.groupOcc[g.id];
        if (o && o.alarmId === a.id) g.members.forEach((m) => { const r = o.responses[m.id]; if (m.id !== 'me' && r && r.kind === 'ringing') o.responses[m.id] = { kind: 'applied', by: 'me', at: LA.nowMs() }; });
        save(); if (!next) M.toast(t('toast.groupSent'));
      }, 1500);
    }
    if (next) { M.toast(t('ring.nextStill', { name: M.alarmName(next) })); return; }
    if (all) { M.toast(t('toast.allDismissed', { n })); return; }
    if (groupSend) { M.toast(st.online ? t('toast.groupSending') : t('toast.groupOfflineStop')); return; }
    M.toast(real === 'device' ? t('toast.deviceOnly') : t('toast.dismissed'));
  };
  M.snooze = function () {
    const ui = U(), st = S(), R = ui.ring;
    const a = LA.alarm(R.alarmId);
    const used = (a.occ && a.occ.count) || 0;
    if (used >= 3) return;
    a.occ = { state: 'snoozed', count: used + 1, until: LA.nowMs() + a.snoozeMin * 60000 };
    const g = myGroupResponse(a, { kind: 'snooze', n: used + 1, at: LA.nowMs() });
    const groupSend = a.snoozeScope === 'group' && !!g;
    addHist({ alarmId: a.id, name: a.name, kind: 'snooze', n: used + 1, mins: a.snoozeMin, scope: a.snoozeScope, delivery: groupSend ? (st.online ? 'accepted' : 'pending') : undefined });
    const next = nextRingOrLeave();
    save();
    if (next) { M.toast(t('ring.nextStill', { name: M.alarmName(next) })); return; }
    if (groupSend) { M.toast(t(st.online ? 'toast.snoozeGroupOnline' : 'toast.snoozeGroupOffline', { min: a.snoozeMin })); return; }
    M.toast(t('toast.snoozed', { min: a.snoozeMin, n: 2 - used }));
  };
  M.timeout = function () {
    const ui = U(), R = ui.ring;
    if (!R) return;
    if (R.test) { leaveRing(); save(); M.toast(t('toast.timeout')); return; }
    const a = LA.alarm(R.alarmId);
    a.occ = { state: 'done', count: 0, until: 0 }; addHist({ alarmId: a.id, name: a.name, kind: 'timeout' });
    const now = Date.now();
    R.others = R.others.filter((id) => {
      if (now - (R.starts[id] || now) < 600000) return true;
      const x = LA.alarm(id); if (x) { x.occ = { state: 'done', count: 0, until: 0 }; addHist({ alarmId: x.id, name: x.name, kind: 'timeout' }); }
      return false;
    });
    nextRingOrLeave(); save();
    M.toast(t('toast.timeout'));
  };

  /* ---------- 기록 ---------- */
  LA.SCREENS.history = function () {
    const st = S(), ui = U();
    const root = h('div', { class: 'scr tabbed' });
    root.append(UI.appHead(t(st.loggedIn ? 'hist.kicker' : 'hist.kickerLocal'), t('hist.title'), M.headActs()));
    const F = ['all', 'dismiss', 'snooze', 'timeout', 'applied', 'test'];
    const chips = h('div', { class: 'chips', role: 'radiogroup', 'aria-label': t('hist.filter'), style: { 'margin-top': '14px' } });
    F.forEach((v) => chips.append(h('button', { class: 'chip', role: 'radio', 'aria-checked': ui.histFilter === v ? 'true' : 'false', tabindex: ui.histFilter === v ? '0' : '-1', 'data-k': 'hf-' + v,
      onclick: () => { ui.histFilter = v; rerender(); }, onkeydown: (e) => UI.radioKeys(e, chips) }, t('hist.f.' + v))));
    root.append(chips);
    const items = st.history.filter((e) => (st.loggedIn || e.store === 'local') && (ui.histFilter === 'all' || e.kind === ui.histFilter || (ui.histFilter === 'timeout' && e.kind === 'unknown'))).slice().sort((a, b) => b.at - a.at);
    let curDay = null, list = null;
    items.forEach((e) => {
      const dl = fmt.date(e.at);
      if (dl !== curDay) { curDay = dl; root.append(h('h2', { class: 'day-h' }, dl)); list = h('div', { class: 'list glass' }); root.append(list); }
      list.append(histRow(e));
    });
    if (!items.length) root.append(h('div', { class: 'empty' }, h('h2', null, t('hist.empty')), h('p', null, t('hist.emptySub'))));
    root.append(h('p', { class: 'muted small foot-note' }, t('hist.appliedNote')));
    return root;
  };
  const deliv = (x) => (x.delivery ? ' · ' + t('deliv.' + x.delivery) : '');
  function histRow(e) {
    const nm = LA.loc(e.name) || t('alarm.default');
    const KIND = {
      dismiss: ['check', (x) => (x.all ? t('hist.allDevice') : x.scope === 'device' ? t('scope.device') : scopeLabel(x.scope)) + deliv(x)],
      snooze: ['snooze', (x) => t('hist.snoozeLine', { n: x.n, min: x.mins, scope: scopeLabel(x.scope) }) + deliv(x)],
      timeout: ['clock', () => t('hist.timeoutLine')],
      unknown: ['alert', (x) => t('hist.unknownLine', { device: x.device || t('hist.otherDevice') })],
      applied: ['users', (x) => (x.byShare === false ? t(x.action === 'snooze' ? 'hist.appliedSnoozeAnon' : 'hist.appliedDismissAnon') : t(x.action === 'snooze' ? 'hist.appliedSnooze' : 'hist.appliedDismiss', { by: LA.loc(x.by) }))],
      test: ['bell', (x) => (x.ok ? t('hist.testOk') : t('hist.testNo'))]
    }[e.kind];
    return h('div', { class: 'hrow k-' + e.kind },
      h('span', { class: 'tm thin' }, fmt.msTime(e.at)),
      h('div', { class: 'grow' }, h('div', { class: 't1' }, t('hist.k.' + e.kind) + ' · ' + nm), h('div', { class: 't2' }, KIND[1](e))),
      h('span', { class: 'kind', role: 'img', 'aria-label': t(e.source === 'device' ? 'hist.srcDevice' : 'hist.srcAccount') }, icon(KIND[0], 20)));
  }

  /* ---------- 첫 시작 ---------- */
  LA.SCREENS.welcome = function () {
    const root = h('div', { class: 'scr' });
    const d = UI.dial24({ nowMin: UI.nowMinLocal(), targetMin: 7 * 60, showArc: true });
    root.append(h('div', { class: 'welcome' },
      h('div', { class: 'brand' }, LA.logo(28), h('span', null, t('appName'))),
      h('div', { class: 'dial', style: { width: '232px', height: '232px', 'margin-top': '28px' } }, d.svg,
        h('div', { class: 'dial-center' }, UI.bigTime(7, 0, { class: 'tm thin tm-md' }), UI.big() ? null : h('span', { class: 'rm' }, t('wl.dialSub')))),
      h('h1', { id: 'scr-title', tabindex: '-1' }, t('wl.title1'), h('br'), h('b', null, t('wl.title2'))),
      h('p', { class: 'lead' }, t('wl.lead')),
      h('div', { class: 'acts' },
        h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'wl-start', onclick: () => M.go('edit', {}) }, t('wl.start')),
        h('button', { class: 'btn btn-glass btn-lg', 'data-k': 'wl-acct', onclick: () => M.sheet('google', { then: 'today' }) }, t('wl.account')),
        h('button', { class: 'btn btn-text', 'data-k': 'wl-inv', onclick: () => M.go('invite', { id: 'inv-camp' }) }, t('wl.invite')),
        h('p', { class: 'fine' }, t('wl.fine')))));
    return root;
  };

  /* ---------- 렌더 진입점 ---------- */
  M.screen = function (phase) {
    const r = U().route.name;
    const f = LA.SCREENS[r] || LA.SCREENS.today;
    return f(phase);
  };
  M.sheetEl = function () { const sh = U().sheet; return sh && LA.SHEETS[sh.name] ? LA.SHEETS[sh.name](sh.args) : null; };
  M.dialogEl = function () { const dl = U().dialog; return dl && LA.DIALOGS[dl.name] ? LA.DIALOGS[dl.name](dl.args) : null; };
  M.tabbar = function () {
    const r = U().route.name;
    const idx = TABS.indexOf(r);
    if (idx < 0) return null;
    const nav = h('nav', { class: 'tabbar', 'aria-label': t('tabs.label') });
    const pill = h('div', { class: 'tabs', 'data-i': String(idx), style: { '--i': String(idx) } }, h('span', { class: 'tab-ind', 'aria-hidden': 'true' }));
    [['today', 'sunrise'], ['together', 'users'], ['history', 'history']].forEach(([k, ic]) => {
      pill.append(h('button', { class: 'tab', 'aria-current': r === k ? 'page' : null, 'data-k': 'tab-' + k, onclick: () => M.go(k) }, icon(ic, 22), h('span', null, t('tabs.' + k))));
    });
    nav.append(pill);
    // 사용자 결정 2026-11-29: 새 알람 버튼은 탭 루트 세 곳(오늘·함께·기록) 모두.
    nav.append(h('button', { class: 'fab', 'aria-label': t('fab.add'), 'data-k': 'fab', 'data-vt-dial': 'new', onclick: () => M.go('edit', {}) }, icon('plus', 28)));
    return nav;
  };
})();
