/* Let's alarm — 시안 A 모션판: Android 앱 화면·시트·행동(원본 a-dawn과 기능·화면 구성 같음).
   모든 화면은 LA.h로 DOM을 만들고 사용자 입력(이름 등)은 textContent로만 넣는다.
   모션판 추가: 세그먼트·탭 선택 표시 요소, 공유 전환 표식(data-vt-*), 다이얼 관성·보간, 울림 궤도 HTML 층, 결과 연출 표식. */
(function () {
  'use strict';
  const { h, s, icon } = LA;
  const M = (LA.mobile = {});
  const S = () => LA.store.s;
  const U = () => LA.store.ui;
  const rerender = () => LA.app.render();
  const save = () => LA.store.save();

  /* ---------- 내비게이션 ---------- */
  const TABS = ['today', 'together', 'history'];
  M.go = function (name, params, opts) {
    const ui = U();
    if (opts && opts.replace) { /* 현재 화면 교체 */ }
    else if (TABS.indexOf(name) >= 0) ui.stack = [];
    else ui.stack.push(ui.route);
    ui.route = Object.assign({ name }, params || {});
    ui.sheet = null;
    if (name === 'edit') startDraft(params && params.id);
    if (name === 'invite') ui.inviteStep = 'preview';
    rerender();
  };
  M.back = function () {
    const ui = U();
    ui.route = ui.stack.pop() || { name: S().onboarded || S().alarms.length ? 'today' : 'welcome' };
    if (ui.route.name === 'ring' || ui.route.name === 'edit') ui.route = { name: 'today' };
    ui.sheet = null;
    rerender();
  };
  M.toast = function (msg) {
    const ui = U();
    ui.toast = { msg, id: Date.now() };
    rerender();
    const id = ui.toast.id;
    setTimeout(() => { if (U().toast && U().toast.id === id) { U().toast = null; rerender(); } }, 3200);
  };
  M.sheet = function (name, args) { U().sheet = { name, args: args || {}, key: name + ':' + Date.now() }; rerender(); };
  M.closeSheet = function () { U().sheet = null; rerender(); };

  /* ---------- 공통 조각 ---------- */
  function sw(on, label, onchange, opts) {
    return h('button', { class: 'sw', role: 'switch', 'aria-checked': on ? 'true' : 'false', 'aria-label': label, disabled: opts && opts.disabled,
      'data-k': opts && opts.k, onclick: (e) => { e.stopPropagation(); onchange(!on); } });
  }
  function seg(label, options, value, onpick, k) {
    const idx = options.findIndex((o) => o.v === value);
    const g = h('div', { class: 'seg', role: 'radiogroup', 'aria-label': label, 'data-seg': k || label, 'data-i': String(idx),
      style: { '--n': String(options.length), '--i': String(Math.max(0, idx)) } },
      h('span', { class: 'seg-thumb', 'aria-hidden': 'true', hidden: idx < 0 }));
    options.forEach((o) => {
      const dis = !!o.disabled;
      g.append(h('button', { role: 'radio', 'aria-checked': value === o.v ? 'true' : 'false', 'aria-disabled': dis ? 'true' : null,
        'data-k': (k || label) + '-' + o.v, tabindex: value === o.v ? '0' : '-1', 'aria-describedby': o.desc || null,
        onclick: () => { if (dis) { if (o.why) M.toast(o.why); return; } onpick(o.v); },
        onkeydown: (e) => radioKeys(e, g) }, o.label));
    });
    return g;
  }
  function radioKeys(e, group) {
    const keys = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 };
    if (!(e.key in keys)) return;
    e.preventDefault();
    const items = Array.from(group.querySelectorAll('[role=radio]'));
    const i = items.indexOf(document.activeElement);
    const next = items[(i + keys[e.key] + items.length) % items.length];
    next.focus();
  }
  function badge(text, kind) { return h('span', { class: 'badge' + (kind ? ' b-' + kind : '') }, h('span', { class: 'dot', 'aria-hidden': 'true' }), text); }
  function orb(colors, size, text, vt) {
    return h('span', { class: 'orb', 'aria-hidden': 'true', 'data-vt-orb': vt, style: { width: size + 'px', height: size + 'px', '--o1': colors[0], '--o2': colors[1], '--o3': colors[2], 'font-size': Math.round(size * 0.36) + 'px' } }, text || '');
  }
  function iconBtn(name, label, onclick, k, extra) {
    return h('button', { class: 'icon-btn', 'aria-label': label, onclick, 'data-k': k }, icon(name), extra || null);
  }
  function subbar(title, left, right) {
    return h('header', { class: 'subbar' }, left || h('span', { class: 'spacer' }), h('h1', { id: 'scr-title', tabindex: '-1' }, title), right || h('span', { class: 'spacer' }));
  }
  function appHead(kicker, title, acts) {
    return h('header', { class: 'apphead' },
      h('div', null, h('p', { class: 'kicker' }, kicker), h('h1', { id: 'scr-title', tabindex: '-1' }, title)),
      h('div', { class: 'acts' }, acts));
  }
  function headActs() {
    const issues = LA.readyIssues();
    const st = S();
    return [
      iconBtn('shield', issues.length ? '울림 준비 상태 · 확인 필요 ' + issues.length + '개' : '울림 준비 상태 · 모두 정상', () => M.sheet('readiness'), 'hd-ready',
        issues.length ? h('span', { class: 'pip', 'aria-hidden': 'true' }) : null),
      h('button', { class: 'avatar', 'aria-label': st.loggedIn ? '계정·기기·설정 (' + st.user.name + ')' : '계정·설정 (로그인 전)', 'data-k': 'hd-me', onclick: () => M.sheet('profile') },
        st.loggedIn ? st.user.initial : icon('user', 22))
    ];
  }
  function todayKicker(phase) {
    const z = LA.zoned(LA.TZ, LA.nowMs());
    return z.m + '월 ' + z.d + '일 ' + LA.DOW_FULL[z.dow] + ' · ' + LA.PHASE_NAME[phase];
  }
  function alarmName(a) { return a.name || (a.kind === 'group' ? '그룹 알람' : '알람'); }
  function groupName(a) { const g = a.groupId && LA.group(a.groupId); return g ? g.name : ''; }
  function scopeLabel(v) { return v === 'group' ? '그룹 전체(동의한 멤버)' : '내 기기만'; }

  /* ---------- 24시간 다이얼 ---------- */
  const C = 150, R = 134;
  function pt(min, r) { const a = (min / 1440) * Math.PI * 2 - Math.PI / 2; return [C + r * Math.cos(a), C + r * Math.sin(a)]; }
  function arcPath(fromMin, toMin) {
    let d = (toMin - fromMin + 1440) % 1440;
    if (d < 1) return '';
    const [x1, y1] = pt(fromMin, R), [x2, y2] = pt(fromMin + d, R);
    return 'M' + x1.toFixed(2) + ' ' + y1.toFixed(2) + ' A' + R + ' ' + R + ' 0 ' + (d > 720 ? 1 : 0) + ' 1 ' + x2.toFixed(2) + ' ' + y2.toFixed(2);
  }
  /* opts: {size, nowMin, targetMin, showArc, handle} → {el, update(targetMin, showArc)} */
  function dial24(opts) {
    const gid = 'arcg-' + Math.random().toString(36).slice(2, 7);
    const svg = s('svg', { viewBox: '0 0 300 300', 'aria-hidden': 'true' });
    const defs = s('defs', null, s('linearGradient', { id: gid, x1: '0', y1: '0', x2: '1', y2: '1' },
      s('stop', { offset: '0', 'stop-color': 'var(--arc-a)' }), s('stop', { offset: '1', 'stop-color': 'var(--arc-b)' })));
    svg.append(defs, s('circle', { class: 'track', cx: C, cy: C, r: R }));
    for (let i = 0; i < 48; i++) {
      const major = i % 12 === 0, hour = i % 2 === 0;
      const [x1, y1] = pt(i * 30, R - 8), [x2, y2] = pt(i * 30, R - (major ? 18 : hour ? 13 : 11));
      svg.append(s('line', { class: 'tick' + (major ? ' major' : ''), x1, y1, x2, y2 }));
    }
    [[360, '6'], [1080, '18']].forEach(([m, t]) => {
      const [x, y] = pt(m, R - 32);
      svg.append(s('text', { class: 'dlabel', x, y: y + 4, 'text-anchor': 'middle' }, t));
    });
    // 해·달 표식: 자정 자리에 달, 정오 자리에 해
    const sunG = s('g', { transform: 'translate(' + (C - 9) + ' ' + (C + R - 41) + ') scale(.75)', stroke: 'var(--arc-b)', fill: 'none', 'stroke-width': 1.8, 'stroke-linecap': 'round' });
    ['M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z', 'M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6l1.4 1.4M17 17l1.4 1.4M5.6 18.4L7 17M17 7l1.4-1.4'].forEach((d) => sunG.append(s('path', { d })));
    const moonG = s('g', { transform: 'translate(' + (C - 9) + ' ' + (C - R + 23) + ') scale(.75)', stroke: 'var(--arc-a)', fill: 'none', 'stroke-width': 1.8, 'stroke-linecap': 'round' });
    moonG.append(s('path', { d: 'M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z' }));
    svg.append(sunG, moonG);
    const arc = s('path', { class: 'arc', stroke: 'url(#' + gid + ')', d: '' });
    const nowDot = s('circle', { class: 'nowdot', r: 4, cx: 0, cy: 0 });
    const target = s('circle', { class: opts.handle ? 'handle' : 'target', r: opts.handle ? 15 : 7, cx: 0, cy: 0 });
    svg.append(arc, nowDot, target);
    function update(targetMin, showArc) {
      arc.setAttribute('d', showArc ? arcPath(opts.nowMin, targetMin) : '');
      const [nx, ny] = pt(opts.nowMin, R); nowDot.setAttribute('cx', nx); nowDot.setAttribute('cy', ny);
      const [tx, ty] = pt(targetMin, R); target.setAttribute('cx', tx); target.setAttribute('cy', ty);
    }
    update(opts.targetMin, opts.showArc);
    return { svg, update };
  }
  function nowMinLocal() { const z = LA.zoned(LA.TZ, LA.nowMs()); return z.h * 60 + z.mi; }

  /* ---------- 오늘 ---------- */
  function nextArmed() {
    let best = null;
    S().alarms.forEach((a) => {
      if (!LA.armed(a)) return;
      const o = LA.nextOcc(a);
      if (o && (!best || o.ms < best.occ.ms)) best = { a, occ: o };
    });
    return best;
  }
  function scrToday(phase) {
    const st = S(), ui = U();
    const root = h('div', { class: 'scr tabbed' });
    root.append(appHead(todayKicker(phase), '오늘', headActs()));
    const nx = nextArmed();
    if (!st.alarms.length) {
      const d = dial24({ nowMin: nowMinLocal(), targetMin: nowMinLocal(), showArc: false });
      root.append(h('section', { class: 'empty' },
        h('div', { class: 'dial', style: { width: '220px', height: '220px' } }, d.svg,
          h('div', { class: 'dial-center' }, h('span', { class: 'k' }, '지금'), h('span', { class: 'tm thin', style: { 'font-size': '3.25rem' } }, LA.localHM(LA.nowMs())))),
        h('h2', null, '첫 알람을 만들어 보세요'),
        h('p', null, '계정 없이 이 기기에서 바로 울려요.'),
        h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'empty-add', onclick: () => M.go('edit', {}) }, icon('plus'), '알람 만들기')));
      return root;
    }
    root.append(hero(nx));
    // 준비 상태 띠
    const issues = LA.readyIssues();
    const READY_NAME = { exact: '정확한 알람', notif: '알림', fullscreen: '전체 화면 알림', volume: '알람 음량', battery: '배터리 최적화', dnd: '방해 금지' };
    root.append(h('button', { class: 'ready-strip glass' + (issues.length ? ' issue' : ''), 'data-k': 'ready-strip', onclick: () => M.sheet('readiness') },
      h('span', { class: 'lead', 'aria-hidden': 'true' }, icon(issues.length ? 'alert' : 'shield', 20)),
      h('span', { class: 'grow' }, issues.length ? '울림 준비 · 확인 필요 ' + issues.length + '개' : '울림 준비 완료',
        h('span', null, issues.length ? issues.map((k) => READY_NAME[k]).join(', ') + ' — 눌러서 해결' : '1분 시험 울림으로 실제 소리를 확인해 보세요')),
      icon('chev', 20)));
    // 필터
    root.append(h('div', { class: 'section' }, seg('알람 종류 필터', [{ v: 'all', label: '전체' }, { v: 'personal', label: '개인' }, { v: 'group', label: '그룹' }], ui.filter,
      (v) => { ui.filter = v; rerender(); }, 'flt')));
    const list = st.alarms.filter((a) => ui.filter === 'all' || a.kind === ui.filter)
      .map((a) => ({ a, o: LA.nextOcc(a) }))
      .sort((x, y) => (LA.armed(y.a) - LA.armed(x.a)) || ((x.o ? x.o.ms : 9e15) - (y.o ? y.o.ms : 9e15)));
    const wrap = h('section', { style: { 'margin-top': '14px' }, 'aria-label': '알람 목록' });
    list.forEach(({ a }) => wrap.append(alarmCard(a)));
    if (!list.length) wrap.append(h('p', { class: 'muted', style: { 'text-align': 'center', padding: '20px' } }, '이 종류의 알람이 없어요.'));
    root.append(wrap);
    return root;
  }
  function hero(nx) {
    const sec = h('section', { class: 'hero', 'aria-labelledby': 'hero-k' });
    if (!nx) {
      const d = dial24({ nowMin: nowMinLocal(), targetMin: nowMinLocal(), showArc: false });
      sec.append(h('div', { class: 'dial', style: { width: '232px', height: '232px' } }, d.svg,
        h('div', { class: 'dial-center' }, h('span', { class: 'k', id: 'hero-k' }, '다음 울림'), h('span', { class: 'tm thin', style: { 'font-size': '2.25rem' } }, '없음'),
          h('span', { class: 'rm' }, '켜진 알람이 없어요'))));
      return sec;
    }
    const { a, occ } = nx;
    const tz = LA.zoned(LA.TZ, occ.ms);
    const targetMin = tz.h * 60 + tz.mi;
    const within = occ.ms - LA.nowMs() < 86400000;
    const d = dial24({ nowMin: nowMinLocal(), targetMin, showArc: within });
    sec.append(h('div', { class: 'dial', style: { width: '244px', height: '244px' } }, d.svg,
      h('div', { class: 'dial-center' },
        h('span', { class: 'k', id: 'hero-k' }, occ.snoozed ? '스누즈 후 다시' : '다음 울림 · ' + LA.dateLabel(occ.ms)),
        h('span', { class: 'tm thin', 'aria-label': LA.spokenTime(tz.h, tz.mi) }, LA.hm(tz.h, tz.mi)),
        h('span', { class: 'rm' }, LA.remainLabel(occ.ms)))));
    sec.append(h('p', { class: 'hname' }, alarmName(a)));
    const b = h('div', { class: 'badges' });
    b.append(a.kind === 'group' ? badge('그룹 · ' + groupName(a), 'group') : badge('개인', null));
    b.append(badge(deviceSummary(a), null));
    if (a.sync === 'pending') b.append(badge('동기화 대기', 'warn'));
    if (a.remoteUnconfirmed) b.append(badge('원격 미확인', 'warn'));
    sec.append(b);
    if (occ.snoozed) {
      sec.append(h('div', { class: 'snz' },
        h('span', { class: 'muted small' }, '스누즈 ' + a.occ.count + '/3회 사용 · ' + LA.localHM(occ.ms) + '에 다시 울려요'),
        h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'ring-again', onclick: () => M.ring(a.id) }, icon('bell', 20), '지금 다시 울리기 (시연)')));
    }
    return sec;
  }
  function deviceSummary(a) {
    const st = S();
    if (!st.loggedIn || a.owner === 'local') return '이 기기';
    const n = st.devices.filter((d) => !d.web && d.receive).length;
    return n > 1 ? '내 기기 ' + n + '대' : '이 기기';
  }
  function alarmCard(a) {
    const armed = LA.armed(a);
    const g = a.kind === 'group' ? LA.group(a.groupId) : null;
    const other = a.tz !== LA.TZ;
    const card = h('article', { class: 'acard glass' + (armed ? '' : ' is-off'), 'data-id': a.id });
    const b = h('span', { class: 'badges' });
    if (g) b.append(badge(g.name, 'group'));
    if (!a.enabled) b.append(badge('꺼짐', 'off'));
    else if (g && !a.participating) b.append(badge('참여 안 함', 'off'));
    if (a.occ && a.occ.state === 'snoozed' && a.occ.until > LA.nowMs()) b.append(badge('스누즈 중 · ' + LA.localHM(a.occ.until), 'warn'));
    if (a.sync === 'pending') b.append(badge('동기화 대기', 'warn'));
    if (a.remoteUnconfirmed) b.append(badge('원격 미확인', 'warn'));
    if (other) { const o = LA.nextOcc(a); b.append(badge((LA.ZONE_NAME[a.tz] || a.tz) + ' 기준 · 서울 ' + (o ? LA.localHM(o.ms) : ''), null)); }
    const main = h('button', { class: 'acard-main', 'data-k': 'row-' + a.id, onclick: () => M.go('edit', { id: a.id }),
      'aria-label': LA.spokenTime(a.hour, a.minute) + ', ' + alarmName(a) + ', ' + LA.daysLabel(a.days) + (armed ? '' : ', 울리지 않음') + '. 편집' },
      h('span', { class: 'tm thin', 'data-vt-time': a.id }, LA.hm(a.hour, a.minute)),
      h('span', { class: 'nm' }, alarmName(a), h('span', { class: 'muted' }, ' · ' + LA.daysLabel(a.days))),
      b.childNodes.length ? b : null);
    const on = g ? a.participating && a.enabled : a.enabled;
    card.append(main, sw(on, alarmName(a) + (g ? ' 내 참여' : ' 켜기'), (v) => M.toggleAlarm(a.id, v), { k: 'sw-' + a.id, disabled: g && !a.enabled }));
    return card;
  }
  M.toggleAlarm = function (id, v) {
    const a = LA.alarm(id);
    if (!a) return;
    if (a.kind === 'group') {
      a.participating = v;
      M.toast(v ? '참여했어요 · 내 기기에 예약했어요' : '참여를 껐어요 · 이 기기에서 바로 취소했어요');
    } else {
      a.enabled = v;
      if (!v) a.occ = { state: 'idle', count: 0, until: 0 };
      const o = v && LA.nextOcc(a);
      M.toast(v ? '켰어요 · ' + LA.remainLabel(o.ms) + ' 울려요' : '껐어요');
    }
    if (S().loggedIn && a.owner !== 'local') markSync(a);
    save();
  };
  function markSync(a) {
    if (!S().online) { a.sync = 'pending'; return; }
    a.sync = 'pending';
    setTimeout(() => { if (S().online) { a.sync = 'synced'; save(); rerender(); } }, 1600);
  }

  /* ---------- 알람 편집 ---------- */
  let dialMem = null; // 마지막으로 그린 편집 다이얼 시각(분) — 다시 그릴 때 손잡이 보간의 시작점
  function startDraft(id) {
    const a = id && LA.alarm(id);
    const d = a ? JSON.parse(JSON.stringify(a)) : LA.newAlarm({ owner: S().loggedIn ? 'account' : 'local', sync: S().loggedIn ? 'synced' : 'local' });
    d._isNew = !a;
    U().draft = d;
  }
  M.draftPhase = function () { const d = U().draft; return d ? LA.phaseOf(d.hour) : 'dawn'; };
  function scrEdit() {
    const d = U().draft, st = S();
    const canDef = d._isNew || LA.canEditDef(d);
    const isGroup = d.kind === 'group';
    const root = h('div', { class: 'scr' });
    root.append(subbar(d._isNew ? '새 알람' : '알람 편집',
      iconBtn('close', '닫기', () => M.back(), 'ed-close'),
      h('button', { class: 'btn btn-primary btn-sm', 'data-k': 'ed-save', onclick: saveDraft }, '저장')));

    // 다이얼
    const nm = nowMinLocal();
    const tmin = d.hour * 60 + d.minute;
    const dl = dial24({ nowMin: nm, targetMin: tmin, showArc: true, handle: canDef });
    const tmEl = h('span', { class: 'tm thin', 'data-vt-time': d.id }, LA.hm(d.hour, d.minute));
    const rmEl = h('span', { class: 'rm' }, '');
    const phaseEl = h('p', { class: 'phase' }, '');
    let lastMin = tmin;
    /* vis: 손잡이·호만 그릴 실수 분(관성·보간 중). 하늘은 움직인 방향(시계/반시계)의 경로로 바뀐다 */
    function refresh(full, vis) {
      tmEl.textContent = LA.hm(d.hour, d.minute);
      const o = LA.nextOcc(Object.assign({}, d, { occ: null }));
      rmEl.textContent = o ? LA.remainLabel(o.ms) + ' 울려요' : '';
      const ph = LA.phaseOf(d.hour);
      phaseEl.textContent = LA.PHASE_DESC[ph];
      dl.update(vis != null ? vis : d.hour * 60 + d.minute, true);
      dialEl.setAttribute('aria-valuenow', String(d.hour * 60 + d.minute));
      dialEl.setAttribute('aria-valuetext', LA.spokenTime(d.hour, d.minute));
      const cur = d.hour * 60 + d.minute;
      const delta = ((cur - lastMin + 720 + 1440) % 1440) - 720;
      lastMin = cur;
      LA.app.setSky(ph, delta ? { dir: delta > 0 ? 1 : -1 } : null);
      if (full) rerender();
    }
    const dialEl = h('div', { class: 'dial', style: { width: '280px', height: '280px' }, role: canDef ? 'slider' : 'img', tabindex: canDef ? '0' : null, 'data-k': 'ed-dial',
      'data-vt-dial': d._isNew ? 'new' : null,
      'aria-label': canDef ? '울릴 시각 (화살표 5분, Page Up/Down 1시간)' : '울릴 시각 ' + LA.spokenTime(d.hour, d.minute),
      'aria-valuemin': canDef ? '0' : null, 'aria-valuemax': canDef ? '1435' : null },
      dl.svg, h('div', { class: 'dial-center' }, h('span', { class: 'k' }, '울릴 시각'), tmEl, rmEl));
    if (canDef) {
      const wrap = (m) => ((m % 1440) + 1440) % 1440;
      /* track: 끌기·관성처럼 손잡이가 이미 그 자리에 있으면 다시 그릴 때 보간하지 않는다 */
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
        samples.push({ t: e.timeStamp, m: m + Math.round((ref - m) / 1440) * 1440 }); // 0/24시 경계를 넘어도 이어지게
        if (samples.length > 8) samples.shift();
        setMin(Math.round(m / 5) * 5, false, true);
      };
      dialEl.addEventListener('pointerdown', (e) => {
        if (spin) { spin.cancel(); spin = null; }
        dragging = true; samples = []; dialEl.setPointerCapture(e.pointerId); move(e);
      });
      dialEl.addEventListener('pointermove', (e) => { if (dragging) move(e); });
      /* 손을 뗀 속도(최근 100ms)가 빠르면 관성으로 더 돌다 5분 눈금에 멈춘다(최대 ±4시간) */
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
    root.append(h('section', { class: 'edit-dial-wrap' }, dialEl, phaseEl));
    refresh(false);
    // 키보드·▲▼로 바뀐 시각: 손잡이와 호가 짧은 길로 돌아간다(글자는 바로 바뀜)
    const prevMin = dialMem && dialMem.id === d.id ? dialMem.min : null;
    dialMem = { id: d.id, min: tmin };
    if (prevMin != null && prevMin !== tmin) {
      const diff = ((tmin - prevMin + 720 + 1440) % 1440) - 720;
      LA.motion.tween(tmin - diff, tmin, 300, (m) => dl.update(((m % 1440) + 1440) % 1440, true));
    }
    if (canDef) {
      root.append(h('div', { class: 'steppers' }, stepper('시', d.hour, 23, (v) => { d.hour = v; refresh(true); }), stepper('분', d.minute, 59, (v) => { d.minute = v; refresh(true); })));
    }
    if (!canDef) {
      root.append(h('div', { class: 'note glass', style: { 'margin-top': '16px' } }, icon('lock', 20),
        h('span', null, h('b', null, '일정은 그룹 관리자만 바꿀 수 있어요. '), '아래의 내 참여·소리·스누즈·범위·수신 동의만 바꿀 수 있어요.')));
    }

    // 요일
    const daysSec = h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, '반복'), h('span', { class: 'muted' }, LA.daysLabel(d.days))));
    const dayRow = h('div', { class: 'days', role: 'group', 'aria-label': '반복 요일' });
    [1, 2, 3, 4, 5, 6, 0].forEach((i) => {
      const on = d.days.indexOf(i) >= 0;
      dayRow.append(h('button', { class: 'day', 'aria-pressed': on ? 'true' : 'false', 'aria-label': LA.DOW_FULL[i], disabled: !canDef, 'data-k': 'day-' + i,
        onclick: () => { d.days = on ? d.days.filter((x) => x !== i) : d.days.concat(i); rerender(); } }, LA.DOW[i]));
    });
    daysSec.append(dayRow);
    if (canDef) {
      const pre = h('div', { class: 'chips', style: { 'margin-top': '10px' } });
      [['매일', [0, 1, 2, 3, 4, 5, 6]], ['평일', [1, 2, 3, 4, 5]], ['주말', [0, 6]], ['한 번', []]].forEach(([t, v]) => {
        const on = d.days.slice().sort().join() === v.slice().sort().join();
        pre.append(h('button', { class: 'chip', 'aria-pressed': on ? 'true' : 'false', 'data-k': 'pre-' + t, onclick: () => { d.days = v.slice(); rerender(); } }, t));
      });
      daysSec.append(pre);
    }
    root.append(daysSec);

    // 이름
    root.append(h('section', { class: 'section' }, h('label', { class: 'lbl', for: 'ed-name' }, '이름'),
      h('input', { class: 'field', id: 'ed-name', 'data-k': 'ed-name', maxlength: '40', placeholder: '예: 출근 준비', value: d.name, disabled: !canDef, autocomplete: 'off',
        oninput: (e) => { d.name = e.target.value; } })));

    // 종류
    const kindSec = h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, '누구와 울릴까요')));
    const groupsAdmin = st.groups.filter((g) => g.role === 'owner' || g.role === 'admin');
    const groupWhy = !st.loggedIn ? '그룹 알람은 로그인(만 16세 이상) 후 만들 수 있어요' : !groupsAdmin.length ? '관리자인 그룹이 없어요' : null;
    kindSec.append(seg('알람 종류', [{ v: 'personal', label: '개인', disabled: !d._isNew && d.kind !== 'personal', why: '저장된 알람의 종류는 바꿀 수 없어요' }, { v: 'group', label: '그룹', disabled: !d._isNew || !!groupWhy, why: !d._isNew ? '저장된 알람의 종류는 바꿀 수 없어요' : groupWhy }], d.kind,
      (v) => { d.kind = v; if (v === 'group') { d.groupId = d.groupId || groupsAdmin[0].id; d.participating = false; d.owner = 'group'; } else { d.groupId = null; d.participating = true; d.owner = st.loggedIn ? 'account' : 'local'; d.dismissScope = 'self'; d.snoozeScope = 'self'; d.allowRemoteDismiss = false; d.allowRemoteSnooze = false; } rerender(); }, 'kind'));
    if (groupWhy && d._isNew) {
      kindSec.append(h('p', { class: 'muted small', style: { margin: '10px 4px 0' } }, groupWhy + '.'),
        !st.loggedIn ? h('button', { class: 'btn btn-text', 'data-k': 'ed-login', onclick: () => M.sheet('age', { then: 'edit' }) }, '계정으로 시작하기 (만 16세 이상)') : null);
    }
    if (isGroup && d._isNew) {
      const gc = h('div', { class: 'chips', role: 'radiogroup', 'aria-label': '그룹 선택', style: { 'margin-top': '10px' } });
      groupsAdmin.forEach((g) => gc.append(h('button', { class: 'chip', role: 'radio', 'aria-checked': d.groupId === g.id ? 'true' : 'false', 'data-k': 'gpick-' + g.id,
        onclick: () => { d.groupId = g.id; rerender(); }, onkeydown: (e) => radioKeys(e, gc) }, g.name)));
      kindSec.append(gc, h('p', { class: 'muted small', style: { margin: '10px 4px 0' } }, '참여는 멤버마다 따로 켜요. 만든 사람도 기본은 꺼짐이에요.'));
    } else if (isGroup) {
      kindSec.append(h('p', { class: 'muted small', style: { margin: '10px 4px 0' } }, '그룹 · ' + groupName(d) + ' · 일정 rev ' + d.revision));
    }
    root.append(kindSec);

    // 다음 울림 미리보기
    const occs = LA.nextOccs(Object.assign({}, d, { occ: null }), 3);
    const prev = h('div', { class: 'card glass' });
    occs.forEach((o) => prev.append(h('div', { class: 'occ-row' }, h('span', { class: 'num' }, LA.dateLabel(o.ms) + ' ' + LA.localHM(o.ms)), h('span', { class: 'r' }, LA.remainLabel(o.ms)))));
    if (!occs.length) prev.append(h('p', { class: 'desc' }, '울릴 날이 없어요.'));
    if (d.tz !== LA.TZ) prev.append(h('p', { class: 'desc', style: { 'margin-top': '8px' } }, (LA.ZONE_NAME[d.tz] || d.tz) + ' ' + LA.hm(d.hour, d.minute) + ' 기준 · 위 시각은 서울(이 기기 시간대)로 바꾼 값이에요.'));
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, '다음 울림'), h('span', { class: 'muted' }, '시간대 · ' + (LA.ZONE_NAME[d.tz] || d.tz))), prev));

    // 소리·스누즈
    const snd = h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, '이 기기에서 울리는 방식'), h('span', { class: 'muted' }, '내 설정')));
    snd.append(seg('소리와 진동', [{ v: 'both', label: '소리+진동' }, { v: 'sound', label: '소리' }, { v: 'vibrate', label: '진동' }], d.sound, (v) => { d.sound = v; rerender(); }, 'snd'));
    snd.append(h('div', { style: { height: '10px' } }), seg('스누즈 간격', [{ v: 5, label: '5분' }, { v: 10, label: '10분' }, { v: 15, label: '15분' }], d.snoozeMin, (v) => { d.snoozeMin = v; rerender(); }, 'snzmin'));
    snd.append(h('p', { class: 'muted small', style: { margin: '10px 4px 0' } }, '스누즈는 회차당 최대 3회 · 10분 동안 응답이 없으면 자동으로 멈춰요.'));
    root.append(snd);

    // 범위·동의
    if (isGroup) root.append(groupScopeSection(d));
    else root.append(h('section', { class: 'section' }, h('div', { class: 'note glass' }, icon('phone', 20),
      h('span', null, h('b', null, '개인 알람의 해제·스누즈는 내 기기에만 적용돼요. '), '그룹에는 보이지 않아요.'))));

    // 적용 기기
    const devs = st.loggedIn && d.owner !== 'local' ? st.devices.filter((x) => !x.web && x.receive) : [{ name: 'Pixel 8', current: true }];
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, '울릴 기기')),
      h('div', { class: 'list glass' }, devs.map((x) => h('div', { class: 'row' }, icon(x.kind === 'tablet' ? 'tablet' : 'phone', 22),
        h('div', { class: 'grow' }, h('div', { class: 't1' }, x.name + (x.current ? ' · 이 기기' : '')),
          h('div', { class: 't2' }, x.current ? '저장 즉시 이 기기에 예약' : x.applied === false ? '다음 접속 때 적용(적용 대기)' : '동기화 후 적용')))),
        st.devices.some((x) => x.web) && st.loggedIn ? h('div', { class: 'row' }, icon('globe', 22), h('div', { class: 'grow' }, h('div', { class: 't1' }, '웹 브라우저'), h('div', { class: 't2' }, '관리 전용 · 알람이 울리지 않아요'))) : null)));

    if (!d._isNew && canDef) {
      root.append(h('div', { class: 'section', style: { 'text-align': 'center' } }, h('button', { class: 'btn btn-danger', 'data-k': 'ed-del', onclick: () => M.sheet('delete', { id: d.id }) }, icon('trash', 20), '알람 삭제')));
    }
    return root;
  }
  function stepper(unit, val, max, set) {
    const inp = h('input', { type: 'number', inputmode: 'numeric', min: '0', max: String(max), value: LA.pad(val), 'aria-label': unit, class: 'thin num', 'data-k': 'st-' + unit,
      onchange: (e) => { let v = parseInt(e.target.value, 10); if (isNaN(v)) v = val; v = Math.max(0, Math.min(max, v)); set(v); } });
    return h('div', { class: 'stepper glass' },
      iconBtn('minus', unit + ' 줄이기', () => set((val - 1 + max + 1) % (max + 1)), 'st-' + unit + '-m'),
      inp, h('span', { class: 'unit', 'aria-hidden': 'true' }, unit),
      iconBtn('plus', unit + ' 늘리기', () => set((val + 1) % (max + 1)), 'st-' + unit + '-p'));
  }
  function groupScopeSection(d) {
    const sec = h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, '그룹에서 나의 설정'), h('span', { class: 'muted' }, '나만 바꿀 수 있어요')));
    const card = h('div', { class: 'card glass' });
    card.append(h('div', { class: 'opt' },
      h('div', { class: 'grow' }, h('div', { class: 't1', id: 'lb-part' }, '이 알람에 참여'), h('div', { class: 't2' }, '켜야 내 기기에서 울려요. 가입만으로는 켜지지 않아요.')),
      sw(d.participating, '이 알람에 참여', (v) => { d.participating = v; rerender(); }, { k: 'ed-part' })));
    sec.append(card);

    const sc = h('div', { class: 'card glass', style: { 'margin-top': '12px' } });
    sc.append(h('h3', null, '내가 누를 때 어디까지 멈출까요'), h('p', { class: 'desc' }, '해제와 스누즈를 따로 정해요. 울림 화면에서 몰래 바뀌지 않아요.'));
    const blk = (title, key, consentKey, what) => {
      const can = d[consentKey];
      const why = '‘' + what + ' 받기 허용’을 켜야 그룹 전체로 보낼 수 있어요';
      const descId = 'why-' + key;
      return h('div', { class: 'scope-blk' }, h('div', { class: 't1' }, title),
        seg(title, [{ v: 'self', label: '내 기기만' }, { v: 'group', label: '그룹 전체', disabled: !can, why, desc: can ? null : descId }], d[key], (v) => { d[key] = v; rerender(); }, 'sc-' + key),
        h('p', { class: 't2', id: descId }, can ? (d[key] === 'group' ? '그룹 전체 = 같은 동의를 켠 참여 멤버만. 모두에게 즉시 전달된다고 보장하지 않아요.' : '내 폰·태블릿 등 내 기기만 멈춰요.') : why + '.'));
    };
    sc.append(blk('해제 범위', 'dismissScope', 'allowRemoteDismiss', '해제'), blk('스누즈 범위', 'snoozeScope', 'allowRemoteSnooze', '스누즈'));
    sec.append(sc);

    const cc = h('div', { class: 'card glass', style: { 'margin-top': '12px' } });
    cc.append(h('h3', null, '다른 멤버가 내 알람을 멈추는 것'), h('p', { class: 'desc' }, '기본은 꺼짐이에요. 켜면 늦잠 위험이 생겨요.'));
    cc.append(h('div', { class: 'opt' }, h('div', { class: 'grow' }, h('div', { class: 't1' }, '해제 받기 허용'), h('div', { class: 't2' }, '동의한 멤버의 그룹 해제가 내 기기에서도 울림을 멈춰요.')),
      sw(d.allowRemoteDismiss, '다른 멤버가 내 알람을 해제하는 것 허용', (v) => consentChange(d, 'dismiss', v), { k: 'ed-rd' })));
    cc.append(h('div', { class: 'opt' }, h('div', { class: 'grow' }, h('div', { class: 't1' }, '스누즈 받기 허용'), h('div', { class: 't2' }, '지금 울리는 중일 때만 · 회차당 원격 최대 2회 · 내가 직접 쓸 1회는 항상 남겨요.')),
      sw(d.allowRemoteSnooze, '다른 멤버가 내 알람을 스누즈하는 것 허용', (v) => consentChange(d, 'snooze', v), { k: 'ed-rs' })));
    sec.append(cc);
    return sec;
  }
  function consentChange(d, type, v) {
    if (v) { M.sheet('consent', { type }); return; }
    if (type === 'dismiss') { d.allowRemoteDismiss = false; d.dismissScope = 'self'; }
    else { d.allowRemoteSnooze = false; d.snoozeScope = 'self'; }
    M.toast('철회했어요 · 이 기기는 바로 막고, 꺼져 있는 기기는 연결되면 반영돼요');
  }
  function saveDraft() {
    const d = U().draft, st = S();
    const clean = Object.assign({}, d); delete clean._isNew;
    clean.occ = { state: 'idle', count: 0, until: 0 };
    if (d._isNew) { clean.enabled = true; st.alarms.push(clean); }
    else {
      const i = st.alarms.findIndex((x) => x.id === d.id);
      const old = st.alarms[i];
      const defChanged = old.hour !== d.hour || old.minute !== d.minute || old.days.join() !== d.days.join() || old.name !== d.name;
      if (defChanged) clean.revision = old.revision + 1;
      clean.occ = old.occ;
      st.alarms[i] = clean;
    }
    const a = LA.alarm(clean.id);
    if (st.loggedIn && a.owner !== 'local') markSync(a);
    save();
    const o = LA.nextOcc(a);
    U().route = { name: 'today' }; U().stack = []; U().draft = null;
    const msg = a.kind === 'group' && !a.participating ? '저장했어요 · 참여를 켜야 내 기기에서 울려요'
      : o ? '저장했어요 · ' + LA.remainLabel(o.ms) + ' 울려요' : '저장했어요';
    if (!st.onboarded) { st.onboarded = true; save(); M.toast(msg); M.sheet('readiness', { first: true }); return; }
    M.toast(msg);
  }

  /* ---------- 울림 ---------- */
  M.ring = function (id, opts) {
    const st = S(), ui = U();
    let aid = id;
    if (!aid && !(opts && opts.test)) { const nx = nextArmed(); aid = nx ? nx.a.id : (st.alarms[0] && st.alarms[0].id); }
    if (!aid && !(opts && opts.test)) { M.toast('울릴 알람이 없어요 · 먼저 알람을 만들어 주세요'); return; }
    if (ui.route.name !== 'ring') ui.stack.push(ui.route);
    ui.ring = { alarmId: aid, test: !!(opts && opts.test), started: Date.now() };
    ui.route = { name: 'ring' };
    ui.sheet = null;
    const a = aid && LA.alarm(aid);
    if (a) a.occ = Object.assign({ count: 0 }, a.occ, { state: 'ringing' });
    rerender();
  };
  function scrRing() {
    const ui = U(), st = S(), R = ui.ring;
    const a = R.test ? { name: '1분 시험 울림', kind: 'personal', hour: 0, minute: 0, snoozeMin: 5, occ: { count: 0 }, dismissScope: 'self', snoozeScope: 'self', days: [] } : LA.alarm(R.alarmId);
    const z = LA.zoned(LA.TZ, LA.nowMs());
    const hh = R.test ? z.h : a.hour, mm = R.test ? z.mi : a.minute;
    const locked = ui.ringLocked;
    const g = a.kind === 'group' ? LA.group(a.groupId) : null;
    const used = (a.occ && a.occ.count) || 0;
    const left = 3 - used;
    const elapsed = Math.floor((Date.now() - R.started) / 1000);
    const root = h('div', { class: 'ring-scr', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-title', 'aria-describedby': 'ring-meta' });
    const top = h('div', { class: 'ring-top' }, badge('울리는 중', 'warn'));
    if (!locked) top.append(g ? badge('그룹 · ' + g.name, 'group') : badge(R.test ? '시험' : '개인', null));
    if (!st.online) top.append(badge('오프라인', 'warn'));
    root.append(top);

    // 링(SVG, 12시에서 시계 방향으로 그려짐) + 호흡·궤도 점(HTML 층, 합성 전용). 궤도 점 = 10분 자동 종료 진행
    const svg = s('svg', { viewBox: '0 0 292 292', 'aria-hidden': 'true' },
      s('circle', { class: 'track', cx: 146, cy: 146, r: 140, pathLength: 1, transform: 'rotate(-90 146 146)' }));
    root.append(h('div', { class: 'ring-dial' }, svg,
      h('span', { class: 'ring-halo', 'aria-hidden': 'true' }),
      h('span', { class: 'ring-orbit-in', 'aria-hidden': 'true' },
        h('span', { class: 'ring-orbit', style: { 'animation-delay': '-' + elapsed + 's' } }, h('i', { class: 'ring-sun' }))),
      h('div', { class: 'ring-time', role: 'img', 'aria-label': LA.spokenTime(hh, mm) }, h('span', { class: 'hh num' }, LA.pad(hh)), h('span', { class: 'mm num' }, LA.pad(mm)))));
    root.append(h('h1', { class: 'ring-name', id: 'ring-title', tabindex: '-1' }, locked ? '알람' : alarmName(a)));
    root.append(h('p', { class: 'ring-meta', id: 'ring-meta' }, locked ? '자세한 내용은 잠금 해제 후 보여요' : (R.test ? '실제 소리가 들리는지 확인하세요' : LA.daysLabel(a.days) + ' · 스누즈 ' + used + '/3회 사용')));
    if (!locked && !R.test && (a.dismissScope === 'group' || a.snoozeScope === 'group')) {
      root.append(h('p', { class: 'ring-note glass' }, st.online ? '그룹 전체는 같은 동의를 켠 참여 멤버에게만 보내요. 받은 기기만 멈추고, 결과는 늦게 확인될 수 있어요.'
        : '오프라인이에요. 이 기기 해제는 바로 되고, 그룹 전달은 연결되면 시도해요.'));
    } else if (!st.online && !locked) {
      root.append(h('p', { class: 'ring-note glass' }, '오프라인이어도 이 기기의 해제·스누즈는 바로 돼요.'));
    }

    const acts = h('div', { class: 'ring-actions' });
    if (!R.test) {
      const dots = h('span', { class: 'snz-dots', 'aria-hidden': 'true' }, [0, 1, 2].map((i) => h('i', { class: i < used ? 'used' : '' })));
      const snzScope = locked ? '' : scopeLabel(a.snoozeScope) + ' · ';
      acts.append(h('button', { class: 'rbtn rbtn-snooze', 'data-k': 'ring-snooze', disabled: left <= 0, onclick: (e) => { LA.motion.mark('snooze', e.currentTarget); M.snooze(); },
        'aria-label': left > 0 ? '스누즈 ' + a.snoozeMin + '분, ' + (locked ? '' : scopeLabel(a.snoozeScope) + ', ') + '남은 ' + left + '회' : '스누즈 3회를 모두 사용했어요' },
        h('span', { class: 'l1' }, left > 0 ? '스누즈 ' + a.snoozeMin + '분' : '스누즈를 모두 썼어요'),
        h('span', { class: 'l2' }, snzScope + '남은 ' + left + '회', dots)));
    }
    const dScope = R.test ? '이 기기' : locked ? '' : scopeLabel(a.dismissScope);
    acts.append(h('button', { class: 'rbtn rbtn-dismiss', 'data-k': 'ring-dismiss', onclick: (e) => { LA.motion.mark('dismiss', e.currentTarget); M.dismiss(R.test ? 'device' : a.dismissScope); },
      'aria-label': '해제' + (dScope ? ', ' + dScope : '') },
      h('span', { class: 'l1' }, '해제'), dScope ? h('span', { class: 'l2' }, dScope) : null));
    const esc = h('div', { class: 'ring-escape' });
    if (!R.test && (a.dismissScope === 'group' || locked)) esc.append(h('button', { class: 'btn btn-text', 'data-k': 'ring-device', onclick: (e) => { LA.motion.mark('dismiss', e.currentTarget); M.dismiss('device'); } }, '이 기기만 해제'));
    if (ui.ringMulti && !R.test) esc.append(h('button', { class: 'btn btn-text', 'data-k': 'ring-all', onclick: (e) => { LA.motion.mark('dismiss', e.currentTarget); M.dismiss('device', { all: true }); } }, '내 현재 알람 모두 해제 (이 기기만)'));
    if (esc.childNodes.length) acts.append(esc);
    acts.append(h('p', { class: 'ring-foot' }, h('span', { 'data-live': 'countdown' }, countdownText(elapsed)), ' 후 자동 종료'));
    root.append(acts);
    return root;
  }
  function countdownText(elapsed) { const r = Math.max(0, 600 - elapsed); return Math.floor(r / 60) + ':' + LA.pad(r % 60); }
  M.tickRing = function () {
    const R = U().ring;
    if (!R || U().route.name !== 'ring') return;
    const el = document.querySelector('[data-live=countdown]');
    const elapsed = Math.floor((Date.now() - R.started) / 1000);
    if (el) el.textContent = countdownText(elapsed);
    if (elapsed >= 600) M.timeout();
  };
  function addHist(e) { S().history.unshift(Object.assign({ id: LA.uid('h'), at: LA.nowMs(), source: 'device' }, e)); }
  function leaveRing() {
    const ui = U();
    ui.ring = null;
    let prev = ui.stack.pop();
    while (prev && (prev.name === 'ring' || prev.name === 'edit')) prev = ui.stack.pop();
    ui.route = prev || { name: 'today' };
  }
  M.dismiss = function (scope, opts) {
    const ui = U(), st = S(), R = ui.ring;
    if (!R) return;
    if (R.test) {
      leaveRing(); save();
      M.sheet('heard');
      return;
    }
    const a = LA.alarm(R.alarmId);
    const real = scope === 'device' ? 'device' : a.dismissScope;
    a.occ = { state: 'done', count: 0, until: 0 };
    addHist({ alarmId: a.id, name: alarmName(a), kind: 'dismiss', scope: real });
    if (opts && opts.all) st.alarms.forEach((x) => { if (x !== a && x.occ && (x.occ.state === 'ringing' || x.occ.state === 'snoozed')) x.occ = { state: 'done', count: 0, until: 0 }; });
    leaveRing();
    save();
    const g = a.kind === 'group' && LA.group(a.groupId);
    if (g && st.groupOcc[g.id] && g.shareResponse) { st.groupOcc[g.id].responses.me = { kind: 'dismiss', at: LA.localHM(LA.nowMs()) }; st.groupOcc[g.id].updated = LA.localHM(LA.nowMs()); }
    if (real === 'group' && g) {
      if (!st.online) { M.toast('이 기기는 멈췄어요 · 그룹 전달은 연결되면 시도해요'); return; }
      M.toast('해제했어요 · 동의한 멤버에게 전달 중…');
      setTimeout(() => {
        const occ = st.groupOcc[g.id];
        if (occ && occ.alarmId === a.id) {
          g.members.forEach((m) => { const r = occ.responses[m.id]; if (m.id !== 'me' && m.share && r && r.kind === 'ringing') occ.responses[m.id] = { kind: 'applied', by: '지윤', at: LA.localHM(LA.nowMs()) }; });
          occ.updated = LA.localHM(LA.nowMs());
        }
        save(); M.toast('전달했어요 · 결과는 받은 기기에서 확인되는 대로 보여요');
      }, 1500);
      return;
    }
    M.toast(opts && opts.all ? '이 기기의 현재 알람을 모두 해제했어요' : real === 'device' && a.dismissScope === 'group' ? '이 기기만 해제했어요 · 그룹에는 보내지 않았어요' : '해제했어요 · 기록에 남겼어요');
  };
  M.snooze = function () {
    const ui = U(), st = S(), R = ui.ring;
    const a = LA.alarm(R.alarmId);
    const used = (a.occ && a.occ.count) || 0;
    if (used >= 3) return;
    a.occ = { state: 'snoozed', count: used + 1, until: LA.nowMs() + a.snoozeMin * 60000 };
    addHist({ alarmId: a.id, name: alarmName(a), kind: 'snooze', n: used + 1, mins: a.snoozeMin, scope: a.snoozeScope });
    const g = a.kind === 'group' && LA.group(a.groupId);
    if (g && st.groupOcc[g.id] && g.shareResponse) st.groupOcc[g.id].responses.me = { kind: 'snooze', n: used + 1, at: LA.localHM(LA.nowMs()) };
    leaveRing();
    save();
    M.toast(a.snoozeScope === 'group' ? a.snoozeMin + '분 스누즈 · 지금 울리는 동의 멤버에게만 보내요' : a.snoozeMin + '분 뒤에 다시 울려요 · 남은 스누즈 ' + (2 - used) + '회');
  };
  M.timeout = function () {
    const R = U().ring;
    if (!R) return;
    if (!R.test) { const a = LA.alarm(R.alarmId); a.occ = { state: 'done', count: 0, until: 0 }; addHist({ alarmId: a.id, name: alarmName(a), kind: 'timeout' }); }
    leaveRing(); save();
    M.toast('10분 동안 응답이 없어 자동으로 멈췄어요');
  };

  /* ---------- 함께 ---------- */
  function nextOfGroup(g) {
    let best = null;
    S().alarms.filter((a) => a.groupId === g.id && a.enabled).forEach((a) => { const o = LA.nextOcc(a); if (o && (!best || o.ms < best.o.ms)) best = { a, o }; });
    return best;
  }
  const ROLE = { owner: '소유자', admin: '관리자', member: '멤버' };
  function scrTogether() {
    const st = S();
    const root = h('div', { class: 'scr tabbed' });
    root.append(appHead(st.loggedIn ? '그룹 ' + st.groups.length + '개' : '그룹 알람', '함께', headActs()));
    if (!st.loggedIn) {
      root.append(h('section', { class: 'empty' },
        h('div', { style: { display: 'flex', 'justify-content': 'center' } }, orb(['#FFE3CF', '#F09A8C', '#5A3F8C'], 72), h('span', { style: { 'margin-inline-start': '-16px', display: 'inline-flex' } }, orb(['#E2E8FF', '#8FA2F5', '#3A2F86'], 72))),
        h('h2', null, '함께 깨우고, 각자 끄기'),
        h('p', null, '그룹은 계정이 있어야 해요. 만 16세 이상인지 묻고 Google로 로그인해요. 이 기기의 알람은 로그인 없이도 계속 쓸 수 있어요.'),
        h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'tg-login', onclick: () => M.sheet('age', { then: 'together' }) }, '계정으로 시작 (만 16세 이상)'),
        h('button', { class: 'btn btn-text', style: { 'margin-top': '8px' }, 'data-k': 'tg-link', onclick: () => M.go('invite', { id: 'inv-camp' }) }, icon('link', 20), '초대 링크로 열기 (시연)')));
      return root;
    }
    st.invites.forEach((inv) => root.append(h('section', { class: 'section', style: { 'margin-top': '14px' } },
      h('div', { class: 'invite-card glass' }, orb(inv.group.orb, 52, '', inv.group.id),
        h('div', { class: 'grow' }, h('div', { class: 't1' }, inv.inviter + '님의 초대 · ' + inv.group.name), h('div', { class: 't2' }, '멤버 ' + inv.group.memberCount + '명 · ' + inv.expiresDays + '일 후 만료')),
        h('button', { class: 'btn btn-primary btn-sm', 'data-k': 'inv-' + inv.id, onclick: () => M.go('invite', { id: inv.id }) }, '보기')))));
    const sec = h('section', { class: 'section', 'aria-label': '내 그룹' });
    st.groups.forEach((g) => {
      const nx = nextOfGroup(g);
      const mine = st.alarms.filter((a) => a.groupId === g.id);
      const on = mine.filter((a) => a.participating).length;
      const card = h('button', { class: 'gcard glass', 'data-k': 'grp-' + g.id, onclick: () => M.go('group', { id: g.id }),
        'aria-label': g.name + ', 멤버 ' + g.members.length + '명, 참여 ' + on + '/' + mine.length + (nx ? ', 다음 ' + LA.dateLabel(nx.o.ms) + ' ' + LA.localHM(nx.o.ms) : '') },
        h('span', { class: 'top' }, orb(g.orb, 56, '', g.id),
          h('span', null, h('span', { class: 'nm', style: { display: 'block' } }, g.name), h('span', { class: 'sub', style: { display: 'block' } }, '멤버 ' + g.members.length + '명 · 나는 ' + ROLE[g.role])),
          nx ? h('span', { class: 'nx' }, h('span', { class: 'tm thin', style: { display: 'block' } }, LA.localHM(nx.o.ms)), h('span', { class: 'd', style: { display: 'block' } }, LA.shortDate(nx.o.ms) + ' · ' + alarmName(nx.a))) : null),
        h('span', { class: 'bot' }, badge('내 참여 ' + on + '/' + mine.length, on ? 'ok' : 'off'), badge(g.shareResponse ? '내 응답 공개' : '내 응답 비공개', g.shareResponse ? 'group' : 'off')));
      sec.append(card);
    });
    if (!st.groups.length) sec.append(h('p', { class: 'muted', style: { 'text-align': 'center' } }, '아직 그룹이 없어요. 초대 링크로 참여하거나 새로 만들어 보세요.'));
    root.append(sec);
    root.append(h('div', { class: 'section', style: { display: 'flex', gap: '10px' } },
      h('button', { class: 'btn btn-glass', style: { flex: '1' }, 'data-k': 'tg-new', onclick: () => M.toast('그룹 만들기는 이 시안에서 생략했어요') }, icon('plus', 20), '그룹 만들기'),
      h('button', { class: 'btn btn-glass', style: { flex: '1' }, 'data-k': 'tg-link2', onclick: () => M.go('invite', { id: 'inv-camp' }) }, icon('link', 20), '초대 링크')));
    return root;
  }

  function respLabel(r) {
    if (!r || r.kind === 'none') return ['아직 응답 없음', ''];
    if (r.kind === 'dismiss') return ['해제', r.at + ' · 본인'];
    if (r.kind === 'snooze') return ['스누즈 ' + r.n + '회', r.at + ' · 본인'];
    if (r.kind === 'ringing') return ['울리는 중', r.at + '부터'];
    if (r.kind === 'applied') return ['그룹 명령 적용', r.by + '님의 해제 · ' + r.at];
    return ['', ''];
  }
  function scrGroup() {
    const st = S(), g = LA.group(U().route.id);
    if (!g) return scrTogether();
    const root = h('div', { class: 'scr' });
    root.append(subbar(g.name, iconBtn('back', '뒤로', () => M.back(), 'gd-back')));
    root.append(h('section', { class: 'ghero' }, orb(g.orb, 92, '', g.id), h('h2', null, g.name), h('p', null, '멤버 ' + g.members.length + '명 · 나는 ' + ROLE[g.role])));
    const occ = st.groupOcc[g.id];
    if (occ) {
      const a = LA.alarm(occ.alarmId);
      const card = h('div', { class: 'card glass' });
      card.append(h('div', { class: 'section-h', style: { margin: '0 0 6px' } }, h('h3', { style: { margin: 0 } }, (a ? alarmName(a) : '알람') + ' · ' + occ.label), h('span', { class: 'muted small' }, occ.updated + ' 업데이트')));
      const shown = g.members.filter((m) => (m.id === 'me' ? g.shareResponse : m.share));
      const hidden = g.members.length - shown.length;
      shown.forEach((m) => {
        const [t1, t2] = respLabel(occ.responses[m.id]);
        card.append(h('div', { class: 'resp' }, orb(g.orb, 36, m.ini), h('div', { class: 'grow' }, h('div', { class: 't1' }, m.name), h('div', { class: 't2' }, ROLE[m.role])),
          h('div', { class: 'st' }, t1, t2 ? h('small', null, t2) : null)));
      });
      if (hidden > 0) card.append(h('div', { class: 'resp private' }, h('span', { class: 'lockcircle', 'aria-hidden': 'true' }, icon('lock', 18)),
        h('div', { class: 'grow' }, h('div', { class: 't1' }, hidden + '명은 현황을 공개하지 않아요'), h('div', { class: 't2' }, '공개는 멤버마다 직접 켜요 · 기본 꺼짐'))));
      root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, '지금 회차 응답'), h('span', { class: 'muted' }, '공개한 멤버만')), card));
    }
    // 알람·참여
    const al = st.alarms.filter((a) => a.groupId === g.id);
    const list = h('div', { class: 'list glass' });
    al.forEach((a) => list.append(h('div', { class: 'row' },
      h('button', { class: 'row-btn grow', style: { 'min-height': '56px' }, 'data-k': 'ga-' + a.id, onclick: () => M.go('edit', { id: a.id }), 'aria-label': LA.spokenTime(a.hour, a.minute) + ' ' + alarmName(a) + ' 설정' },
        h('div', { class: 't1' }, h('span', { class: 'thin', 'data-vt-time': a.id, style: { 'font-size': '1.75rem', 'margin-inline-end': '10px', 'vertical-align': '-3px', display: 'inline-block' } }, LA.hm(a.hour, a.minute)), alarmName(a)),
        h('div', { class: 't2' }, LA.daysLabel(a.days) + ' · 해제 ' + scopeLabel(a.dismissScope) + ' · 스누즈 ' + scopeLabel(a.snoozeScope))),
      sw(a.participating, alarmName(a) + ' 내 참여', (v) => M.toggleAlarm(a.id, v), { k: 'gsw-' + a.id }))));
    if (!al.length) list.append(h('div', { class: 'row' }, h('div', { class: 'grow t2' }, '아직 알람이 없어요.')));
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, '알람과 내 참여'), h('span', { class: 'muted' }, '참여 기본 꺼짐')), list));
    // 공개 설정
    root.append(h('section', { class: 'section' }, h('div', { class: 'card glass' }, h('div', { class: 'opt' },
      h('div', { class: 'grow' }, h('div', { class: 't1' }, '내 해제·스누즈를 그룹에 공개'), h('div', { class: 't2' }, '꺼 두면 멤버에게 ‘현황 비공개’로만 보여요. 끄면 지난 기록도 그룹에서 숨겨요.')),
      sw(g.shareResponse, '내 해제·스누즈를 그룹에 공개', (v) => { if (v) M.sheet('share', { id: g.id }); else { g.shareResponse = false; const me = g.members.find((m) => m.id === 'me'); if (me) me.share = false; save(); M.toast('공개를 껐어요 · 지난 기록도 그룹에서 숨겼어요'); } }, { k: 'gd-share' })))));
    root.append(h('section', { class: 'section' }, h('div', { class: 'card glass' }, h('h3', null, '원격 해제·스누즈 규칙'),
      h('ul', { class: 'rules' }, h('li', null, '그룹 전체 = 같은 동의를 켠 참여 멤버만'), h('li', null, '원격 스누즈는 지금 울리는 사람에게만, 회차당 최대 2회'),
        h('li', null, '본인이 직접 쓸 스누즈 1회는 항상 남겨요'), h('li', null, '같은 사람에게 60초 안에 다시 보낼 수 없어요')))));
    root.append(h('div', { class: 'section', style: { 'text-align': 'center' } }, h('button', { class: 'btn btn-danger', 'data-k': 'gd-leave', onclick: () => M.toast('그룹 나가기는 이 시안에서 생략했어요 · 나가면 이 기기 예약은 바로 취소돼요') }, '그룹 나가기')));
    return root;
  }

  /* ---------- 초대 ---------- */
  function scrInvite() {
    const st = S(), ui = U();
    const inv = st.invites.find((x) => x.id === ui.route.id) || JSON.parse(JSON.stringify(LA.CAMP_INVITE));
    const root = h('div', { class: 'scr' });
    if (ui.inviteStep === 'choose') {
      const g = LA.group(inv.group.id);
      root.append(subbar('참여할 알람 고르기', h('span', { class: 'spacer' })));
      root.append(h('section', { class: 'ghero' }, orb(inv.group.orb, 72, '', inv.group.id), h('h2', null, inv.group.name + '에 가입했어요'), h('p', null, '모든 알람이 꺼진 채로 시작해요. 원하는 것만 켜세요.')));
      const list = h('div', { class: 'list glass', style: { 'margin-top': '20px' } });
      st.alarms.filter((a) => a.groupId === inv.group.id).forEach((a) => list.append(h('div', { class: 'row' },
        h('div', { class: 'grow' }, h('div', { class: 't1' }, h('span', { class: 'thin', style: { 'font-size': '1.75rem', 'margin-inline-end': '10px', 'vertical-align': '-3px' } }, LA.hm(a.hour, a.minute)), alarmName(a)),
          h('div', { class: 't2' }, LA.daysLabel(a.days) + (a.participating ? ' · 내 기기에 예약' : ' · 울리지 않음'))),
        sw(a.participating, alarmName(a) + ' 내 참여', (v) => { a.participating = v; save(); rerender(); }, { k: 'jc-' + a.id }))));
      root.append(list, h('div', { class: 'section' }, h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'jc-done', onclick: () => { ui.stack = [{ name: 'together' }]; ui.route = { name: 'group', id: g ? g.id : inv.group.id }; rerender(); } }, '완료')));
      return root;
    }
    root.append(subbar('초대', iconBtn('close', '닫기', () => M.back(), 'iv-close')));
    root.append(h('section', { class: 'ghero' }, orb(inv.group.orb, 104, '', inv.group.id), h('h2', null, inv.group.name), h('p', null, inv.inviter + '님이 초대했어요 · 멤버 ' + inv.group.memberCount + '명 · ' + inv.expiresDays + '일 후 만료')));
    root.append(h('section', { class: 'section' }, h('div', { class: 'card glass' }, h('h3', null, '가입하면 공유되는 것'),
      h('ul', { class: 'rules', style: { 'margin-top': '6px' } }, h('li', null, '표시 이름 (아래에서 정해요)'), h('li', null, '어떤 알람에 참여하는지'),
        h('li', null, '해제·스누즈 현황은 내가 공개를 켤 때만 · 기본 꺼짐'), h('li', null, '다른 멤버가 내 알람을 멈추는 것은 알람마다 따로 동의 · 기본 꺼짐')))));
    root.append(h('section', { class: 'section' }, h('label', { class: 'lbl', for: 'iv-name' }, '이 그룹에서 쓸 표시 이름'),
      h('input', { class: 'field', id: 'iv-name', 'data-k': 'iv-name', maxlength: '20', value: ui.inviteName != null ? ui.inviteName : (st.user ? st.user.name : ''), placeholder: '예: 지윤', autocomplete: 'off', oninput: (e) => { ui.inviteName = e.target.value; } })));
    const list = h('div', { class: 'list glass' });
    inv.alarms.forEach((a) => list.append(h('div', { class: 'row' }, h('div', { class: 'grow' },
      h('div', { class: 't1' }, h('span', { class: 'thin', style: { 'font-size': '1.75rem', 'margin-inline-end': '10px', 'vertical-align': '-3px' } }, LA.hm(a.hour, a.minute)), a.name),
      h('div', { class: 't2' }, LA.daysLabel(a.days))), badge('꺼진 채 시작', 'off'))));
    root.append(h('section', { class: 'section' }, h('div', { class: 'section-h' }, h('h2', null, '이 그룹의 알람 ' + inv.alarms.length + '개'), h('span', { class: 'muted' }, '가입해도 울리지 않아요')), list));
    root.append(h('div', { class: 'section', style: { display: 'flex', 'flex-direction': 'column', gap: '10px' } },
      h('button', { class: 'btn btn-primary btn-lg btn-block', 'data-k': 'iv-join', onclick: () => joinInvite(inv) }, st.loggedIn ? '가입하기' : '로그인하고 가입하기 (만 16세 이상)'),
      h('button', { class: 'btn btn-text', 'data-k': 'iv-decline', onclick: () => { st.invites = st.invites.filter((x) => x.id !== inv.id); save(); M.back(); M.toast('초대를 거절했어요'); } }, '거절')));
    return root;
  }
  function joinInvite(inv) {
    const st = S(), ui = U();
    if (!st.loggedIn) { M.sheet('age', { then: 'join', inviteId: inv.id }); return; }
    const name = (ui.inviteName != null ? ui.inviteName : st.user.name).trim();
    if (!name) { M.toast('표시 이름을 입력해 주세요'); const f = document.getElementById('iv-name'); if (f) f.focus(); return; }
    if (!LA.group(inv.group.id)) {
      st.groups.push({ id: inv.group.id, name: inv.group.name, orb: inv.group.orb, role: 'member', shareResponse: false,
        members: [{ id: 'me', name: name + ' (나)', ini: name.slice(0, 1), role: 'member', share: false }, { id: 'c-1', name: inv.inviter, ini: inv.inviter.slice(0, 1), role: 'owner', share: true },
          { id: 'c-2', name: '유나', ini: '유', role: 'member', share: false }, { id: 'c-3', name: '현우', ini: '현', role: 'member', share: true }, { id: 'c-4', name: 'Mina', ini: 'M', role: 'member', share: false }] });
      inv.alarms.forEach((x) => st.alarms.push(LA.newAlarm({ id: 'a-' + inv.group.id + '-' + x.id, name: x.name, hour: x.hour, minute: x.minute, days: x.days.slice(), kind: 'group', groupId: inv.group.id,
        participating: false, owner: 'group', sync: 'synced', revision: 1 })));
    }
    st.invites = st.invites.filter((x) => x.id !== inv.id);
    save();
    ui.inviteStep = 'choose';
    ui.route = { name: 'invite', id: inv.id };
    rerender();
  }

  /* ---------- 기록 ---------- */
  function scrHistory() {
    const st = S(), ui = U();
    const root = h('div', { class: 'scr tabbed' });
    root.append(appHead('최근 7일 · 이 기기와 내 계정', '기록', headActs()));
    const F = [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['timeout', '자동 종료'], ['applied', '그룹 명령'], ['test', '시험']];
    const chips = h('div', { class: 'chips', role: 'radiogroup', 'aria-label': '기록 필터', style: { 'margin-top': '14px' } });
    F.forEach(([v, t]) => chips.append(h('button', { class: 'chip', role: 'radio', 'aria-checked': ui.histFilter === v ? 'true' : 'false', tabindex: ui.histFilter === v ? '0' : '-1', 'data-k': 'hf-' + v,
      onclick: () => { ui.histFilter = v; rerender(); }, onkeydown: (e) => radioKeys(e, chips) }, t)));
    root.append(chips);
    const items = st.history.filter((e) => ui.histFilter === 'all' || e.kind === ui.histFilter || (ui.histFilter === 'timeout' && e.kind === 'unknown')).slice().sort((a, b) => b.at - a.at);
    let curDay = null, list = null;
    items.forEach((e) => {
      const dl = LA.dateLabel(e.at);
      if (dl !== curDay) { curDay = dl; root.append(h('h2', { class: 'day-h' }, dl)); list = h('div', { class: 'list glass' }); root.append(list); }
      list.append(histRow(e));
    });
    if (!items.length) root.append(h('div', { class: 'empty' }, h('h2', null, '기록이 없어요'), h('p', null, '알람을 해제하거나 스누즈하면 여기에 남아요.')));
    root.append(h('p', { class: 'muted small', style: { margin: '22px 6px 0', 'line-height': '1.55' } }, '‘그룹 명령 적용’은 다른 멤버가 보낸 해제·스누즈가 내 기기에 적용된 것이에요. 내 기상 응답으로 세지 않아요.'));
    return root;
  }
  function histRow(e) {
    const KIND = {
      dismiss: ['해제', 'check', (x) => (x.scope === 'device' ? '이 기기만' : scopeLabel(x.scope))],
      snooze: ['스누즈', 'snooze', (x) => x.n + '회째 · ' + x.mins + '분 · ' + scopeLabel(x.scope)],
      timeout: ['자동 종료', 'clock', () => '10분 동안 응답 없음'],
      unknown: ['결과 미확인', 'alert', (x) => (x.device || '다른 기기') + '에서 결과를 받지 못했어요'],
      applied: ['그룹 명령 적용', 'users', (x) => x.by + '님의 ' + (x.action === 'snooze' ? '스누즈' : '해제') + ' · 내 응답 아님'],
      test: ['시험 울림', 'bell', (x) => (x.ok ? '소리 들림 확인' : '소리가 안 들렸다고 답함')]
    }[e.kind];
    return h('div', { class: 'hrow k-' + e.kind },
      h('span', { class: 'tm thin' }, LA.localHM(e.at)),
      h('div', { class: 'grow' }, h('div', { class: 't1' }, KIND[0] + ' · ' + e.name), h('div', { class: 't2' }, KIND[2](e))),
      h('span', { class: 'kind', title: e.source === 'device' ? '이 기기' : '계정', 'aria-label': e.source === 'device' ? '출처: 이 기기' : '출처: 계정' }, icon(KIND[1], 20)));
  }

  /* ---------- 첫 시작 ---------- */
  function scrWelcome() {
    const root = h('div', { class: 'scr' });
    const d = dial24({ nowMin: nowMinLocal(), targetMin: 7 * 60, showArc: true });
    root.append(h('div', { class: 'welcome' },
      h('div', { class: 'brand' }, 'let’s alarm'),
      h('div', { class: 'dial', style: { width: '232px', height: '232px', 'margin-top': '28px' } }, d.svg,
        h('div', { class: 'dial-center' }, h('span', { class: 'tm thin', style: { 'font-size': '3.5rem' } }, '07:00'), h('span', { class: 'rm' }, '함께, 같은 아침'))),
      h('h1', { id: 'scr-title', tabindex: '-1' }, '같이 깨우고,', h('br'), h('b', null, '각자 끄는 알람')),
      h('p', { class: 'lead' }, '알람은 언제나 내 기기에서 울려요. 그룹과 맞춰 울려도, 누가 멈출 수 있는지는 내가 정해요.'),
      h('div', { class: 'acts' },
        h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'wl-start', onclick: () => { M.go('edit', {}); } }, '바로 알람 만들기'),
        h('button', { class: 'btn btn-glass btn-lg', 'data-k': 'wl-acct', onclick: () => M.sheet('age', { then: 'today' }) }, '계정·그룹으로 시작 (만 16세 이상)'),
        h('button', { class: 'btn btn-text', 'data-k': 'wl-inv', onclick: () => M.go('invite', { id: 'inv-camp' }) }, '초대 링크로 열기'),
        h('p', { class: 'fine' }, '나이·생년월일은 묻지 않아요. 계정은 그룹을 쓸 때만 필요해요.'))));
    return root;
  }

  /* ---------- 시트 ---------- */
  function sheetWrap(title, body, acts, opts) {
    const id = 'sh-t';
    return h('div', { class: 'sheet', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': id },
      h('div', { class: 'handle', 'aria-hidden': 'true' }), h('h2', { id }, title), body, acts ? h('div', { class: 'acts' + (opts && opts.row ? ' row2' : '') }, acts) : null);
  }
  const SHEETS = {};
  SHEETS.age = function (args) {
    return sheetWrap('만 16세 이상인가요?', [
      h('p', null, '계정과 그룹 기능은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 묻지 않아요.'),
      h('p', null, '아니어도 괜찮아요. 이 기기의 알람은 로그인 없이 그대로 쓸 수 있어요.')],
      [h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'age-yes', onclick: () => M.sheet('google', args) }, '네, 만 16세 이상이에요'),
        h('button', { class: 'btn btn-glass btn-lg', 'data-k': 'age-no', onclick: () => M.sheet('under16') }, '아니요')]);
  };
  SHEETS.under16 = function () {
    return sheetWrap('이 기기에서 계속 쓸 수 있어요', [h('p', null, '계정·그룹은 만들지 않았어요. 지금 있는 알람은 이 기기에 그대로 남고, 평소처럼 울려요.')],
      [h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'u16-ok', onclick: () => { M.closeSheet(); if (U().route.name === 'welcome') M.go('edit', {}); } }, '알람으로 돌아가기')]);
  };
  SHEETS.google = function (args) {
    return sheetWrap('Google 계정 선택', [
      h('p', null, '시안용 계정 선택 화면이에요. 실제 앱은 Android 계정 선택기와 공식 Google 로그인 버튼을 써요.'),
      h('button', { class: 'acct', 'data-k': 'g-acct', onclick: () => afterGoogle(args) }, h('span', { class: 'avatar', 'aria-hidden': 'true' }, '지'),
        h('span', null, h('span', { style: { display: 'block', 'font-weight': '600' } }, '지윤'), h('span', { class: 't2', style: { display: 'block' } }, 'ji•••@gmail.com')))],
      [h('button', { class: 'btn btn-text', 'data-k': 'g-cancel', onclick: () => M.closeSheet() }, '취소')]);
  };
  function afterGoogle(args) {
    const st = S();
    const locals = st.alarms.filter((a) => a.owner === 'local');
    if (locals.length) { M.sheet('migrate', Object.assign({}, args, { pick: locals.map((a) => a.id) })); return; }
    finishLogin(args, []);
  }
  function finishLogin(args, moveIds) {
    const st = S(), ui = U();
    st.loggedIn = true; st.onboarded = true;
    st.user = { name: '지윤', email: 'ji•••@gmail.com', initial: '지' };
    if (!st.devices.some((d) => d.web)) st.devices.push({ id: 'd-web', kind: 'web', name: 'Chrome · Windows', os: '', receive: false, rev: null, applied: null, web: true, seen: '어제' });
    st.alarms.forEach((a) => { if (moveIds.indexOf(a.id) >= 0) { a.owner = 'account'; a.sync = 'synced'; } });
    save();
    ui.sheet = null;
    const then = args && args.then;
    if (then === 'join') { const inv = st.invites.find((x) => x.id === args.inviteId) || JSON.parse(JSON.stringify(LA.CAMP_INVITE)); joinInvite(inv); M.toast('로그인했어요 · 가입했어요'); return; }
    if (then === 'together') { ui.route = { name: 'together' }; ui.stack = []; }
    else if (then === 'today') { ui.route = { name: 'today' }; ui.stack = []; }
    M.toast(moveIds.length ? '로그인했어요 · 알람 ' + moveIds.length + '개를 계정으로 옮겼어요' : '로그인했어요');
  }
  SHEETS.migrate = function (args) {
    const st = S();
    const locals = st.alarms.filter((a) => a.owner === 'local');
    const body = [h('p', null, '옮긴 알람은 내 다른 기기에도 울려요. 옮기지 않은 알람은 이 기기에만 남아요.')];
    locals.forEach((a) => {
      const on = args.pick.indexOf(a.id) >= 0;
      body.push(h('label', { class: 'checkrow' }, h('input', { type: 'checkbox', checked: on, 'data-k': 'mg-' + a.id,
        onchange: () => { args.pick = on ? args.pick.filter((x) => x !== a.id) : args.pick.concat(a.id); rerender(); } }),
        h('span', null, LA.hm(a.hour, a.minute) + ' · ' + alarmName(a) + ' · ' + LA.daysLabel(a.days))));
    });
    return sheetWrap('이 기기의 알람을 계정으로 옮길까요?', body,
      [h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'mg-ok', onclick: () => finishLogin(args, args.pick) }, args.pick.length ? args.pick.length + '개 옮기기' : '옮기지 않고 계속'),
        h('button', { class: 'btn btn-text', 'data-k': 'mg-skip', onclick: () => finishLogin(args, []) }, '모두 이 기기에만 두기')]);
  };
  SHEETS.consent = function (args) {
    const isD = args.type === 'dismiss';
    const what = isD ? '해제' : '스누즈';
    return sheetWrap('다른 멤버가 내 알람을 ' + what + '하게 할까요?', [
      h('div', { class: 'note glass' }, icon('alert', 20), h('span', null, h('b', null, '늦잠 위험이 있어요. '),
        isD ? '동의한 멤버가 그룹 해제를 누르면 내가 일어나지 않았어도 내 기기의 울림이 멈춰요.' : '동의한 멤버가 그룹 스누즈를 누르면 내 울림이 미뤄져요. 지금 울릴 때만, 회차당 최대 2회이고 내가 직접 쓸 1회는 남겨요.')),
      h('p', { style: { 'margin-top': '12px' } }, '이 알람에만 적용돼요. 언제든 끌 수 있고, 끄면 이 기기에서 바로 막아요. 꺼져 있던 기기는 연결된 뒤에 반영돼요.'),
      h('label', { class: 'checkrow' }, h('input', { type: 'checkbox', checked: !!args.ok, 'data-k': 'cs-ok', onchange: (e) => { args.ok = e.target.checked; rerender(); } }), h('span', null, '늦잠 위험을 이해했어요'))],
      [h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'cs-allow', disabled: !args.ok, 'aria-disabled': args.ok ? null : 'true',
        onclick: () => { const d = U().draft; if (!args.ok || !d) return; if (isD) d.allowRemoteDismiss = true; else d.allowRemoteSnooze = true; M.closeSheet(); M.toast(what + ' 받기를 허용했어요 · 저장해야 적용돼요'); } }, '허용'),
        h('button', { class: 'btn btn-glass btn-lg', 'data-k': 'cs-no', onclick: () => M.closeSheet() }, '허용 안 함')]);
  };
  SHEETS.share = function (args) {
    const g = LA.group(args.id);
    return sheetWrap('내 응답을 ' + g.name + '에 공개할까요?', [
      h('p', null, '공개하면 이 그룹 멤버가 내 해제·스누즈 시각과 그룹 명령 적용 여부를 볼 수 있어요. 잠든 상태나 순위는 보여주지 않아요.'),
      h('p', null, '언제든 끌 수 있고, 끄면 지난 기록도 그룹에서 숨겨요. 내 기록에는 그대로 남아요.')],
      [h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'sh-yes', onclick: () => { g.shareResponse = true; const me = g.members.find((m) => m.id === 'me'); if (me) me.share = true; save(); M.closeSheet(); M.toast('공개를 켰어요'); } }, '공개하기'),
        h('button', { class: 'btn btn-glass btn-lg', 'data-k': 'sh-no', onclick: () => M.closeSheet() }, '비공개 유지')]);
  };
  SHEETS.readiness = function (args) {
    const st = S();
    const ITEMS = [
      ['exact', '정확한 알람', 'clock', '정해진 시각에 바로 울리기 위해 필요해요'],
      ['notif', '알림', 'bell', '울림 화면과 스누즈 알림을 보여줘요'],
      ['fullscreen', '전체 화면 알림', 'full', '잠금화면 위에 울림 화면을 띄워요'],
      ['volume', '알람 음량', 'volume', '알람 음량이 0이면 소리가 나지 않아요'],
      ['battery', '배터리 최적화', 'battery', '일부 제조사는 앱을 멈춰 알람을 늦출 수 있어요'],
      ['dnd', '방해 금지', 'moon', '알람은 방해 금지 중에도 울리도록 설정돼 있어요']];
    const STATE = { ok: '정상', ask: '허용 필요', check: '확인 필요', limited: '제한됨' };
    const list = h('div', null);
    ITEMS.forEach(([k, t, ic, why]) => {
      const v = st.readiness[k];
      list.append(h('div', { class: 'ready-item' }, h('span', { class: v === 'ok' ? 'ok' : 'bad', 'aria-hidden': 'true' }, icon(ic, 22)),
        h('div', { class: 'grow' }, h('div', { class: 't1' }, t + ' · ' + STATE[v]), h('div', { class: 't2' }, why)),
        v === 'ok' ? h('span', { class: 'ok', 'aria-hidden': 'true' }, icon('check', 22)) :
          h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'fix-' + k, 'aria-label': t + ' 해결', onclick: () => { st.readiness[k] = 'ok'; save(); M.toast(t + ' · 설정에서 허용한 것으로 표시했어요 (시연)'); } }, '해결')));
    });
    return sheetWrap(args.first ? '저장했어요. 울림 준비를 확인할까요?' : '울림 준비 상태', [
      h('p', null, '거부해도 알람은 편집할 수 있어요. 다만 아래 항목이 막히면 늦게 울리거나 소리가 안 날 수 있어요.'), list,
      h('p', { class: 'small', style: { 'margin-top': '12px' } }, '예약에 성공해도 실제로 들렸는지는 시험 울림으로만 확인할 수 있어요.')],
      [h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'rd-test', onclick: () => M.ring(null, { test: true }) }, icon('bell', 20), '1분 시험 울림 (시안은 바로)'),
        h('button', { class: 'btn btn-text', 'data-k': 'rd-close', onclick: () => M.closeSheet() }, '닫기')]);
  };
  SHEETS.heard = function () {
    const done = (ok) => { addHist({ alarmId: null, name: '1분 시험 울림', kind: 'test', ok }); save(); M.closeSheet(); M.toast(ok ? '좋아요 · 실제로 들린 것을 기록했어요' : '음량·방해 금지·배터리 설정을 확인해 보세요'); };
    return sheetWrap('실제로 소리가 들렸나요?', [h('p', null, '들렸다고 답한 경우에만 ‘시험 성공’으로 기록해요.')],
      [h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'hd-yes', onclick: () => done(true) }, '네, 들렸어요'),
        h('button', { class: 'btn btn-glass btn-lg', 'data-k': 'hd-no', onclick: () => done(false) }, '아니요, 안 들렸어요')]);
  };
  SHEETS.delete = function (args) {
    const a = LA.alarm(args.id);
    return sheetWrap('‘' + alarmName(a) + '’을 삭제할까요?', [h('p', null, a.kind === 'group' ? '그룹 알람을 삭제하면 모든 멤버의 다음 회차부터 사라져요. 지금 울리는 중인 알람은 각자 직접 멈춰요.' : '앞으로 울릴 회차가 모두 사라져요. 기록은 남아요.')],
      [h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'del-yes', onclick: () => { S().alarms = S().alarms.filter((x) => x.id !== a.id); save(); U().route = { name: 'today' }; U().stack = []; U().sheet = null; M.toast('삭제했어요'); } }, '삭제'),
        h('button', { class: 'btn btn-glass btn-lg', 'data-k': 'del-no', onclick: () => M.closeSheet() }, '취소')], { row: true });
  };
  SHEETS.profile = function () {
    const st = S();
    if (!st.loggedIn) {
      return sheetWrap('계정·설정', [h('p', null, '로그인하지 않아도 이 기기의 알람은 그대로 울려요. 여러 기기와 그룹을 쓰려면 계정이 필요해요.'),
        h('div', { class: 'list glass' }, h('div', { class: 'row' }, icon('globe', 22), h('div', { class: 'grow' }, h('div', { class: 't1' }, '언어 · 한국어'), h('div', { class: 't2' }, '시간 형식 24시간 · 시간대 서울 (Asia/Seoul)'))))],
        [h('button', { class: 'btn btn-primary btn-lg', 'data-k': 'pf-login', onclick: () => M.sheet('age', {}) }, '계정으로 시작 (만 16세 이상)'),
          h('button', { class: 'btn btn-text', 'data-k': 'pf-close', onclick: () => M.closeSheet() }, '닫기')]);
    }
    const devs = h('div', { class: 'list glass' });
    st.devices.forEach((d) => devs.append(h('div', { class: 'row' }, icon(d.kind === 'web' ? 'globe' : d.kind, 22),
      h('div', { class: 'grow' }, h('div', { class: 't1' }, d.name + (d.current ? ' · 이 기기' : '')),
        h('div', { class: 't2' }, d.web ? '관리 전용 · 알람이 울리지 않아요 · ' + d.seen : (d.receive ? '알람 받음' : '받지 않음') + ' · ' + (d.applied ? '최신 일정 적용됨' : '적용 대기') + ' · ' + d.seen)),
      d.web ? null : sw(d.receive, d.name + ' 알람 받기', (v) => { d.receive = v; save(); M.toast(v ? d.name + '에서 알람을 받아요' : d.name + '에서는 알람을 받지 않아요'); }, { k: 'dv-' + d.id }))));
    return sheetWrap(st.user.name + ' · ' + st.user.email, [
      h('p', null, '알람 받는 기기는 계정당 최대 5대예요. 웹 브라우저는 알람 기기가 아니에요.'), devs,
      h('div', { class: 'list glass', style: { 'margin-top': '12px' } }, h('div', { class: 'row' }, icon('globe', 22), h('div', { class: 'grow' }, h('div', { class: 't1' }, '언어 · 한국어'), h('div', { class: 't2' }, '24시간 · 서울 (Asia/Seoul) · 지역 형식 대한민국'))),
        h('div', { class: 'row' }, icon('user', 22), h('div', { class: 'grow' }, h('div', { class: 't1' }, '내 정보 · 내보내기 · 삭제'), h('div', { class: 't2' }, '이 시안에서는 생략 (기존 시안 참고)'))))],
      [h('button', { class: 'btn btn-glass btn-lg', 'data-k': 'pf-logout', onclick: () => { st.loggedIn = false; st.user = null; st.alarms = st.alarms.filter((a) => a.owner === 'local'); st.groups = []; st.invites = []; save(); U().sheet = null; U().route = { name: 'today' }; U().stack = []; M.toast('로그아웃했어요 · 계정 알람 예약을 이 기기에서 지웠어요'); } }, icon('logout', 20), '로그아웃'),
        h('button', { class: 'btn btn-text', 'data-k': 'pf-close', onclick: () => M.closeSheet() }, '닫기')]);
  };

  /* ---------- 렌더 진입점 ---------- */
  M.screen = function (phase) {
    const r = U().route.name;
    if (r === 'today') return scrToday(phase);
    if (r === 'edit') return U().draft ? scrEdit() : scrToday(phase);
    if (r === 'ring') return U().ring ? scrRing() : scrToday(phase);
    if (r === 'together') return scrTogether();
    if (r === 'group') return scrGroup();
    if (r === 'invite') return scrInvite();
    if (r === 'history') return scrHistory();
    if (r === 'welcome') return scrWelcome();
    return scrToday(phase);
  };
  M.sheetEl = function () { const sh = U().sheet; return sh && SHEETS[sh.name] ? SHEETS[sh.name](sh.args) : null; };
  M.tabbar = function () {
    const r = U().route.name;
    const idx = TABS.indexOf(r);
    if (idx < 0) return null;
    const nav = h('nav', { class: 'tabbar', 'aria-label': '주요 탭' });
    const pill = h('div', { class: 'tabs', 'data-i': String(idx), style: { '--i': String(idx) } }, h('span', { class: 'tab-ind', 'aria-hidden': 'true' }));
    [['today', '오늘', 'sunrise'], ['together', '함께', 'users'], ['history', '기록', 'history']].forEach(([k, t, ic]) => {
      pill.append(h('button', { class: 'tab', 'aria-current': r === k ? 'page' : null, 'data-k': 'tab-' + k, onclick: () => M.go(k) }, icon(ic, 22), h('span', null, t)));
    });
    nav.append(pill);
    if (r === 'today') nav.append(h('button', { class: 'fab', 'aria-label': '알람 추가', 'data-k': 'fab', 'data-vt-dial': 'new', onclick: () => M.go('edit', {}) }, icon('plus', 28)));
    return nav;
  };
})();
