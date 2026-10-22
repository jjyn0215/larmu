/* screens.js — Android 앱 화면 렌더러(오늘·편집·함께·그룹 상세·초대·가입·기록·첫 시작·울림).
   모든 문자열은 h()로 텍스트 노드가 된다. 동작은 app.js의 LA.* 함수를 부른다. */
(function () {
  'use strict';
  const LA = window.LA;
  const { h, icon, ringToggle, sw, seg, avatar, chip } = LA;
  const V = (LA.V = {});
  const KC = (a) => (a.kind === 'group' ? 'iris' : 'ember');
  LA.KC = KC;

  /* ───────── 공통 조각 ───────── */
  /** 알약: 머리(원) + 스누즈 구간(줄무늬). 높이 = 52 + 34×스누즈 수 */
  function pill(a, o, size) {
    const active = LA.active(a);
    const snz = o && o.snoozes ? o.snoozes.length : 0;
    const res = o ? o.res : null;
    const cap = (size || 52) + snz * 34;
    const cls = ['pill', 'k-' + KC(a), active ? '' : 'ghost', res === 'dismiss' || res === 'groupApplied' || res === 'timeout' ? 'done' : '', res === 'snoozed' ? 'snoozing' : '', res === 'ringing' ? 'ringing' : ''].join(' ');
    return h('span', { class: cls, 'data-pill': a.id, style: { '--cap': cap + 'px', '--ps': (size || 52) + 'px' }, 'aria-hidden': 'true' },
      h('span', { class: 'pill-head' }, icon(a.icon || 'bell', size && size < 44 ? 18 : 24)),
      snz ? h('span', { class: 'pill-snz' }, o.snoozes.map(() => h('span', { class: 'snz-seg' }))) : null,
      res === 'dismiss' || res === 'groupApplied' || res === 'timeout'
        ? h('span', { class: 'pill-mark m-' + res }, icon(res === 'dismiss' ? 'check' : res === 'timeout' ? 'clock' : 'signal', 13)) : null);
  }
  LA.pill = pill;

  function statusChips(a, o) {
    const out = [];
    const S = LA.S;
    if (o) {
      if (o.res === 'dismiss') out.push(chip('해제 ' + o.at + (o.snoozes && o.snoozes.length ? ' · 스누즈 ' + o.snoozes.length + '회' : ''), 'done', 'check'));
      if (o.res === 'groupApplied') out.push(chip('그룹 명령 적용 ' + o.at, 'iris', 'signal'));
      if (o.res === 'timeout') out.push(chip('자동 종료(미응답) ' + o.at, 'warn', 'clock'));
      if (o.res === 'snoozed') out.push(chip('스누즈 중 · ' + o.until + ' 다시 울림', 'lagoon', 'zzz'));
      if (o.res === 'ringing') out.push(chip('울리는 중', 'flare', 'bell'));
    }
    if (a.kind === 'group' && !a.joined) out.push(chip('참여 안 함', 'mute'));
    if (a.kind === 'personal' && !a.on) out.push(chip('꺼짐', 'mute'));
    if (a.syncPending) out.push(chip('동기화 대기', 'warn', 'sync'));
    if (a.remoteUnconfirmed) out.push(chip('원격 미확인', 'warn', 'info'));
    if (a.tz) out.push(chip('다른 시간대', 'mute', 'globe'));
    return out;
  }

  function toggleFor(a, idSuffix) {
    return ringToggle({
      checked: LA.active(a), group: a.kind === 'group', id: 'rt-' + a.id + (idSuffix || ''),
      label: a.kind === 'group' ? a.name + ' · 내 참여' : a.name + ' · 알람 켜기',
      onChange: (v, b) => LA.toggleAlarm(a.id, v, b),
    });
  }

  function iconBtn(ic, label, onclick, cls, id) {
    return h('button', { type: 'button', class: 'ibtn ' + (cls || ''), 'aria-label': label, onclick, id }, icon(ic, 22));
  }
  LA.iconBtn = iconBtn;

  function profileBtn() {
    const S = LA.S;
    return h('button', { type: 'button', class: 'ibtn prof', id: 'btn-profile', 'aria-label': S.signedIn ? '내 정보·설정 (' + S.me.name + ')' : '설정 · 로그인 안 함', onclick: () => LA.profileSheet() },
      S.signedIn ? avatar({ name: S.me.name, c: 0 }, 40) : icon('user', 22));
  }
  function readyBtn() {
    const n = Object.values(LA.S.ready).filter((v) => !v).length;
    return h('button', { type: 'button', class: 'ibtn ready-btn' + (n ? ' warn' : ''), id: 'btn-ready', 'aria-label': '울림 준비 상태' + (n ? ' · 확인 필요 ' + n + '개' : ' · 모두 정상'), onclick: () => LA.readinessSheet() },
      icon('shield', 22), n ? h('span', { class: 'ibtn-badge', 'aria-hidden': 'true' }, String(n)) : null);
  }

  function sunGeom(now) {
    const t = Math.max(0, Math.min(1, (now - 300) / (1140 - 300)));
    const night = now < 300 || now > 1140;
    return { x: (night ? 80 : 88 - t * 76).toFixed(1) + '%', y: (night ? 10 : 16 - Math.sin(t * Math.PI) * 20).toFixed(1) + '%' };
  }
  LA.sunGeom = sunGeom;

  function sky(cls, children, extra) {
    const now = LA.now(), g = sunGeom(now);
    return h('header', Object.assign({ class: 'sky ' + (cls || ''), 'data-sky': LA.skyOf(now), style: { '--sun-x': g.x, '--sun-y': g.y } }, extra || {}),
      h('span', { class: 'sky-sun', 'aria-hidden': 'true' }), h('span', { class: 'sky-stars', 'aria-hidden': 'true' }), children);
  }

  /* ───────── 주간 스트립 ───────── */
  function weekStrip() {
    const U = LA.U;
    const wrap = h('div', { class: 'week', role: 'tablist', 'aria-label': '이번 주 날짜 · 10월' });
    wrap.appendChild(h('span', { class: 'wk-ind', 'aria-hidden': 'true', style: { '--i': U.day } }));
    LA.WEEK.forEach((d) => {
      const sel = d.wd === U.day, isT = d.wd === LA.TODAY.wd;
      const list = LA.alarmsOn(d.wd);
      const dots = list.slice(0, 4).map((a) => h('span', { class: 'wkd k-' + KC(a) + (LA.active(a) ? '' : ' off') }));
      wrap.appendChild(h('button', {
        type: 'button', role: 'tab', class: 'wk' + (isT ? ' is-today' : ''), 'aria-selected': sel ? 'true' : 'false', tabindex: sel ? '0' : '-1',
        id: 'wk-' + d.wd, 'aria-label': '10월 ' + d.d + '일 ' + LA.WDF[d.wd] + (isT ? ' · 오늘' : '') + ' · 알람 ' + list.filter(LA.active).length + '개',
        onclick: () => LA.pickDay(d.wd),
        onkeydown: (e) => { const k = e.key === 'ArrowRight' ? 1 : e.key === 'ArrowLeft' ? -1 : 0; if (k) { e.preventDefault(); LA.pickDay((U.day + k + 7) % 7, true); } },
      }, h('span', { class: 'wk-wd' }, LA.WD[d.wd]), h('span', { class: 'wk-num' }, String(d.d)), h('span', { class: 'wk-dots', 'aria-hidden': 'true' }, dots)));
    });
    return wrap;
  }

  /* ───────── 오늘 ───────── */
  V.today = function () {
    const S = LA.S, U = LA.U, wd = U.day, isToday = wd === LA.TODAY.wd;
    const d = LA.WEEK[wd].d;
    const head = sky('sky-today', [
      h('div', { class: 'sky-top' },
        h('h1', { class: 'date-title scr-title', id: 't-today', tabindex: '-1' },
          h('span', { class: 'dt-md' }, '10월 ' + d + '일'), h('em', null, LA.WDF[wd]), h('span', { class: 'sr' }, isToday ? ' · 오늘' : '')),
        h('div', { class: 'sky-actions' }, readyBtn(), profileBtn())),
      weekStrip(),
    ]);
    const sheet = h('div', { class: 'daysheet', id: 'daysheet' }, h('span', { class: 'grab', 'aria-hidden': 'true' }),
      isToday ? nextCard() : dayCaption(wd),
      LA.alarmsOn(wd).length ? timeline(wd, isToday) : emptyDay(),
      !S.signedIn && S.alarms.length ? h('p', { class: 'foot-note' }, icon('phone', 16), '로그인하지 않은 알람은 이 기기에만 저장돼요.') : null);
    return h('section', { class: 'view v-today', 'aria-labelledby': 't-today' }, h('div', { class: 'scroll' }, head, sheet));
  };

  function dayCaption(wd) {
    const list = LA.alarmsOn(wd).filter(LA.active);
    return h('div', { class: 'daycap' },
      h('p', { class: 'kicker' }, wd < LA.TODAY.wd ? '지난 날 · 계획만 보여요' : '이 날의 계획'),
      h('p', { class: 'daycap-n' }, list.length ? '알람 ' + list.length + '개가 울려요' : '울릴 알람이 없어요'),
      h('button', { type: 'button', class: 'linkbtn', onclick: () => LA.pickDay(LA.TODAY.wd) }, '오늘로 돌아가기', icon('chevR', 16)));
  }
  function emptyDay() {
    return h('div', { class: 'empty' },
      h('div', { class: 'empty-art', 'aria-hidden': 'true' }, h('span', { class: 'ea-spine' }), h('span', { class: 'ea-pill a' }), h('span', { class: 'ea-pill b' }), h('span', { class: 'ea-pill c' })),
      h('p', { class: 'empty-t' }, '하루가 비어 있어요'),
      h('p', { class: 'empty-s' }, '첫 알람을 놓으면 이 줄 위에 하루가 그려져요.'),
      h('button', { type: 'button', class: 'btn primary', onclick: () => LA.quickAdd() }, icon('plus', 20), '알람 추가'));
  }

  function nextCard() {
    const nx = LA.next();
    const S = LA.S;
    const issues = Object.values(S.ready).filter((v) => !v).length;
    if (!nx) {
      return h('div', { class: 'next none' }, h('p', { class: 'kicker' }, '다음 울림'), h('p', { class: 'next-time' }, '켜진 알람이 없어요'),
        issues ? readyPill(issues) : null);
    }
    const a = nx.a, g = a.kind === 'group' ? LA.group(a.gid) : null;
    const devices = S.devices.filter((x) => x.recv).length;
    return h('div', { class: 'next k-' + KC(a), id: 'next-card' },
      h('div', { class: 'next-row' },
        h('div', { class: 'gauge', 'aria-hidden': 'true' },
          gaugeSvg(),
          h('span', { class: 'gauge-c' }, icon(a.icon || 'bell', 22))),
        h('div', { class: 'next-txt' },
          h('p', { class: 'kicker' }, nx.snoozed ? '스누즈 후 다시 울림' : nx.off ? (nx.off === 1 ? '다음 울림 · 내일' : '다음 울림 · ' + LA.WD[(LA.TODAY.wd + nx.off) % 7] + '요일') : '다음 울림'),
          h('p', { class: 'next-time' }, h('span', { class: 'nt-hm' }, LA.m2hm(nx.m)), h('span', { class: 'nt-in', id: 'next-in' }, LA.dur(nx.inMin) + ' 후')),
          h('p', { class: 'next-meta' }, a.name + ' · ', g ? g.name : '개인 알람', ' · ', S.signedIn ? '기기 ' + devices + '대' : '이 기기'))),
      issues ? readyPill(issues) : null);
  }
  function readyPill(n) {
    return h('button', { type: 'button', class: 'ready-pill', id: 'ready-pill', onclick: () => LA.readinessSheet() },
      icon('alert', 18), h('span', null, '울림 준비 · 확인 ' + n + '개'), icon('chevR', 16));
  }
  function gaugeSvg() {
    const NS = 'http://www.w3.org/2000/svg';
    const s = document.createElementNS(NS, 'svg');
    s.setAttribute('viewBox', '0 0 64 64'); s.setAttribute('class', 'gauge-svg');
    const c1 = document.createElementNS(NS, 'circle'); c1.setAttribute('cx', 32); c1.setAttribute('cy', 32); c1.setAttribute('r', 28); c1.setAttribute('class', 'g-track');
    const c2 = document.createElementNS(NS, 'circle'); c2.setAttribute('cx', 32); c2.setAttribute('cy', 32); c2.setAttribute('r', 28); c2.setAttribute('class', 'g-fill'); c2.setAttribute('pathLength', '100');
    s.append(c1, c2);
    return s;
  }

  /** 하루 타임라인: 시작 행 · (빈 시간 · 알람)* · 끝 행. 지금 선은 절대 위치(app.js LA.placeNow) */
  function timeline(wd, isToday) {
    const S = LA.S, now = LA.now();
    const list = LA.alarmsOn(wd);
    const ol = h('ol', { class: 'tl', 'aria-label': (isToday ? '오늘' : LA.WDF[wd]) + ' 타임라인' });
    const firstM = list.length ? LA.hm2m(list[0].hm) : 1440;
    ol.appendChild(h('li', { class: 'tl-row tl-edge tl-start', dataset: { s: 0, e: 0 } },
      h('span', { class: 'tl-time' }, '00:00'), h('span', { class: 'tl-spine' }, h('span', { class: 'edge-dot' }, icon('moon', 14))),
      h('span', { class: 'tl-body edge-t' }, icon('zzz', 14), '밤 · ', h('b', null, LA.dur(firstM)), isToday && LA.now() < firstM ? ' · 지금' : '')));
    let prevEnd = 0, prevC = 'var(--line-strong)';
    // 가장 큰 빈 시간(추가 버튼 자리)
    let big = { len: 0, s: -1 };
    { let pe = 0; list.forEach((a) => { const m = LA.hm2m(a.hm); if (m - pe > big.len) big = { len: m - pe, s: pe }; pe = Math.max(pe, endOf(a, isToday)); }); if (1440 - pe > big.len) big = { len: 1440 - pe, s: pe }; }
    list.forEach((a) => {
      const m = LA.hm2m(a.hm), o = isToday ? LA.occ(a.id) : null;
      const c = LA.active(a) ? 'var(--' + KC(a) + ')' : 'var(--line-strong)';
      if (m > prevEnd || prevEnd === 0) ol.appendChild(gapRow(prevEnd, m, prevC, c, isToday, now, big));
      ol.appendChild(alarmRow(a, o, isToday));
      prevEnd = Math.max(prevEnd, endOf(a, isToday));
      prevC = c;
    });
    ol.appendChild(gapRow(prevEnd, 1440, prevC, 'var(--line-strong)', isToday, now, big));
    // 다음 날 첫 알람(흐름 이어짐)
    const nwd = (wd + 1) % 7, first = LA.alarmsOn(nwd).filter(LA.active)[0];
    ol.appendChild(h('li', { class: 'tl-row tl-edge tl-end', dataset: { s: 1440, e: 1440 } },
      h('span', { class: 'tl-time' }, '24:00'), h('span', { class: 'tl-spine' }, h('span', { class: 'edge-dot' }, icon('sunrise', 14))),
      h('span', { class: 'tl-body edge-t' }, first ? (isToday ? '내일 ' : LA.WD[nwd] + '요일 ') + first.hm + ' · ' + first.name : '다음 날 알람 없음')));
    const wrap = h('div', { class: 'tl-wrap', id: 'tl-wrap' }, ol);
    if (isToday) wrap.appendChild(h('div', { class: 'nowline', id: 'nowline', 'aria-hidden': 'true' },
      h('span', { class: 'now-t', id: 'now-t' }, LA.m2hm(now)), h('span', { class: 'now-dot' }), h('span', { class: 'now-bar' })));
    return wrap;
  }
  function endOf(a, isToday) {
    const m = LA.hm2m(a.hm), o = isToday ? LA.occ(a.id) : null;
    if (!o) return m;
    let e = m;
    if (o.snoozes && o.snoozes.length) e = Math.max(e, LA.hm2m(o.snoozes[o.snoozes.length - 1][1]));
    if (o.at) e = Math.max(e, LA.hm2m(o.at));
    return e;
  }
  LA.endOf = endOf;

  function gapRow(s, e, c1, c2, isToday, now, big) {
    const len = e - s;
    const inNow = isToday && now >= s && now < e;
    const hgt = s === 0 && !inNow ? 26 : Math.round(Math.max(len < 12 ? 22 : len < 30 && !inNow ? 30 : 54, Math.min(e === 1440 ? 72 : 132, 30 + 15 * Math.log2(1 + len / 10))));
    let body = null;
    if (inNow) body = h('p', { class: 'gap-t gap-now' }, icon('clock', 16), h('span', null, e === 1440 ? '오늘 남은 시간 ' : '다음 울림까지 '), h('b', { id: 'gap-left', dataset: { e } }, LA.dur(e - now)));
    else if (len >= 30 && s !== 0) body = h('p', { class: 'gap-t' }, icon('zzz', 16), h('span', null, (e === 1440 ? '자기 전까지 · ' : '빈 시간 · ')), h('b', null, LA.dur(len)));
    const showAdd = isToday ? inNow && len >= 20 : big.s === s && len >= 120;
    const addAt = inNow ? Math.min(e - 5, Math.ceil((now + 5) / 5) * 5) : Math.ceil((s + 60) / 30) * 30;
    return h('li', { class: 'tl-row tl-gap' + (inNow ? ' is-now' : ''), dataset: { s, e }, style: { '--gh': hgt + 'px', '--c1': c1, '--c2': c2 } },
      h('span', { class: 'tl-time' }), h('span', { class: 'tl-spine' }, h('span', { class: 'tl-dash' })),
      h('div', { class: 'tl-body' }, body,
        showAdd && LA.U.day >= LA.TODAY.wd ? h('button', { type: 'button', class: 'gap-add', onclick: (ev) => LA.quickAdd(addAt % 1440, ev.currentTarget) }, icon('plus', 16), LA.m2hm(addAt) + '에 알람') : null));
  }

  function alarmRow(a, o, isToday) {
    const g = a.kind === 'group' ? LA.group(a.gid) : null;
    const nx = isToday ? LA.next() : null, isNext = !!(nx && nx.off === 0 && nx.a.id === a.id);
    const m = LA.hm2m(a.hm), e = endOf(a, isToday);
    const meta = [g ? g.name : '개인', LA.days(a.days)].join(' · ');
    const chips = statusChips(a, o);
    const res = o ? o.res : '';
    return h('li', { class: 'tl-row tl-alarm k-' + KC(a) + (LA.active(a) ? '' : ' is-off') + (res ? ' r-' + res : '') + (isNext ? ' is-next' : ''), id: 'row-' + a.id, dataset: { s: m, e, id: a.id } },
      h('span', { class: 'tl-time' }, h('b', null, a.hm), e > m ? h('span', { class: 'tl-time-end', style: { '--cap': (52 + (o && o.snoozes ? o.snoozes.length : 0) * 34) + 'px' } }, LA.m2hm(e)) : null),
      h('span', { class: 'tl-spine' }, pill(a, o)),
      h('button', { type: 'button', class: 'tl-main', id: 'open-' + a.id, onclick: (ev) => LA.openEdit(a.id, ev.currentTarget),
        'aria-label': a.hm + ' ' + a.name + ' · ' + meta + (chips.length ? ' · ' + chips.map((c) => c.textContent).join(', ') : '') + ' · 편집' },
      h('span', { class: 'tl-meta' }, a.kind === 'group' ? icon('users', 14) : null, meta),
      h('span', { class: 'tl-title' }, a.name),
      chips.length ? h('span', { class: 'tl-chips' }, chips) : null),
      h('span', { class: 'tl-ctl' }, toggleFor(a)));
  }

  /* ───────── 탭 바 + FAB ───────── */
  V.tabbar = function (active) {
    const tab = (k, ic, label) => h('button', { type: 'button', class: 'tab', id: 'tab-' + k, 'aria-current': active === k ? 'page' : null, onclick: () => LA.go(k, {}, 'tab') },
      h('span', { class: 'tab-ic' }, icon(ic, 22)), h('span', { class: 'tab-l' }, label));
    return h('div', { class: 'dock' },
      h('nav', { class: 'tabbar', 'aria-label': '주요 탭' }, tab('today', 'timeline', '오늘'), tab('together', 'users', '함께'), tab('history', 'history', '기록')),
      h('button', { type: 'button', class: 'fab', id: 'fab', 'aria-label': '알람 추가', onclick: (e) => LA.quickAdd(null, e.currentTarget) }, icon('plus', 28)));
  };

  /** 스누즈 중 떠 있는 띠(탭 바 위) */
  V.snzBar = function () {
    const r = LA.U.ring;
    if (!r || r.phase !== 'snoozed') return null;
    const a = LA.alarm(r.aid) || { name: '시험 울림' };
    return h('div', { class: 'snzbar', role: 'status' },
      h('button', { type: 'button', class: 'snz-open', onclick: () => LA.snoozeSheet(), 'aria-label': a.name + ' 스누즈 중 · 자세히' },
        h('span', { class: 'snz-ic', 'aria-hidden': 'true' }, icon('zzz', 18)),
        h('span', { class: 'snz-t' }, h('b', null, a.name), h('span', null, ' 스누즈 · '), h('span', { class: 'snz-left', id: 'snz-left' }, '5:00'), h('span', null, ' 뒤 다시 울림'))),
      h('button', { type: 'button', class: 'snz-stop', id: 'snz-stop', onclick: () => LA.dismiss('self', null, true) }, '해제'));
  };

  /* ───────── 울림 ───────── */
  V.ring = function () {
    const U = LA.U, r = U.ring, S = LA.S;
    const a = r.test ? { id: 'test', name: '시험 울림', kind: 'personal', icon: 'bell', snooze: 5, hm: LA.m2hm(r.startM) } : LA.alarm(r.aid);
    const g = a.kind === 'group' ? LA.group(a.gid) : null;
    const locked = U.locked;
    const dS = a.kind === 'group' ? a.dScope : 'self', sS = a.kind === 'group' ? a.sScope : 'self';
    const scopeT = (s) => (s === 'group' ? '그룹 전체 · 허용한 멤버까지' : '내 기기만');
    const left = 3 - (r.snoozes || 0);
    const dots = h('span', { class: 'snz-dots', 'aria-hidden': 'true' }, [0, 1, 2].map((i) => h('span', { class: i < left ? 'on' : '' })));
    const notes = [];
    if (U.offline) notes.push(h('p', { class: 'ring-note' }, icon('wifiOff', 16), '오프라인 — 이 기기는 그대로 울려요. 그룹 전달은 연결되면 보내요.'));
    else if (g && dS === 'group' && !locked) notes.push(h('p', { class: 'ring-note' }, icon('info', 16), '그룹 해제는 허용한 멤버에게만 가요. 바로 반영된다고 보장하지 않아요.'));
    return h('div', { class: 'ring k-' + KC(a) + (locked ? ' locked' : ''), id: 'ring', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-t', 'aria-describedby': 'ring-d' },
      h('div', { class: 'ring-bg', 'aria-hidden': 'true' }),
      h('div', { class: 'ring-in' },
        h('p', { class: 'ring-kicker' }, locked ? '잠금 화면' : r.test ? '1분 시험 울림 · 시안 5초' : g ? g.name + ' · 그룹 알람' : '개인 알람'),
        h('div', { class: 'ring-orb', 'aria-hidden': 'true' },
          h('span', { class: 'ripple r1' }), h('span', { class: 'ripple r2' }), h('span', { class: 'ripple r3' }),
          h('span', { class: 'orb-pill', id: 'orb-pill' }, icon(locked ? 'bell' : a.icon || 'bell', 40))),
        h('h2', { class: 'ring-title', id: 'ring-t', tabindex: '-1' }, locked ? '알람' : a.name),
        h('p', { class: 'ring-time' }, r.again ? LA.m2hm(r.startM) : a.hm),
        h('div', { class: 'ring-auto', id: 'ring-d' },
          h('span', null, '10분 뒤 자동 종료 · 남은 '), h('b', { id: 'ring-left' }, '10:00'),
          h('span', { class: 'ring-prog', 'aria-hidden': 'true' }, h('span', { id: 'ring-prog' }))),
        h('div', { class: 'ring-actions' },
          h('button', { type: 'button', class: 'ring-dismiss', id: 'ring-dismiss', onclick: (e) => LA.dismiss(dS, e.currentTarget) },
            h('span', { class: 'rb-row' }, icon('check', 30), h('span', { class: 'rb-l' }, '해제')), locked ? null : h('span', { class: 'rb-s' }, scopeT(dS))),
          h('button', { type: 'button', class: 'ring-snooze', id: 'ring-snooze', disabled: left <= 0 || r.test, onclick: (e) => LA.snooze(e.currentTarget) },
            h('span', { class: 'rb-row' }, icon('zzz', 22), h('span', { class: 'rb-l' }, left <= 0 ? '스누즈 다 썼어요' : a.snooze + '분 스누즈')),
            h('span', { class: 'rb-s' }, locked ? '남은 스누즈' : scopeT(sS), dots)),
          h('button', { type: 'button', class: 'ring-self', id: 'ring-self', onclick: (e) => LA.dismiss('self', e.currentTarget) }, '이 기기만 해제'),
          U.multi ? h('button', { type: 'button', class: 'ring-self', id: 'ring-all', onclick: (e) => LA.dismiss('self', e.currentTarget, false, true) }, '내 현재 알람 모두 해제 (이 기기만)') : null),
        notes));
  };

  /* ───────── 첫 시작 ───────── */
  V.welcome = function () {
    const art = h('div', { class: 'wl-art', 'aria-hidden': 'true' },
      h('span', { class: 'wl-spine' }),
      [['06:00', '물 한 잔', 'ember', 'drop', 1], ['06:30', '아침 러닝', 'iris', 'run', 0], ['07:10', '출근 준비', 'ember', 'bag', 0]].map(([t, n, k, ic, snz], i) =>
        h('span', { class: 'wl-item' + (snz ? ' has-snz' : ''), style: { '--i': i } }, h('span', { class: 'wl-t' }, t),
          h('span', { class: 'pill k-' + k, style: { '--cap': (48 + snz * 34) + 'px', '--ps': '48px' } }, h('span', { class: 'pill-head' }, icon(ic, 22)), snz ? h('span', { class: 'pill-snz' }, h('span', { class: 'snz-seg' })) : null),
          h('span', { class: 'wl-n' }, n, snz ? h('small', { class: 'snzl' }, '스누즈 5분 · 해제') : k === 'iris' ? h('small', null, '그룹 알람') : null))),
      h('span', { class: 'wl-now' }, h('b', null, '지금'), h('i')));
    return h('section', { class: 'view v-welcome', 'aria-labelledby': 't-wel' },
      h('div', { class: 'scroll' },
        sky('sky-welcome', [art]),
        h('div', { class: 'wl-body' },
          LA.logo(40),
          h('h1', { class: 'wl-h scr-title', id: 't-wel', tabindex: '-1' }, '하루의 흐름 위에', h('br'), h('em', null, '알람'), '을 놓아요'),
          h('p', { class: 'wl-s' }, '로그인 없이 바로 시작해요. 친구와 함께 울리는 그룹 알람만 계정이 필요해요.'),
          h('button', { type: 'button', class: 'btn primary xl', id: 'wl-start', onclick: () => LA.startLocal() }, '바로 알람 만들기'),
          h('button', { type: 'button', class: 'btn tonal xl', id: 'wl-account', onclick: () => LA.ageSheet() }, '계정·그룹으로 시작', h('small', null, '만 16세 이상')),
          h('button', { type: 'button', class: 'linkbtn center', id: 'wl-invite', onclick: () => LA.go('join', { inv: 'inv1' }) }, icon('mail', 18), '초대 링크가 있어요'))));
  };

  /* ───────── 알람 편집(전체 화면) ───────── */
  V.edit = function () {
    const U = LA.U, d = U.draft, S = LA.S;
    if (!d) return V.today();
    const isNew = !LA.alarm(d.id);
    const g = d.kind === 'group' ? LA.group(d.gid) : null;
    const locked = !!(g && !isNew && g.role === 'Member');
    const k = KC(d);
    const set = (patch) => { Object.assign(d, patch); LA.patchEdit(); };
    const head = h('header', { class: 'ehead k-' + k },
      h('div', { class: 'ehead-bar' },
        iconBtn('close', '닫기', () => LA.closeEdit(), 'glass', 'edit-close'),
        h('span', { class: 'ehead-t' }, isNew ? '새 알람' : '알람 편집'),
        !isNew ? iconBtn('trash', '알람 삭제', () => LA.confirmDelete(d.id), 'glass', 'edit-del') : h('span', { class: 'ibtn-sp' })),
      h('div', { class: 'ehead-main' },
        h('div', { class: 'ehead-pill', 'aria-hidden': 'true' }, h('span', { class: 'eh-dash' }), pill(d, null, 64)),
        h('div', { class: 'ehead-txt' },
          h('p', { class: 'eh-meta', id: 'eh-meta' }, d.hm + ' · ' + LA.days(d.days) + (g ? ' · ' + g.name : '')),
          h('label', { class: 'sr', for: 'ed-name' }, '알람 이름'),
          h('input', { class: 'eh-name scr-title', id: 'ed-name', value: d.name, maxlength: '24', placeholder: '알람 이름', disabled: locked, autocomplete: 'off',
            oninput: (e) => { d.name = e.target.value; } }),
          h('p', { class: 'eh-kind' }, icon(d.kind === 'group' ? 'users' : 'user', 16), d.kind === 'group' ? '그룹 알람' : '개인 알람'))));

    const timeCard = h('div', { class: 'card' },
      h('button', { type: 'button', class: 'big-time', id: 'ed-time', disabled: locked, onclick: () => LA.timeSheet(LA.hm2m(d.hm), (m) => set({ hm: LA.m2hm(m) })), 'aria-label': '시간 ' + LA.ampm(d.hm) + ' · 바꾸기' },
        h('span', { class: 'bt-hm' }, d.hm), h('span', { class: 'bt-ap' }, LA.ampm(d.hm)), icon('chevR', 20)),
      dayPicker(d.days, (days) => set({ days }), locked),
      h('button', { type: 'button', class: 'row', id: 'ed-tz', disabled: locked, onclick: () => LA.tzSheet(d, (tz) => set({ tz })) },
        icon('globe', 20), h('span', { class: 'row-l' }, '시간대'), h('span', { class: 'row-v' }, d.tz ? 'LA (America/Los_Angeles)' : '서울 · 내 시간대'), icon('chevR', 18)),
      d.tz ? h('p', { class: 'hint' }, '내 시간으로는 ' + (d.tzNote || '다른 날짜') + ' — 날짜가 바뀔 수 있어요.') : null,
      locked ? h('p', { class: 'hint lock' }, icon('lock', 16), '일정은 그룹 관리자만 바꿀 수 있어요. 참여·범위·소리는 내 설정이에요.') : null);

    const kindCard = h('div', { class: 'card' },
      h('p', { class: 'card-k' }, '종류'),
      seg({ label: '알람 종류', value: d.kind, id: 'ed-kind', cls: 'seg-kind', onChange: (v) => {
        if (v === 'group' && !S.signedIn) { LA.toast('그룹 알람은 로그인이 필요해요'); return; }
        const ag = S.groups.find((x) => x.role !== 'Member');
        if (v === 'group' && !ag) { LA.toast('관리자인 그룹이 없어요 — 그룹 알람은 관리자가 만들어요'); return; }
        set(v === 'group' ? { kind: 'group', gid: ag.id, joined: false, dScope: 'self', sScope: 'self', allowD: false, allowS: false } : { kind: 'personal', gid: null, on: true });
      }, options: [{ v: 'personal', label: '개인', icon: 'user', disabled: !isNew && d.kind !== 'personal' }, { v: 'group', label: '그룹', icon: 'users', disabled: !isNew && d.kind !== 'group' }] }),
      !S.signedIn ? h('p', { class: 'hint' }, '그룹 알람은 만 16세 이상 계정이 필요해요. 개인 알람은 이 기기에만 저장돼요.') : null,
      !isNew ? h('p', { class: 'hint' }, '저장된 알람은 종류를 바꿀 수 없어요.') : null,
      d.kind === 'group' && isNew ? h('div', { class: 'chips-row', role: 'radiogroup', 'aria-label': '그룹 선택' },
        S.groups.filter((x) => x.role !== 'Member').map((x) => h('button', { type: 'button', role: 'radio', class: 'fchip', 'aria-checked': d.gid === x.id ? 'true' : 'false', onclick: () => set({ gid: x.id }) }, x.name))) : null,
      d.kind === 'group' ? h('div', { class: 'row sw-row' }, icon('bell', 20), h('span', { class: 'row-l' }, '내 참여', h('small', null, '그룹에 가입해도 직접 켜야 울려요')), sw({ checked: !!d.joined, id: 'ed-join', label: '내 참여', onChange: (v) => { d.joined = v; } })) : null);

    const groupCard = d.kind === 'group' ? h('div', { class: 'card card-rules' },
      h('p', { class: 'card-k' }, '함께 울림 규칙', h('span', { class: 'card-k-s' }, '내 설정 · 기본은 내 기기만')),
      h('p', { class: 'rule-l', id: 'lbl-ds' }, '해제를 누르면'),
      seg({ label: '해제 범위', value: d.dScope, id: 'ed-ds', onChange: (v) => set({ dScope: v }), options: [{ v: 'self', label: '내 기기만' }, { v: 'group', label: '그룹 전체', disabled: !d.allowD }] }),
      h('p', { class: 'rule-l', id: 'lbl-ss' }, '스누즈를 누르면'),
      seg({ label: '스누즈 범위', value: d.sScope, id: 'ed-ss', onChange: (v) => set({ sScope: v }), options: [{ v: 'self', label: '내 기기만' }, { v: 'group', label: '그룹 전체', disabled: !d.allowS }] }),
      h('p', { class: 'hint' }, '‘그룹 전체’는 그 행동의 수신을 허용한 참여 멤버에게만 가요. 내가 같은 허용을 켜야 고를 수 있어요.'),
      h('div', { class: 'consent' },
        h('div', { class: 'row sw-row' }, icon('hand', 20), h('span', { class: 'row-l' }, '다른 멤버가 내 알람을 해제', h('small', null, d.allowD ? '허용함 · 끄면 바로 철회' : '꺼짐 · 기본')), sw({ checked: !!d.allowD, id: 'ed-allowd', label: '다른 멤버의 해제 허용', onChange: (v, b) => LA.consent(d, 'D', v, b) })),
        h('div', { class: 'row sw-row' }, icon('zzz', 20), h('span', { class: 'row-l' }, '다른 멤버가 내 알람을 스누즈', h('small', null, d.allowS ? '허용함 · 끄면 바로 철회' : '꺼짐 · 기본')), sw({ checked: !!d.allowS, id: 'ed-allows', label: '다른 멤버의 스누즈 허용', onChange: (v, b) => LA.consent(d, 'S', v, b) }))),
      h('button', { type: 'button', class: 'linkbtn', id: 'ed-rules', onclick: () => LA.rulesSheet() }, icon('info', 18), '원격 스누즈는 이렇게 제한돼요')) : null;

    const soundCard = h('div', { class: 'card' },
      h('button', { type: 'button', class: 'row', id: 'ed-sound', onclick: () => LA.soundSheet(d, (s) => set({ sound: s })) }, icon('volume', 20), h('span', { class: 'row-l' }, '소리'), h('span', { class: 'row-v' }, d.sound), icon('chevR', 18)),
      h('div', { class: 'row sw-row' }, icon('vibrate', 20), h('span', { class: 'row-l' }, '진동'), sw({ checked: !!d.vib, id: 'ed-vib', label: '진동', onChange: (v) => { d.vib = v; } })),
      h('p', { class: 'rule-l' }, '스누즈 길이', h('small', null, ' · 한 회차 최대 3번')),
      h('div', { class: 'durs', role: 'radiogroup', 'aria-label': '스누즈 길이' }, [5, 10, 15].map((n) => h('button', { type: 'button', role: 'radio', class: 'dur', id: 'ed-snz-' + n, 'aria-checked': d.snooze === n ? 'true' : 'false', onclick: () => set({ snooze: n }) }, h('b', null, String(n)), '분'))));

    const n3 = LA.nextThree(d);
    const previewCard = h('div', { class: 'card card-next' },
      h('p', { class: 'card-k' }, '다음 울림'),
      h('ol', { class: 'n3' }, n3.map((x, i) => h('li', { style: { '--i': i } }, h('span', { class: 'n3-dot k-' + k }), h('b', null, x.label), h('span', null, x.wd + ' ' + x.hm)))),
      h('p', { class: 'hint' }, icon('phone', 16), S.signedIn ? '이 기기 · ' + S.devices.filter((x) => x.recv && !x.me).map((x) => x.name).join(', ') + '에서 울려요' : '이 기기에서만 울려요'));

    const iconCard = h('div', { class: 'card' },
      h('p', { class: 'card-k' }, '아이콘', h('span', { class: 'tag-sug' }, icon('sparkle', 12), '제안')),
      h('div', { class: 'icons', role: 'radiogroup', 'aria-label': '알람 아이콘(장식)' }, LA.ALARM_ICONS.map((ic) => h('button', { type: 'button', role: 'radio', class: 'icn k-' + k, 'aria-checked': d.icon === ic ? 'true' : 'false', 'aria-label': ic, onclick: () => set({ icon: ic }) }, icon(ic, 22)))),
      h('p', { class: 'hint' }, '색은 종류를 뜻해요(개인 = 주황, 그룹 = 보라). 아이콘만 고를 수 있어요.'));

    return h('section', { class: 'view v-edit', 'aria-labelledby': 'ed-name' },
      h('div', { class: 'scroll' }, head, h('div', { class: 'ebody' }, timeCard, kindCard, groupCard, soundCard, previewCard, iconCard)),
      h('div', { class: 'savebar' }, h('button', { type: 'button', class: 'btn primary xl k-' + k, id: 'ed-save', onclick: () => LA.saveEdit() }, isNew ? '알람 추가' : '저장')));
  };

  function dayPicker(days, onChange, disabled) {
    const wrap = h('div', { class: 'days' });
    const row = h('div', { class: 'dayrow', role: 'group', 'aria-label': '반복 요일' });
    [1, 2, 3, 4, 5, 6, 0].forEach((i) => {
      const on = days.includes(i);
      row.appendChild(h('button', { type: 'button', class: 'day' + (i === 0 || i === 6 ? ' we' : ''), 'aria-pressed': on ? 'true' : 'false', 'aria-label': LA.WDF[i], disabled,
        onclick: () => onChange(on ? days.filter((x) => x !== i) : days.concat(i)) }, LA.WD[i]));
    });
    const pre = h('div', { class: 'presets' }, [['매일', [0, 1, 2, 3, 4, 5, 6]], ['평일', [1, 2, 3, 4, 5]], ['주말', [0, 6]]].map(([l, v]) =>
      h('button', { type: 'button', class: 'fchip', disabled, 'aria-pressed': [...days].sort().join() === [...v].sort().join() ? 'true' : 'false', onclick: () => onChange(v.slice()) }, l)));
    wrap.append(row, pre);
    return wrap;
  }
  LA.dayPicker = dayPicker;

  /* ───────── 시간 휠 ───────── */
  LA.wheel = function ({ value, onChange, label, step = 5, id, kind }) {
    let v = value;
    const ROW = 50;
    const list = h('div', { class: 'wh-list' });
    const band = h('div', { class: 'wh-band k-' + (kind || 'ember'), 'aria-hidden': 'true' }, icon('bell', 18), h('span', { class: 'wh-band-t' }));
    const box = h('div', { class: 'wheel', id, role: 'spinbutton', tabindex: '0', 'aria-label': label, 'aria-valuemin': '0', 'aria-valuemax': '1439' }, list, band);
    function paint(dir) {
      list.replaceChildren(...[-3, -2, -1, 0, 1, 2, 3].map((k) => h('span', { class: 'wh-row' + (k === 0 ? ' c' : ''), style: { '--k': Math.abs(k) }, onclick: () => k && setV(v + k * step) }, LA.m2hm(v + k * step))));
      band.lastChild.textContent = LA.m2hm(v);
      box.setAttribute('aria-valuenow', String(v));
      box.setAttribute('aria-valuetext', LA.ampm(LA.m2hm(v)));
      if (dir) LA.anim(list, [{ transform: 'translateY(' + dir * ROW + 'px)' }, { transform: 'translateY(0)' }], { spring: 'wheel' });
    }
    function setV(n, silent) {
      n = ((Math.round(n / step) * step) % 1440 + 1440) % 1440;
      if (n === v) return;
      const dir = ((n - v + 1440) % 1440) < 720 ? 1 : -1;
      v = n; paint(dir);
      if (!silent && onChange) onChange(v);
    }
    box.addEventListener('keydown', (e) => {
      const map = { ArrowUp: -step, ArrowDown: step, PageUp: -60, PageDown: 60 };
      if (map[e.key] != null) { e.preventDefault(); setV(v + map[e.key]); }
      else if (e.key === 'Home') { e.preventDefault(); setV(0); } else if (e.key === 'End') { e.preventDefault(); setV(1435); }
    });
    let acc = 0;
    box.addEventListener('wheel', (e) => { e.preventDefault(); acc += e.deltaY; if (Math.abs(acc) > 30) { setV(v + Math.sign(acc) * step); acc = 0; } }, { passive: false });
    let y0 = null;
    box.addEventListener('pointerdown', (e) => { y0 = e.clientY; box.setPointerCapture(e.pointerId); });
    box.addEventListener('pointermove', (e) => { if (y0 == null) return; const dy = (e.clientY - y0) / (LA.U.scale || 1); if (Math.abs(dy) > ROW * 0.7) { setV(v - Math.sign(dy) * step); y0 = e.clientY; } });
    box.addEventListener('pointerup', () => { y0 = null; });
    paint(0);
    const wrap = h('div', { class: 'wheel-wrap' },
      h('button', { type: 'button', class: 'wh-step', 'aria-label': step + '분 앞으로', onclick: () => setV(v - step) }, icon('chevD', 22, 'up')),
      box,
      h('button', { type: 'button', class: 'wh-step', 'aria-label': step + '분 뒤로', onclick: () => setV(v + step) }, icon('chevD', 22)));
    wrap.get = () => v;
    wrap.set = (n) => setV(n, true);
    return wrap;
  };

  /* ───────── 함께 ───────── */
  V.together = function () {
    const S = LA.S;
    const head = h('header', { class: 'band band-iris' },
      h('span', { class: 'band-lanes', 'aria-hidden': 'true' }, [0, 1, 2, 3, 4].map((i) => h('span', { style: { '--i': i } }))),
      h('div', { class: 'band-top' }, h('h1', { class: 'tab-title scr-title', id: 't-tog', tabindex: '-1' }, '함께'), h('div', { class: 'sky-actions' }, profileBtn())),
      h('p', { class: 'band-sub' }, S.signedIn ? '그룹 ' + S.groups.length + '개 · 오늘 그룹 알람 ' + LA.alarmsOn(LA.TODAY.wd).filter((a) => a.kind === 'group').length + '개' : '친구와 같은 시각에, 각자의 기기에서'));
    const body = h('div', { class: 'tbody' });
    if (!S.signedIn) {
      body.append(h('div', { class: 'empty' },
        h('div', { class: 'empty-art lanes-art', 'aria-hidden': 'true' }, [0, 1, 2].map((i) => h('span', { class: 'la-lane', style: { '--i': i } }, h('span', { class: 'la-pill' })))),
        h('p', { class: 'empty-t' }, '그룹 알람은 계정이 필요해요'),
        h('p', { class: 'empty-s' }, '만 16세 이상이면 Google로 시작할 수 있어요. 개인 알람은 로그인 없이 계속 써요.'),
        h('button', { type: 'button', class: 'btn primary', id: 'tog-login', onclick: () => LA.ageSheet() }, '계정·그룹으로 시작')),
      S.invites.length ? inviteCard(S.invites[0]) : null);
    } else {
      S.invites.forEach((iv) => body.append(inviteCard(iv)));
      S.groups.forEach((g) => body.append(groupCard(g)));
      body.append(h('button', { type: 'button', class: 'btn tonal', id: 'tog-new', onclick: () => LA.toast('그룹 만들기는 이 시안 범위 밖이에요') }, icon('plus', 20), '새 그룹 만들기'));
    }
    return h('section', { class: 'view v-together', 'aria-labelledby': 't-tog' }, h('div', { class: 'scroll' }, head, body));
  };
  function inviteCard(iv) {
    return h('div', { class: 'invite-card' },
      h('span', { class: 'ic-env', 'aria-hidden': 'true' }, icon('mail', 22)),
      h('div', null, h('p', { class: 'ic-t' }, iv.from + '님이 ‘' + iv.gname + '’에 초대했어요'), h('p', { class: 'ic-s' }, '멤버 ' + iv.members + '명 · 알람 ' + iv.alarms.length + '개 · 가입 전 미리 볼 수 있어요')),
      h('button', { type: 'button', class: 'btn small', id: 'inv-open', onclick: () => LA.go('join', { inv: iv.id }) }, '보기'));
  }
  function ribbon(alarms, opts) {
    const ts = alarms.map((a) => LA.hm2m(a.hm));
    const lo = Math.min(...ts) - 40, hi = Math.max(...ts) + 40;
    return h('div', { class: 'ribbon', 'aria-hidden': 'true' }, h('span', { class: 'rb-line' }),
      alarms.map((a) => h('span', { class: 'rb-item' + ((opts && opts.ghostAll) || !LA.active(a) ? ' ghost' : ''), style: { '--x': ((LA.hm2m(a.hm) - lo) / (hi - lo) * 100).toFixed(1) + '%' } },
        h('span', { class: 'rb-pill' }, icon(a.icon || 'bell', 14)), h('span', { class: 'rb-t' }, a.hm))));
  }
  function groupCard(g) {
    const al = LA.S.alarms.filter((a) => a.gid === g.id);
    const joined = al.filter((a) => a.joined).length;
    const nx = al.filter((a) => a.joined && a.days.includes(LA.TODAY.wd)).sort((x, y) => LA.hm2m(x.hm) - LA.hm2m(y.hm))[0];
    return h('button', { type: 'button', class: 'gcard', id: 'gc-' + g.id, onclick: (e) => LA.go('group', { id: g.id }, 'push', e.currentTarget) },
      h('span', { class: 'gc-top' },
        h('span', { class: 'gc-name' }, g.name),
        h('span', { class: 'avs' }, g.members.slice(0, 4).map((m) => avatar(m, 30)), g.members.length > 4 ? h('span', { class: 'av more' }, '+' + (g.members.length - 4)) : null)),
      al.length ? ribbon(al) : null,
      h('span', { class: 'gc-meta' }, '멤버 ' + g.members.length + ' · 내 역할 ' + g.role + ' · 참여 ' + joined + '/' + al.length),
      nx ? h('span', { class: 'gc-next' }, icon('bell', 16), '오늘 ' + nx.hm + ' ' + nx.name) : h('span', { class: 'gc-next mute' }, '오늘 참여 중인 알람 없음'));
  }

  /* ───────── 그룹 상세(멤버 레인) ───────── */
  V.group = function ({ id }) {
    const S = LA.S, U = LA.U, g = LA.group(id);
    if (!g) return V.together();
    const al = S.alarms.filter((a) => a.gid === g.id).sort((x, y) => LA.hm2m(x.hm) - LA.hm2m(y.hm));
    const todays = al.filter((a) => a.days.includes(LA.TODAY.wd));
    if (!U.laneAid || !todays.find((a) => a.id === U.laneAid)) {
      const now = LA.now();
      const started = todays.filter((a) => LA.hm2m(a.hm) <= now + 0.5);
      U.laneAid = (started[started.length - 1] || todays[0] || {}).id;
    }
    const sel = todays.find((a) => a.id === U.laneAid);
    const head = h('header', { class: 'ghead', style: { 'view-transition-name': 'grp-' + g.id } },
      h('span', { class: 'band-lanes', 'aria-hidden': 'true' }, [0, 1, 2, 3, 4].map((i) => h('span', { style: { '--i': i } }))),
      h('div', { class: 'ghead-bar' }, iconBtn('back', '뒤로', () => LA.back(), 'glass', 'g-back'), iconBtn('dots', '그룹 메뉴', () => LA.groupMenu(g.id), 'glass', 'g-menu')),
      h('h1', { class: 'gh-title scr-title', id: 't-group', tabindex: '-1' }, g.name),
      h('p', { class: 'gh-sub' }, '멤버 ' + g.members.length + '명 · 내 역할 ' + g.role + ' · 응답 공개 ' + g.members.filter((m) => (m.me ? g.myShare : m.share)).length + '명'),
      h('div', { class: 'gh-actions' },
        h('button', { type: 'button', class: 'btn on-band', id: 'g-invite', onclick: () => LA.inviteSheet(g.id) }, icon('link', 18), '초대하기'),
        h('button', { type: 'button', class: 'btn on-band ghost', id: 'g-share', onclick: () => LA.shareToggle(g.id, !g.myShare) }, icon(g.myShare ? 'eye' : 'eyeOff', 18), g.myShare ? '내 응답 공개 중' : '내 응답 비공개')));

    const occChips = todays.length ? h('div', { class: 'chips-row occ-chips', role: 'tablist', 'aria-label': '오늘 회차' },
      todays.map((a) => h('button', { type: 'button', role: 'tab', class: 'fchip', 'aria-selected': a.id === U.laneAid ? 'true' : 'false', id: 'occ-' + a.id, onclick: () => { U.laneAid = a.id; LA.render(); } }, a.hm + ' ' + a.name))) : null;

    const lanesCard = sel ? lanes(g, sel) : h('p', { class: 'hint pad' }, '오늘은 이 그룹 알람이 없어요.');

    const alarmList = h('ol', { class: 'glist' }, al.map((a) => h('li', { class: 'grow k-iris' + (a.joined ? '' : ' is-off') },
      h('span', { class: 'tl-spine' }, pill(a, null, 44)),
      h('button', { type: 'button', class: 'tl-main', onclick: (e) => LA.openEdit(a.id, e.currentTarget), 'aria-label': a.hm + ' ' + a.name + ' · ' + LA.days(a.days) + ' · 편집' },
        h('span', { class: 'tl-meta' }, LA.days(a.days) + (a.tz ? ' · LA 기준' : '')), h('span', { class: 'tl-title' }, h('b', { class: 'g-hm' }, a.hm), ' ' + a.name)),
      h('span', { class: 'tl-ctl' }, toggleFor(a, '-g')))));

    const mine = h('div', { class: 'card' },
      h('p', { class: 'card-k' }, '내 설정'),
      h('div', { class: 'row sw-row' }, icon('eyeOff', 20), h('span', { class: 'row-l' }, '내 해제·스누즈를 그룹에 공개', h('small', null, g.myShare ? '공개 중 · 끄면 지난 기록도 숨겨요' : '꺼짐 · 기본')),
        sw({ checked: !!g.myShare, id: 'g-share-sw', label: '내 해제·스누즈를 그룹에 공개', onChange: (v, b) => LA.shareToggle(g.id, v, b) })),
      h('p', { class: 'hint' }, '원격 해제·스누즈 허용은 알람마다 편집에서 따로 켜요(기본 꺼짐).'),
      h('button', { type: 'button', class: 'linkbtn danger', id: 'g-leave', onclick: () => LA.confirmLeave(g.id) }, icon('logout', 18), '그룹 나가기'));

    return h('section', { class: 'view v-group', 'aria-labelledby': 't-group' },
      h('div', { class: 'scroll' }, head,
        h('div', { class: 'gbody' },
          h('h2', { class: 'sec-t' }, '오늘 회차 응답', h('span', { class: 'sec-s', id: 'lane-upd' }, '업데이트 ' + LA.m2hm(LA.now()))),
          occChips, lanesCard,
          h('h2', { class: 'sec-t' }, '그룹 알람'), alarmList, mine)));
  };

  /** 멤버 레인: 가입 순 고정(순위·속도 정렬 없음). 공개 멤버만 상태, 비공개는 ‘비공개’ */
  function lanes(g, a) {
    const S = LA.S, now = LA.now(), key = a.id + '@' + LA.todayKey;
    const data = S.lanes[key] || {};
    const m0 = LA.hm2m(a.hm);
    const states = g.members.map((m) => {
      if (m.me) { const o = LA.occ(a.id); return { m, vis: true, me: true, st: a.joined ? (o || null) : { res: 'off' } }; }
      if (!m.share) return { m, vis: false };
      return { m, vis: true, st: data[m.id] || null };
    });
    let hi = m0 + 15;
    states.forEach((s) => { if (s.st && s.st.at) hi = Math.max(hi, LA.hm2m(s.st.at) + 4); if (s.st && s.st.snoozes) s.st.snoozes.forEach((x) => { hi = Math.max(hi, LA.hm2m(x[1]) + 4); }); if (s.st && s.st.until) hi = Math.max(hi, LA.hm2m(s.st.until) + 4); });
    const lo = m0 - 5;
    if (now > lo && now < m0 + 60) hi = Math.max(hi, Math.min(m0 + 60, now + 3));
    const H = 260, y = (t) => ((t - lo) / (hi - lo)) * H;
    const ticks = [];
    for (let t = Math.ceil(lo / 5) * 5; t <= hi; t += 5) if (!(now > lo && now < hi && Math.abs(t - now) < 2.6)) ticks.push(t);
    const started = now >= m0;
    const laneEls = states.map((s, i) => {
      const lab = s.m.me ? '나' : s.m.name;
      let marks = [], status = '';
      if (!s.vis) status = '비공개';
      else if (s.st && s.st.res === 'off') status = '참여 안 함';
      else if (!s.st) status = started ? '보고 없음' : '예정';
      else {
        const st = s.st;
        (st.snoozes || []).forEach((x) => marks.push(h('span', { class: 'ln-snz', style: { top: y(LA.hm2m(x[0])) + 'px', height: (y(LA.hm2m(x[1])) - y(LA.hm2m(x[0]))) + 'px' } })));
        if (st.res === 'snoozed' && st.until) marks.push(h('span', { class: 'ln-snz live', style: { top: y(LA.hm2m(st.since || a.hm)) + 'px', height: Math.max(8, y(LA.hm2m(st.until)) - y(LA.hm2m(st.since || a.hm))) + 'px' } }));
        marks.push(h('span', { class: 'ln-pill' + (st.res === 'ringing' ? ' ringing' : ''), style: { top: y(m0) + 'px' } }, icon(a.icon || 'bell', 14)));
        if (st.at && (st.res === 'dismiss' || st.res === 'groupApplied' || st.res === 'timeout')) {
          const ry = y(LA.hm2m(st.at)), near = Math.abs(ry - y(m0)) < 30 && !(st.snoozes && st.snoozes.length);
          marks.push(h('span', { class: 'ln-res r-' + st.res + (near ? ' near' : ''), style: { top: (near ? y(m0) + 10 : ry) + 'px' } }, icon(st.res === 'dismiss' ? 'check' : st.res === 'timeout' ? 'clock' : 'signal', 13)));
        }
        status = st.res === 'dismiss' ? '해제 ' + st.at : st.res === 'groupApplied' ? '그룹 명령 적용 ' + st.at : st.res === 'timeout' ? '자동 종료 ' + st.at : st.res === 'snoozed' ? '스누즈 중' : st.res === 'ringing' ? '울리는 중' : '';
        if (st.snoozes && st.snoozes.length && st.res === 'dismiss') status = '스누즈 ' + st.snoozes.length + ' · 해제 ' + st.at;
      }
      return h('div', { class: 'lane' + (s.vis ? '' : ' priv') + (s.me ? ' me' : ''), role: 'listitem', style: { '--i': i }, 'aria-label': lab + ' · ' + status + (s.me && !g.myShare ? ' · 다른 멤버에게는 비공개' : '') },
        h('span', { class: 'ln-head', 'aria-hidden': 'true' }, avatar(s.m, 32), h('span', { class: 'ln-name' }, lab)),
        h('span', { class: 'ln-track', 'aria-hidden': 'true', style: { height: H + 'px' } }, h('span', { class: 'ln-line' }),
          !s.vis ? h('span', { class: 'ln-lock' }, icon('lock', 16)) : null, marks),
        h('span', { class: 'ln-st', 'aria-hidden': 'true' }, status, s.me && !g.myShare ? h('small', null, '나만 보여요') : null));
    });
    const showNow = now > lo && now < hi;
    return h('div', { class: 'lanes-card' },
      h('div', { class: 'lanes' + (LA.U.animLanes ? ' grow' : ''), style: { '--H': H + 'px' } },
        h('div', { class: 'ln-axis', 'aria-hidden': 'true' }, ticks.map((t) => h('span', { style: { top: y(t) + 'px' } }, LA.m2hm(t)))),
        h('div', { class: 'ln-cols', role: 'list', 'aria-label': a.hm + ' ' + a.name + ' 회차 · 멤버별 응답(가입 순)' },
          !started ? h('span', { class: 'ln-plan', style: { top: y(m0) + 'px' }, 'aria-hidden': 'true' }, a.hm + ' 예정') : null,
          laneEls,
          showNow ? h('span', { class: 'ln-now', style: { top: y(now) + 'px' }, 'aria-hidden': 'true' }, h('b', null, LA.m2hm(now))) : null)),
      h('p', { class: 'hint' }, icon('eyeOff', 16), '응답 공개를 켠 멤버만 보여요. 순서는 가입 순이에요. 해제는 기상 증명이 아니에요.'));
  }

  /* ───────── 초대 미리보기 → 참여 선택 ───────── */
  V.join = function ({ inv, step }) {
    const S = LA.S, iv = S.invites.find((x) => x.id === inv) || S.invites[0];
    if (!iv) return V.together();
    const U = LA.U;
    const head = h('header', { class: 'ghead join' },
      h('span', { class: 'band-lanes', 'aria-hidden': 'true' }, [0, 1, 2, 3, 4].map((i) => h('span', { style: { '--i': i } }))),
      h('div', { class: 'ghead-bar' }, iconBtn('back', '뒤로', () => LA.back(), 'glass', 'j-back')),
      h('p', { class: 'kicker on-band' }, step === 2 ? '2/2 · 참여할 알람 고르기' : '1/2 · 초대 미리보기'),
      h('h1', { class: 'gh-title scr-title', id: 't-join', tabindex: '-1' }, step === 2 ? '어떤 알람에 참여할까요?' : iv.gname),
      h('p', { class: 'gh-sub' }, step === 2 ? '가입했어요. 지금은 모든 알람이 꺼져 있어요.' : iv.from + '님의 초대 · 멤버 ' + iv.members + '명 · 알람 ' + iv.alarms.length + '개'));
    let body;
    if (step === 2) {
      U.joinPick = U.joinPick || {};
      body = h('div', { class: 'gbody' },
        h('ol', { class: 'glist' }, iv.alarms.map((a, i) => {
          const fa = { id: 'j' + i, kind: 'group', name: a.name, hm: a.hm, days: a.days, joined: !!U.joinPick[i], icon: ['run', 'sun', 'bag'][i % 3] };
          return h('li', { class: 'grow k-iris' + (fa.joined ? '' : ' is-off') }, h('span', { class: 'tl-spine' }, pill(fa, null, 44)),
            h('span', { class: 'tl-main static' }, h('span', { class: 'tl-meta' }, LA.days(a.days)), h('span', { class: 'tl-title' }, h('b', { class: 'g-hm' }, a.hm), ' ' + a.name)),
            h('span', { class: 'tl-ctl' }, ringToggle({ checked: fa.joined, group: true, id: 'jp-' + i, label: a.name + ' · 내 참여', onChange: (v) => { U.joinPick[i] = v; LA.render(); } })));
        })),
        h('p', { class: 'hint' }, icon('info', 16), '가입만으로는 아무 알람도 울리지 않아요. 켠 알람만 이 기기에 예약돼요.'),
        h('button', { type: 'button', class: 'btn primary xl k-iris', id: 'join-done', onclick: () => LA.finishJoin(iv.id) }, '완료'));
    } else {
      body = h('div', { class: 'gbody' },
        h('div', { class: 'card' }, h('p', { class: 'card-k' }, '이 그룹의 알람'), ribbon(iv.alarms.map((a, i) => ({ hm: a.hm, icon: ['run', 'sun', 'bag'][i % 3], kind: 'group', joined: true, days: a.days })), { ghostAll: true }),
          h('ul', { class: 'plain' }, iv.alarms.map((a) => h('li', null, h('b', null, a.hm), ' ' + a.name + ' · ' + LA.days(a.days))))),
        h('div', { class: 'card' }, h('p', { class: 'card-k' }, '가입하면 공유되는 것'),
          h('ul', { class: 'share-list' },
            h('li', null, icon('user', 18), h('span', null, h('b', null, '표시 이름과 역할'), ' — 멤버에게 보여요')),
            h('li', null, icon('eyeOff', 18), h('span', null, h('b', null, '해제·스누즈 응답'), ' — ‘응답 공개’를 켤 때만(기본 꺼짐)')),
            h('li', null, icon('lock', 18), h('span', null, h('b', null, '개인 알람'), ' — 그룹에 절대 보이지 않아요')))),
        h('div', { class: 'card' }, h('label', { class: 'card-k', for: 'join-name' }, '표시 이름'),
          h('input', { class: 'field', id: 'join-name', value: S.signedIn ? S.me.name : '', maxlength: '16', placeholder: '그룹에서 쓸 이름', oninput: (e) => { U.joinName = e.target.value; } })),
        h('button', { type: 'button', class: 'btn primary xl k-iris', id: 'join-go', onclick: () => LA.acceptInvite(iv.id) }, S.signedIn ? '가입하기' : '계정으로 가입하기 (16+)'),
        h('button', { type: 'button', class: 'linkbtn center', onclick: () => LA.back() }, '나중에'));
    }
    return h('section', { class: 'view v-group v-join', 'aria-labelledby': 't-join' }, h('div', { class: 'scroll' }, head, body));
  };

  /* ───────── 기록 ───────── */
  const RES = {
    dismiss: ['해제', 'check', 'done'], snooze: ['스누즈', 'zzz', 'lagoon'], timeout: ['자동 종료(미응답)', 'clock', 'warn'],
    unknown: ['결과 미확인', 'info', 'mute'], groupApplied: ['그룹 명령 적용', 'signal', 'iris'], test: ['시험 울림', 'play', 'mute'],
  };
  V.history = function () {
    const S = LA.S, U = LA.U;
    const f = U.hFilter || 'all';
    const items = S.history.filter((x) => f === 'all' || (f === 'other' ? ['unknown', 'test'].includes(x.res) : x.res === f));
    const byDate = {};
    items.forEach((x) => { (byDate[x.date] = byDate[x.date] || []).push(x); });
    const dates = Object.keys(byDate).sort().reverse();
    const head = h('header', { class: 'band band-lagoon' },
      h('span', { class: 'band-lanes', 'aria-hidden': 'true' }, [0, 1, 2, 3, 4].map((i) => h('span', { style: { '--i': i } }))),
      h('div', { class: 'band-top' }, h('h1', { class: 'tab-title scr-title', id: 't-his', tabindex: '-1' }, '기록'), h('div', { class: 'sky-actions' }, profileBtn())),
      h('p', { class: 'band-sub' }, '내 기기·계정의 응답만 보여요'));
    const filters = h('div', { class: 'chips-row hf', role: 'radiogroup', 'aria-label': '기록 필터' },
      [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['timeout', '자동 종료'], ['groupApplied', '그룹 명령'], ['other', '기타']].map(([v, l]) =>
        h('button', { type: 'button', role: 'radio', class: 'fchip', id: 'hf-' + v, 'aria-checked': f === v ? 'true' : 'false', onclick: () => { U.hFilter = v; LA.render(); } }, l)));
    const label = (dk) => (dk === LA.todayKey ? '오늘' : dk === '2026-10-19' ? '어제' : '') + ' · 10월 ' + Number(dk.slice(8)) + '일 ' + LA.WDF[LA.WEEK.find((w) => w.key === dk) ? LA.WEEK.find((w) => w.key === dk).wd : 0];
    const body = h('div', { class: 'hbody' }, filters,
      dates.length ? dates.map((dk) => h('section', { class: 'hday' }, h('h2', { class: 'sec-t' }, label(dk).replace(/^ · /, '')),
        h('ol', { class: 'hlist' }, byDate[dk].map((x) => {
          const r = RES[x.res] || RES.unknown;
          const tone = x.kind === 'group' ? 'iris' : x.kind === 'test' ? 'mute' : 'ember';
          return h('li', { class: 'hrow' },
            h('span', { class: 'h-time' }, x.hm),
            h('span', { class: 'h-pill k-' + tone, 'aria-hidden': 'true' }, icon(r[1], 18)),
            h('span', { class: 'h-txt' },
              h('span', { class: 'h-name' }, x.name, h('span', { class: 'chip chip-' + r[2] }, x.res === 'test' ? (x.heard ? '시험 울림 · 들렸어요' : '시험 울림 · 안 들렸어요') : r[0] + (x.n ? ' ' + x.n + '회' : ''))),
              h('span', { class: 'h-meta' }, [x.kind === 'group' ? '그룹 알람' : x.kind === 'test' ? '준비 상태 확인' : '개인 알람', x.src === 'account' ? '계정 기록' : '이 기기', x.scope === 'group' ? (x.res === 'groupApplied' ? (x.from ? x.from + '님의 그룹 해제' : '다른 멤버의 명령') : '그룹 전체로 보냄') : null].filter(Boolean).join(' · '))));
        })))) : h('div', { class: 'empty small' }, h('p', { class: 'empty-t' }, '아직 기록이 없어요'), h('p', { class: 'empty-s' }, '알람이 울리고 해제·스누즈하면 여기에 남아요.')),
      h('p', { class: 'foot-note' }, icon('info', 16), '해제는 기상 증명이 아니에요. 다른 멤버의 명령으로 꺼진 건 ‘그룹 명령 적용’으로 따로 적어요.'));
    return h('section', { class: 'view v-history', 'aria-labelledby': 't-his' }, h('div', { class: 'scroll' }, head, body));
  };
})();
