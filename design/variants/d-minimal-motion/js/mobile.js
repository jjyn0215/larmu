/* Android 앱 화면 렌더러. 모든 사용자 문자열은 h()의 텍스트 노드로만 들어간다. */
(function () {
  const { h, icon, sw, seg, label, odo } = window.D;
  const store = window.store;
  const App = window.App;
  const Motion = window.Motion;
  const ui = App.ui;

  const READY = {
    exact: ['정확한 알람', '정한 시각에 정확히 울리려면 필요해요.'],
    notif: ['알림', '울림 알림과 스누즈 상태를 보여줘요.'],
    fullscreen: ['전체 화면 알림', '잠금 화면 위에 울림 화면을 띄워요. 제한되면 알림만 보일 수 있어요.'],
    volume: ['알람 음량', '알람 음량이 0이면 진동만 울려요.'],
    battery: ['배터리 최적화', '일부 제조사는 백그라운드 앱을 제한해요.'],
    dnd: ['방해 금지 예외', '방해 금지 중에도 알람은 울리도록 확인해요.']
  };
  const READY_VAL = { ok: '허용됨', ask: '허용 필요', limited: '제한됨', check: '확인 필요' };
  const ROLE = { owner: 'Owner', admin: 'Admin', member: 'Member' };

  /* ---------- 작은 컴포넌트 ---------- */
  /* o.odo = 오도미터 키(바뀐 자리만 굴러감), o.share = 공유 요소 id(행 시각 ↔ 편집 시각, 24시간제에서만) */
  function timeEl(hh, mm, cls, o) {
    o = o || {};
    const t = store.time(hh, mm);
    let body = t.t;
    if (o.odo) body = odo(t.t, o.odo);
    else if (o.share && !t.ap) {
      const p = t.t.split(':');
      body = h('span', { class: 'tt', 'data-share': o.share },
        h('span', { class: 'tt-p', 'data-sp': 'h' }, p[0]), h('span', { class: 'tt-p', 'data-sp': 'c' }, ':'), h('span', { class: 'tt-p', 'data-sp': 'm' }, p[1]));
    }
    return h('span', { class: 'tnum ' + (cls || '') }, t.ap ? h('span', { class: 'ap' }, t.ap) : null, body);
  }
  function title(text, sub) {
    return h('div', { class: 'ttl' },
      h('h1', { class: 'title', tabindex: '-1', 'data-focus-start': '' }, text),
      sub ? h('p', { class: 'ttl-sub' }, sub) : null);
  }
  function topbar(opts) {
    return h('div', { class: 'topbar' },
      opts.back ? h('button', { type: 'button', class: 'tb-btn tb-back', onclick: opts.onBack || App.back, 'data-k': 'tb-back' }, icon('back'), opts.back) : h('span'),
      opts.center ? h(opts.h1 ? 'h1' : 'p', { class: 'tb-center', tabindex: opts.h1 ? '-1' : null, 'data-focus-start': opts.h1 ? '' : null }, opts.center) : h('span'),
      opts.right || h('span'));
  }
  function ig(children, cls, attrs) { return h('div', Object.assign({ class: 'ig' + (cls ? ' ' + cls : '') }, attrs || {}), children); }
  function row(o) {
    const inner = [
      o.lead || null,
      h('span', { class: 'row-main' },
        o.kicker ? h('span', { class: 'lbl' }, o.kicker) : null,
        h('span', { class: 'row-t' + (o.danger ? ' danger' : '') }, o.title),
        o.sub ? h('span', { class: 'row-s', 'data-tx': o.subTx || null }, o.sub) : null),
      o.value !== undefined && o.value !== null ? h('span', { class: 'row-v' + (o.warn ? ' warn' : ''), 'data-tx': o.tx || null }, o.warn ? h('span', { class: 'dot', 'aria-hidden': 'true' }) : null, o.value) : null,
      o.onclick && o.chev !== false ? icon('chev', 'row-chev') : null
    ];
    /* o.dkey = 목록 안 행 키(data-list 컨테이너에서 추가/삭제 모션) */
    if (o.onclick) return h('button', { type: 'button', class: 'row row-btn', onclick: o.onclick, 'data-k': o.key || null, 'data-key': o.dkey || null }, inner);
    return h('div', { class: 'row' + (o.stack ? ' row-stack' : ''), 'data-key': o.dkey || null }, inner, o.right || null);
  }
  function note(text, cls) { return h('p', { class: 'note' + (cls ? ' ' + cls : '') }, text); }
  function badge(text, warn) { return h('span', { class: 'bdg' + (warn ? ' warn' : '') }, warn ? h('span', { class: 'dot', 'aria-hidden': 'true' }) : null, text); }
  function btn(text, onclick, cls, attrs) { return h('button', Object.assign({ type: 'button', class: 'btn ' + (cls || 'btn-primary'), onclick }, attrs || {}), text); }
  function sec(text) { return h('h2', { class: 'lbl sec' }, text); }
  function mono(name) { return h('span', { class: 'mono', 'aria-hidden': 'true' }, (name || '?').slice(0, 1)); }
  function aname(a) { return a.name || '알람'; }
  function devicesFor(a) {
    if (!store.s.loggedIn || !store.s.devices.length) return '이 휴대폰';
    const ds = store.s.devices.filter((d) => d.receive && !d.web);
    if (!ds.length) return '없음';
    return ds.map((d) => (d.current ? '이 휴대폰' : d.name + (d.applied ? '' : ' (동기화 후)'))).join(', ');
  }
  function todayLine() {
    const n = new Date();
    return (n.getMonth() + 1) + '월 ' + n.getDate() + '일 ' + store.DOW_FULL[n.getDay()];
  }

  /* ---------- 폰 프레임 ---------- */
  function phone() {
    const r = ui.route;
    const map = { welcome, today, edit, ring, together, group, invite, join, history, ready, settings };
    const res = (map[r] || today)();
    const tabs = ['today', 'together', 'history'].indexOf(r) >= 0;
    const n = new Date();
    const isRing = r === 'ring' && ui.ring;
    return h('div', { class: 'phone-wrap' },
      h('div', { class: 'phone' + (isRing ? ' ringing' : '') },
        h('div', { class: 'status', 'aria-hidden': 'true' },
          h('span', null, odo(store.pad(n.getHours()) + ':' + store.pad(n.getMinutes()), 'status-clock', { sr: false })),
          h('span', { class: 'status-r' }, store.s.online ? null : h('span', { class: 'st-off' }, '오프라인'), h('span', { class: 'st-sig' }, h('i'), h('i'), h('i'), h('i')), h('span', { class: 'st-bat' }, h('i')))),
        h('div', { class: 'scr' + (tabs ? ' has-tabs' : '') }, res),
        tabs ? tabbar(r) : null,
        h('div', { class: 'toasts' + (tabs ? ' above-tabs' : ''), id: 'toasts', 'aria-live': 'polite', role: 'status' }),
        ui.sheet ? sheet() : null,
        isRing ? null : h('div', { class: 'gesture', 'aria-hidden': 'true' })),
      h('p', { class: 'phone-cap' }, 'Android · 412×915dp · ' + (ui.theme === 'dark' ? '다크' : '라이트') + (store.s.online ? '' : ' · 오프라인') + (Motion.reduced() ? ' · 모션 줄이기' : '')));
  }
  function tabbar(cur) {
    const T = [['today', '오늘'], ['together', '함께'], ['history', '기록']];
    return h('nav', { class: 'tabs', 'aria-label': '주 메뉴' }, T.map((t) =>
      h('button', { type: 'button', class: 'tab' + (t[0] === cur ? ' cur' : ''), 'aria-current': t[0] === cur ? 'page' : null, 'data-k': 'tab-' + t[0],
        onclick: () => App.tab(t[0]) }, h('span', { class: 'tab-dot', 'aria-hidden': 'true' }), t[1])));
  }

  /* ---------- 첫 시작 ---------- */
  function welcome() {
    return h('div', { class: 'welcome' },
      h('div', { class: 'wl-top' },
        h('p', { class: 'lbl' }, "LET'S ALARM"),
        h('p', { class: 'tnum t-ring wl-clock', 'aria-hidden': 'true' }, '07:00'),
        h('h1', { class: 'wl-h', tabindex: '-1', 'data-focus-start': '' }, '같이 일어나는 알람'),
        h('p', { class: 'wl-p' }, '혼자 쓰면 이 기기의 알람, 함께 쓰면 그룹 알람이에요. 해제와 스누즈를 어디까지 전할지는 알람마다 내가 정해요.')),
      h('div', { class: 'wl-actions' },
        h('button', { type: 'button', class: 'btn btn-primary btn-tall', 'data-k': 'wl-local', onclick: () => { store.s.onboarded = true; store.save(); App.openEdit(null); } },
          h('span', null, '바로 알람 만들기'), h('span', { class: 'btn-sub' }, '계정 없이 · 이 기기에서')),
        h('button', { type: 'button', class: 'btn btn-outline btn-tall', 'data-k': 'wl-acct', onclick: () => App.requireLogin(() => App.tab('today')) },
          h('span', null, '계정·그룹으로 시작'), h('span', { class: 'btn-sub' }, '만 16세 이상 · Google 로그인')),
        h('button', { type: 'button', class: 'btn btn-text', 'data-k': 'wl-inv', onclick: () => { store.s.onboarded = true; store.save(); if (store.s.invites[0]) App.go('invite', { id: store.s.invites[0].id }); } }, '초대 링크가 있어요')));
  }

  /* ---------- 오늘 ---------- */
  function today() {
    const s = store.s;
    const armed = s.alarms.filter((a) => store.armed(a)).map((a) => ({ a, o: store.nextOcc(a) })).filter((x) => x.o).sort((x, y) => x.o.at - y.o.at);
    const next = armed[0];
    const issues = store.issues();
    const f = ui.filter.today;
    const list = s.alarms.filter((a) => f === 'all' || a.kind === (f === 'group' ? 'group' : 'personal'))
      .slice().sort((x, y) => (x.hour * 60 + x.minute) - (y.hour * 60 + y.minute));

    const head = h('div', { class: 'hd' },
      title('오늘', todayLine()),
      h('div', { class: 'hd-act' },
        h('button', { type: 'button', class: 'icon-btn', 'aria-label': '알람 추가', 'data-k': 'add', onclick: () => App.openEdit(null) }, icon('plus')),
        h('button', { type: 'button', class: 'icon-btn avatar', 'aria-label': '설정' + (issues.length ? ' · 준비 상태 확인 ' + issues.length + '개' : ''), 'data-k': 'profile', onclick: () => App.go('settings') },
          s.user ? s.user.name.slice(0, 1) : icon('person'), issues.length ? h('span', { class: 'av-dot', 'aria-hidden': 'true' }) : null)));

    let hero;
    if (next) {
      const a = next.a, o = next.o;
      const g = a.kind === 'group' ? store.group(a.groupId) : null;
      hero = h('section', { class: 'card hero', 'aria-labelledby': 'hero-l' },
        h('p', { class: 'lbl acc', id: 'hero-l', 'data-tx': 'hero-l' }, o.snoozed ? '스누즈 중 · 다시 울림' : '다음 알람'),
        timeEl(o.hour, o.minute, 't-hero', { odo: 'hero-time' }),
        h('p', { class: 'hero-when' }, odo(store.when(o) + ' · ' + store.left(o.minutes), 'hero-left')),
        h('p', { class: 'hero-name', 'data-tx': 'hero-name' }, aname(a)),
        h('div', { class: 'meta2' },
          h('div', null, h('p', { class: 'lbl' }, '종류'), h('p', { class: 'meta-v', 'data-tx': 'hero-kind' }, g ? '그룹 · ' + g.name : '개인')),
          h('div', null, h('p', { class: 'lbl' }, '울릴 기기'), h('p', { class: 'meta-v', 'data-tx': 'hero-dev' }, devicesFor(a)))),
        o.snoozed ? h('button', { type: 'button', class: 'btn btn-text btn-left', 'data-k': 'ring-now', 'data-reveal': 'ring-now', onclick: () => App.startRing(a.id) }, '지금 다시 울리기(시연)') : null);
    } else {
      hero = h('section', { class: 'card hero empty' },
        h('p', { class: 'lbl' }, '다음 알람'),
        h('p', { class: 'tnum t-hero muted', 'aria-hidden': 'true' }, odo('--:--', 'hero-time', { sr: false })),
        h('p', { class: 'hero-when', 'data-tx': 'hero-empty' }, s.alarms.length ? '켜진 알람이 없어요' : '아직 알람이 없어요'),
        btn('알람 만들기', () => App.openEdit(null), 'btn-primary', { 'data-k': 'empty-add' }));
    }

    const rd = ig([
      row({ title: '울림 준비 상태', sub: issues.length ? issues.map((k) => READY[k][0]).join(' · ') : '정확한 알람·알림·전체 화면 모두 허용됨',
        value: issues.length ? '확인 ' + issues.length : '준비됨', warn: issues.length > 0, onclick: () => App.go('ready'), key: 'r-ready' }),
      row({ title: '1분 시험 울림', sub: '실제로 소리가 들리는지 확인해요', onclick: () => App.go('ready'), key: 'r-test' })
    ]);

    const alarms = list.length ? ig(list.map(alarmRow), 'ig-alarms', { 'data-list': 'alarms' }) : note(f === 'all' ? '알람이 없어요. 오른쪽 위 + 로 추가하세요.' : '이 종류의 알람이 없어요.');
    return h('div', { class: 'pad' }, head, hero,
      sec('준비'), rd,
      h('div', { class: 'sec-row' }, sec('내 알람'), h('span', { class: 'cnt' }, odo(String(s.alarms.filter((a) => store.armed(a)).length), 'cnt-on'), '개 켜짐')),
      seg([{ value: 'all', label: '전체' }, { value: 'personal', label: '개인' }, { value: 'group', label: '그룹' }], f, (v) => { ui.filter.today = v; App.render(false); }, '알람 종류 필터', { key: 'f-today' }),
      alarms,
      !s.loggedIn && s.alarms.length ? note('로그인 전 알람은 이 기기에만 저장돼요. 로그인하면 옮길 알람을 고를 수 있어요.') : null);
  }

  function alarmRow(a) {
    const g = a.kind === 'group' ? store.group(a.groupId) : null;
    const on = a.kind === 'group' ? a.participating : a.enabled;
    const o = store.nextOcc(a);
    const b = [];
    if (a.kind === 'personal' && !a.enabled) b.push(badge('꺼짐'));
    if (a.kind === 'group' && !a.participating) b.push(badge('참여 안 함'));
    if (a.occ && a.occ.state === 'snoozed' && o && o.snoozed) b.push(badge('스누즈 중 · ' + store.timeStr(o.hour, o.minute), true));
    if (a.sync === 'pending') b.push(badge('동기화 대기', true));
    if (a.remoteUnconfirmed) b.push(badge('원격 미확인', true));
    if (a.tz !== 'Asia/Seoul') b.push(badge(store.zoneName(a.tz) + ' 시간'));
    if (a.sync === 'local' && store.s.loggedIn) b.push(badge('이 기기에만'));
    return h('div', { class: 'arow' + (store.armed(a) ? '' : ' off'), 'data-key': a.id, 'data-fresh': Motion.fresh('a', a.id) ? '1' : null },
      h('button', { type: 'button', class: 'arow-main', 'data-k': 'edit-' + a.id, onclick: () => App.openEdit(a.id) },
        h('span', { class: 'lbl' }, store.days(a.days) + (g ? ' · ' + g.name : '')),
        timeEl(a.hour, a.minute, 't-row', { share: a.id }),
        h('span', { class: 'arow-name' }, aname(a)),
        h('span', { class: 'bdgs', 'data-tx': 'bdg-' + a.id, 'data-grow': '' }, b)),
      h('div', { class: 'arow-sw' },
        sw(on, aname(a) + (a.kind === 'group' ? ' 내 참여' : ' 켜기'), (v) => App.toggleAlarm(a, v), { key: 'sw-' + a.id }),
        a.kind === 'group' ? h('span', { class: 'sw-cap', 'aria-hidden': 'true' }, '참여') : null));
  }

  /* ---------- 알람 편집 ---------- */
  function edit() {
    if (!ui.draft) { ui.draft = store.alarm({ id: null }); ui.draft._new = true; }
    const d = ui.draft;
    const s = store.s;
    const g = d.kind === 'group' ? store.group(d.groupId) : null;
    const canDefine = d.kind === 'personal' || !g || g.role !== 'member';
    const adminGroups = s.groups.filter((x) => x.role !== 'member');
    const rr = () => App.render(false);

    const setHour = (v) => {
      if (isNaN(v)) return;
      if (s.hour12) { const pm = d.hour >= 12; v = ((v % 12) + 12) % 12; d.hour = v + (pm ? 12 : 0); }
      else d.hour = ((v % 24) + 24) % 24;
      rr();
    };
    const setMin = (v) => { if (isNaN(v)) return; d.minute = ((v % 60) + 60) % 60; rr(); };
    const hourShown = s.hour12 ? (d.hour % 12 === 0 ? 12 : d.hour % 12) : d.hour;
    /* 입력칸 위에 같은 크기의 숫자 면(.tp-face, aria-hidden)을 겹쳐 바뀐 자리만 굴린다. 입력 중에는 실제 입력 글자가 보인다 */
    const shareId = !d._new && !s.hour12 ? d.id : null;
    function unit(lbl, val, min, max, set, step, part) {
      const ok = 'tp-' + part;
      return h('div', { class: 'tp-u' },
        h('button', { type: 'button', class: 'tp-a', 'aria-label': lbl + ' 올리기', disabled: !canDefine, 'data-k': 'up-' + lbl, onclick: () => { Motion.hint(ok, 1); set((lbl === '시' ? hourShown : val) + step); } }, icon('up')),
        h('div', { class: 'tp-win' },
          h('input', { class: 'tp-i tnum', type: 'number', inputmode: 'numeric', min, max, value: store.pad(val), 'aria-label': lbl, disabled: !canDefine, 'data-k': 'in-' + lbl,
            onchange: (e) => set(parseInt(e.target.value, 10)) }),
          h('span', { class: 'tp-face tnum', 'aria-hidden': 'true' }, h('span', { class: 'tp-p', 'data-sp': part }, odo(store.pad(val), ok, { sr: false })))),
        h('button', { type: 'button', class: 'tp-a', 'aria-label': lbl + ' 내리기', disabled: !canDefine, 'data-k': 'dn-' + lbl, onclick: () => { Motion.hint(ok, -1); set((lbl === '시' ? hourShown : val) - step); } }, icon('down')));
    }
    const picker = h('div', { class: 'tp', role: 'group', 'aria-label': '울릴 시각', 'data-share': shareId },
      unit('시', hourShown, s.hour12 ? 1 : 0, s.hour12 ? 12 : 23, setHour, 1, 'h'),
      h('span', { class: 'tp-colon tnum', 'aria-hidden': 'true' }, h('span', { class: 'tp-p', 'data-sp': 'c' }, ':')),
      unit('분', d.minute, 0, 59, setMin, 1, 'm'));
    const ampm = s.hour12 ? seg([{ value: 'am', label: '오전' }, { value: 'pm', label: '오후' }], d.hour >= 12 ? 'pm' : 'am',
      (v) => { d.hour = (d.hour % 12) + (v === 'pm' ? 12 : 0); rr(); }, '오전 오후', { key: 'ampm', small: true }) : null;

    const days = h('div', { class: 'days', role: 'group', 'aria-label': '반복 요일' }, [1, 2, 3, 4, 5, 6, 0].map((x) => {
      const on = d.days.indexOf(x) >= 0;
      return h('button', { type: 'button', class: 'day' + (on ? ' on' : ''), 'aria-pressed': on ? 'true' : 'false', 'aria-label': store.DOW_FULL[x], disabled: !canDefine, 'data-k': 'day-' + x,
        onclick: () => { d.days = on ? d.days.filter((y) => y !== x) : d.days.concat([x]); rr(); } }, store.DOW[x]);
    }));
    const presets = h('div', { class: 'presets' },
      h('span', { class: 'presets-sum', 'data-tx': 'pre-sum' }, store.days(d.days) + (d.days.length ? ' 반복' : '')),
      [['평일', [1, 2, 3, 4, 5]], ['주말', [0, 6]], ['매일', [0, 1, 2, 3, 4, 5, 6]]].map((p) =>
        h('button', { type: 'button', class: 'btn-chip', disabled: !canDefine, 'data-k': 'pre-' + p[0], onclick: () => { d.days = p[1].slice(); rr(); } }, p[0])));

    const occs = store.nextOccs(d, 3);
    let equiv = null;
    if (d.tz !== 'Asia/Seoul' && occs[0]) {
      const z = store.zoned('Asia/Seoul', new Date(occs[0].at));
      equiv = note('내 시간대(서울)로는 ' + z.m + '월 ' + z.d + '일 ' + store.timeStr(z.h, z.mi) + '에 울려요.');
    }

    const basic = ig([
      h('label', { class: 'row row-input' }, h('span', { class: 'row-t' }, '이름'),
        h('input', { type: 'text', value: d.name, placeholder: '알람', maxlength: '40', disabled: !canDefine, 'data-k': 'name', oninput: (e) => { d.name = e.target.value; } })),
      h('label', { class: 'row row-input' }, h('span', { class: 'row-t' }, '시간대'),
        h('select', { disabled: !canDefine, 'data-k': 'tz', onchange: (e) => { d.tz = e.target.value; rr(); } },
          store.ZONES.map((z) => h('option', { value: z[0], selected: z[0] === d.tz }, z[1] + ' · ' + z[0]))))
    ]);

    const kindSeg = seg([{ value: 'personal', label: '개인' }, { value: 'group', label: '그룹', disabled: !s.loggedIn || !adminGroups.length }], d.kind, (v) => {
      d.kind = v;
      if (v === 'group') { d.groupId = adminGroups[0].id; d.participating = false; }
      else { d.groupId = null; d.participating = true; }
      rr();
    }, '알람 종류', { key: 'kind' });
    const kind = ig([
      d._new ? h('div', { class: 'row row-stack' }, kindSeg)
        : row({ title: d.kind === 'group' ? '그룹 · ' + (g ? g.name : '') : '개인', sub: '저장한 알람의 종류는 바꿀 수 없어요' }),
      d.kind === 'group' && d._new ? h('label', { class: 'row row-input' }, h('span', { class: 'row-t' }, '그룹'),
        h('select', { 'data-k': 'grp', onchange: (e) => { d.groupId = e.target.value; rr(); } }, adminGroups.map((x) => h('option', { value: x.id, selected: x.id === d.groupId }, x.name)))) : null
    ]);
    const kindNote = !s.loggedIn
      ? h('div', { class: 'inline-cta' }, note('그룹 알람은 로그인 후(만 16세 이상) 쓸 수 있어요.'), h('button', { type: 'button', class: 'btn btn-text', 'data-k': 'login-kind', onclick: () => App.requireLogin(() => App.render(false)) }, '로그인'))
      : d.kind === 'group' ? note(canDefine ? '그룹 일정은 멤버 모두에게 공유돼요. 참여·범위·수신 허용은 사람마다 따로 정해요.' : '일정은 Owner·Admin만 바꿀 수 있어요. 아래 내 설정만 바꿀 수 있어요.') : null;

    const mine = ig([
      h('div', { class: 'row row-stack' }, h('span', { class: 'row-t' }, '소리'),
        seg([{ value: 'both', label: '소리+진동' }, { value: 'sound', label: '소리' }, { value: 'vibrate', label: '진동' }], d.sound, (v) => { d.sound = v; rr(); }, '소리', { key: 'sound' })),
      h('div', { class: 'row row-stack' }, h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, '스누즈 간격'), h('span', { class: 'row-s' }, '한 회차에 최대 3회')),
        seg([5, 10, 15].map((m) => ({ value: m, label: m + '분' })), d.snoozeMin, (v) => { d.snoozeMin = v; rr(); }, '스누즈 간격', { key: 'snz' }))
    ]);

    let groupPart = null;
    if (d.kind === 'group') {
      const revoke = (field, scopeField, msg) => {
        d[field] = false; d[scopeField] = 'self';
        const saved = store.alarmById(d.id);
        if (saved) { saved[field] = false; saved[scopeField] = 'self'; store.save(); }
        App.toast(msg); rr();
      };
      groupPart = [
        sec('그룹에서 나의 설정'),
        ig([row({ title: '내 참여', sub: d.participating ? '이 기기에 예약돼요' : '켜면 이 기기에서 울려요', right: sw(d.participating, '내 참여', (v) => { d.participating = v; rr(); }, { key: 'part' }) })]),
        h('h3', { class: 'lbl sec sec-sub' }, '해제'),
        ig([
          row({ title: '다른 멤버의 해제 받기', sub: d.allowRemoteDismiss ? '허용함 · 그룹 전체로 해제한 멤버가 있으면 내 알람도 꺼져요' : '기본 꺼짐 · 다른 멤버가 내 알람을 끌 수 없어요',
            right: sw(d.allowRemoteDismiss, '다른 멤버의 해제 받기', (v) => v ? App.sheet('risk', { type: 'dismiss' }) : revoke('allowRemoteDismiss', 'dismissScope', '해제 수신을 껐어요 · 이 기기에서 바로 차단돼요'), { key: 'ard' }) }),
          h('div', { class: 'row row-stack' },
            h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, '내가 해제할 때 범위'),
              h('span', { class: 'row-s', 'data-tx': 'dsc-s' }, d.dismissScope === 'group' ? '그룹 전체 = 해제 받기를 허용한 참여 멤버만' : (d.allowRemoteDismiss ? '내 계정의 알람 기기에서만 꺼져요' : '그룹 전체는 “해제 받기”를 켠 뒤 고를 수 있어요'))),
            seg([{ value: 'self', label: '내 기기만' }, { value: 'group', label: '그룹 전체', disabled: !d.allowRemoteDismiss }], d.dismissScope, (v) => { d.dismissScope = v; rr(); }, '해제 범위', { key: 'dsc' }))
        ]),
        h('h3', { class: 'lbl sec sec-sub' }, '스누즈'),
        ig([
          row({ title: '다른 멤버의 스누즈 받기', sub: d.allowRemoteSnooze ? '허용함 · 울리는 중일 때만, 회차당 최대 2회' : '기본 꺼짐 · 해제 허용과 따로 정해요',
            right: sw(d.allowRemoteSnooze, '다른 멤버의 스누즈 받기', (v) => v ? App.sheet('risk', { type: 'snooze' }) : revoke('allowRemoteSnooze', 'snoozeScope', '스누즈 수신을 껐어요 · 이 기기에서 바로 차단돼요'), { key: 'ars' }) }),
          h('div', { class: 'row row-stack' },
            h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, '내가 스누즈할 때 범위'),
              h('span', { class: 'row-s', 'data-tx': 'ssc-s' }, d.snoozeScope === 'group' ? '지금 울리는 동의 멤버에게만 · 원격은 회차당 최대 2회 · 각자 직접 1회는 보호' : (d.allowRemoteSnooze ? '내 계정의 알람 기기에서만 미뤄져요' : '그룹 전체는 “스누즈 받기”를 켠 뒤 고를 수 있어요'))),
            seg([{ value: 'self', label: '내 기기만' }, { value: 'group', label: '그룹 전체', disabled: !d.allowRemoteSnooze }], d.snoozeScope, (v) => { d.snoozeScope = v; rr(); }, '스누즈 범위', { key: 'ssc' }))
        ]),
        note('끄면 이 기기에서 바로 차단돼요. 연결이 끊긴 다른 기기에는 연결되기 전까지 반영되지 않을 수 있어요. 울림 화면에서 범위를 몰래 바꾸지 않아요.')
      ];
    }

    const armed = d.enabled && (d.kind === 'personal' || d.participating);
    const preview = [
      sec('다음 울림'),
      ig([
        occs.map((o) => row({ title: store.when(o), value: store.timeStr(o.hour, o.minute), dkey: 'o' + o.m + '-' + o.d, tx: 'occ-' + o.m + '-' + o.d })),
        row({ title: '울릴 기기', value: armed ? devicesFor(d) : '없음', dkey: 'dev', tx: 'e-dev' })
      ], null, { 'data-list': 'occs' }),
      !armed ? note(d.kind === 'group' ? '내 참여를 켜야 이 기기에서 울려요.' : '꺼진 알람이에요. 저장해도 자동으로 켜지지 않아요.') : null,
      equiv
    ];

    return h('div', { class: 'edit' },
      topbar({ back: '취소', onBack: () => { if (!d._new && !s.hour12) Motion.share(d.id); ui.draft = null; App.back(); },
        center: d._new ? '새 알람' : '알람 편집', h1: true,
        right: h('button', { type: 'button', class: 'tb-btn tb-save', 'data-k': 'save', onclick: App.saveDraft }, '저장') }),
      h('div', { class: 'pad' },
        picker, ampm ? h('div', { class: 'ampm' }, ampm) : null,
        days, presets,
        sec('기본'), basic,
        sec('종류'), kind, kindNote,
        sec('나의 울림'), mine,
        groupPart ? h('div', { 'data-reveal': 'grp-part' }, groupPart) : null,
        preview,
        !d._new && d.kind === 'personal' ? h('div', { class: 'ig' }, h('button', { type: 'button', class: 'row row-btn', 'data-k': 'del', onclick: App.deleteDraft }, h('span', { class: 'row-main' }, h('span', { class: 'row-t danger' }, '알람 삭제')))) : null));
  }

  /* ---------- 울림 ---------- */
  function ring() {
    const r = ui.ring;
    if (!r) return today();
    const a = r.alarmId ? store.alarmById(r.alarmId) : null;
    const g = a && a.kind === 'group' ? store.group(a.groupId) : null;
    const lock = ui.lock;
    const n = new Date();
    const hh = a && a.occ.snoozeCount === 0 ? a.hour : n.getHours();
    const mm = a && a.occ.snoozeCount === 0 ? a.minute : n.getMinutes();
    const left = 600 - Math.floor((Date.now() - r.started) / 1000);
    const remain = a ? 3 - a.occ.snoozeCount : 0;
    const scopeTxt = (sc) => sc === 'group' ? '범위 · 그룹 전체(동의한 멤버)' : '범위 · 내 기기만';
    const kicker = r.test ? '시험 울림' : lock ? '알람' : g ? '그룹 알람 · ' + g.name : '개인 알람';
    const notes = [];
    if (!store.s.online) notes.push('오프라인 · 이 기기에는 바로 적용돼요. 그룹 전달은 연결되면 시도하고, 결과는 확인되지 않을 수 있어요.');
    if (a && a.remoteUnconfirmed && !lock) notes.push('원격 미확인 · 다른 멤버의 정지 명령이 이 기기에 도착했는지 확인되지 않았어요.');
    if (a && a.snoozeScope === 'group') notes.push('그룹 스누즈는 지금 울리는 동의 멤버에게만 적용돼요 · 원격은 회차당 최대 2회.');
    if (lock) notes.push('잠금을 해제하면 알람 이름과 그룹이 보여요.');

    return h('section', { class: 'ring' + (Motion.ringLit() ? ' lit' : ''), role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-t', 'aria-describedby': 'ring-name' },
      h('span', { class: 'ring-glow', 'aria-hidden': 'true' }, h('i')),
      h('div', { class: 'ring-top' },
        h('p', { class: 'lbl ring-k' }, h('span', { class: 'pulse', 'aria-hidden': 'true' }), kicker),
        h('h1', { class: 'tnum t-ring', id: 'ring-t', tabindex: '-1', 'data-focus-start': '' }, timeEl(hh, mm)),
        h('p', { class: 'ring-date' }, todayLine()),
        h('p', { class: 'ring-name', id: 'ring-name' }, r.test ? '실제로 들리는지 확인해 보세요' : lock ? '알람' : aname(a)),
        h('div', { class: 'ring-meta' },
          a ? h('span', { class: 'rm' }, h('span', { class: 'rdots', 'aria-hidden': 'true' }, [0, 1, 2].map((i) => h('i', { class: i < remain ? 'on' : '', 'data-spent': a.occ.snoozeCount > 0 && i === remain ? '1' : null }))), '스누즈 ' + remain + '회 남음') : null,
          h('span', { class: 'rm', id: 'ring-left' }, Math.floor(left / 60) + ':' + store.pad(Math.max(0, left) % 60) + ' 후 자동 종료'))),
      h('div', { class: 'ring-bot' },
        notes.length ? h('ul', { class: 'ring-notes' }, notes.map((t) => h('li', null, t))) : null,
        a ? h('button', { type: 'button', class: 'rbtn rbtn-snooze', disabled: remain <= 0, 'data-k': 'snooze', onclick: App.snooze },
          h('span', { class: 'rbtn-t' }, remain > 0 ? '스누즈 ' + a.snoozeMin + '분' : '스누즈를 모두 썼어요'),
          h('span', { class: 'rbtn-s' }, scopeTxt(a.snoozeScope))) : null,
        h('button', { type: 'button', class: 'rbtn rbtn-dismiss', 'data-k': 'dismiss', onclick: () => App.dismiss(a ? a.dismissScope : 'device') },
          h('span', { class: 'rbtn-t' }, '해제'),
          h('span', { class: 'rbtn-s' }, a ? scopeTxt(a.dismissScope) : '범위 · 이 기기만')),
        a && a.dismissScope !== 'device' ? h('button', { type: 'button', class: 'rbtn-esc', 'data-k': 'esc', onclick: () => App.dismiss('device') }, '이 기기만 해제') : null));
  }

  /* ---------- 함께 ---------- */
  function together() {
    const s = store.s;
    const f = ui.filter.together;
    const head = h('div', { class: 'hd' }, title('함께', s.loggedIn ? '그룹 ' + s.groups.length + '개' : '계정 없이 쓰는 중'));
    const segEl = seg([{ value: 'groups', label: '그룹 ' + s.groups.length }, { value: 'invites', label: '받은 초대 ' + s.invites.length }], f, (v) => { ui.filter.together = v; App.render(false); }, '보기', { key: 'f-tog' });
    let body;
    if (f === 'invites') {
      body = s.invites.length ? ig(s.invites.map((inv) => row({ lead: mono(inv.groupName), title: inv.groupName, sub: inv.inviter + ' 님의 초대 · ' + inv.expiresDays + '일 후 만료', onclick: () => App.go('invite', { id: inv.id }), key: 'inv-' + inv.id, dkey: inv.id })), null, { 'data-list': 'invites' })
        : note('받은 초대가 없어요.');
    } else if (!s.loggedIn) {
      body = h('div', null, ig([row({ title: '로그인하고 그룹 쓰기', sub: '만 16세 이상 · Google 계정', onclick: () => App.requireLogin(() => App.render(false)), key: 'tog-login' })]),
        note('계정이 없어도 이 기기의 알람은 그대로 쓸 수 있어요.'));
    } else {
      body = ig(s.groups.map(groupRow).concat([
        h('button', { type: 'button', class: 'row row-btn', 'data-k': 'new-group', 'data-key': 'new', onclick: () => App.sheet('newGroup') }, h('span', { class: 'mono mono-add', 'aria-hidden': 'true' }, icon('plus')), h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, '새 그룹 만들기')))
      ]), null, { 'data-list': 'groups' });
    }
    return h('div', { class: 'pad' }, head, segEl, body,
      note('그룹에 가입해도 알람은 켜지지 않아요. 알람마다 직접 참여를 켜요.'));
  }
  function groupRow(g) {
    const ga = store.s.alarms.filter((a) => a.groupId === g.id);
    const nx = ga.filter((a) => a.enabled).map((a) => ({ a, o: store.nextOcc(a) })).filter((x) => x.o).sort((x, y) => x.o.at - y.o.at)[0];
    return row({ lead: mono(g.name), title: g.name,
      sub: nx ? '다음 ' + store.timeStr(nx.o.hour, nx.o.minute) + ' · ' + aname(nx.a) : '예정된 알람 없음',
      value: '참여 ' + ga.filter((a) => a.participating).length + '/' + ga.length, tx: 'gpart-' + g.id,
      onclick: () => App.go('group', { id: g.id }), key: 'grp-' + g.id, dkey: g.id });
  }

  /* ---------- 그룹 상세 ---------- */
  function respText(r) {
    if (!r) return '기록 없음';
    if (r.kind === 'dismiss') return '해제 · ' + r.at;
    if (r.kind === 'snooze') return '스누즈 ' + r.n + '회 · ' + r.at;
    if (r.kind === 'applied') return '그룹 명령 적용 · ' + r.by;
    if (r.kind === 'ringing') return '울리는 중 · ' + r.at;
    return '기록 없음';
  }
  function responses(g) {
    const occ = store.s.groupOcc[g.id];
    const a = occ ? store.alarmById(occ.alarmId) : store.s.alarms.find((x) => x.groupId === g.id);
    const others = g.members.filter((m) => !m.me);
    const shown = others.filter((m) => m.share);
    const hidden = others.length - shown.length;
    const me = g.members.find((m) => m.me);
    const rows = shown.map((m) => row({ lead: mono(m.name), title: m.name, sub: ROLE[m.role], value: respText(occ && occ.responses[m.id]), dkey: m.id, tx: 'resp-' + g.id + '-' + m.id }));
    rows.unshift(row({ lead: mono(me ? me.name : '나'), title: (me ? me.name : '나') + ' (나)', sub: g.share ? '내 응답 공개 중' : '내 응답 비공개 · 나에게만 보여요', subTx: 'resp-s-' + g.id, value: g.share ? respText(occ && occ.responses.me) : '비공개', dkey: 'me', tx: 'resp-' + g.id + '-me' }));
    if (hidden > 0) rows.push(h('div', { class: 'row row-muted', 'data-key': 'hidden' }, h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, hidden + '명 현황 비공개'), h('span', { class: 'row-s' }, '응답 공개를 켠 멤버만 보여요'))));
    const up = occ && occ.updated ? new Date(occ.updated) : null;
    return h('section', { class: 'card occ', 'aria-labelledby': 'occ-l' },
      h('div', { class: 'occ-head' },
        h('div', null,
          h('p', { class: 'lbl', id: 'occ-l' }, '현재 회차' + (a ? ' · ' + aname(a) : '')),
          a ? timeEl(a.hour, a.minute, 't-mid', { odo: 'occ-t-' + g.id }) : h('p', { class: 'tnum t-mid muted' }, '--:--')),
        h('p', { class: 'occ-up', 'data-tx': 'occ-up-' + g.id }, up ? '업데이트 ' + store.timeStr(up.getHours(), up.getMinutes()) : '아직 회차 없음')),
      h('div', { class: 'occ-rows', 'data-list': 'occ-' + g.id }, rows));
  }
  function group() {
    const g = store.group(ui.params.id) || store.s.groups[0];
    if (!g) return together();
    const ga = store.s.alarms.filter((a) => a.groupId === g.id);
    const me = g.members.find((m) => m.me);
    return h('div', null,
      topbar({ back: '함께' }),
      h('div', { class: 'pad' },
        title(g.name, '멤버 ' + g.members.length + '명 · 내 역할 ' + ROLE[g.role]),
        responses(g),
        note('본인 행동과 “그룹 명령 적용”을 따로 표시해요. 수면 상태나 순위는 보여주지 않아요.'),
        sec('일정'),
        ga.length ? ig(ga.map((a) => h('div', { class: 'arow' + (a.participating ? '' : ' off'), 'data-key': a.id },
          h('button', { type: 'button', class: 'arow-main', 'data-k': 'gedit-' + a.id, onclick: () => App.openEdit(a.id) },
            h('span', { class: 'lbl' }, store.days(a.days)), timeEl(a.hour, a.minute, 't-row', { share: a.id }), h('span', { class: 'arow-name' }, aname(a)),
            a.sync === 'pending' ? h('span', { class: 'bdgs' }, badge('동기화 대기', true)) : null),
          h('div', { class: 'arow-sw' }, sw(a.participating, aname(a) + ' 내 참여', (v) => App.toggleAlarm(a, v), { key: 'gsw-' + a.id }), h('span', { class: 'sw-cap', 'aria-hidden': 'true' }, '참여')))), null, { 'data-list': 'galarms-' + g.id }) : note('아직 그룹 알람이 없어요.'),
        g.role !== 'member' ? h('button', { type: 'button', class: 'btn btn-outline btn-block', 'data-k': 'g-add', onclick: () => App.openEdit(null, { kind: 'group', groupId: g.id, participating: false }) }, '그룹 알람 추가') : null,
        sec('나'),
        ig([
          row({ title: '내 해제·스누즈를 그룹에 공개', sub: g.share ? '공개 중 · 끄면 과거 현황도 숨겨요' : '기본 꺼짐 · 나에게만 보여요',
            subTx: 'share-s-' + g.id,
            right: sw(g.share, '내 해제·스누즈를 그룹에 공개', (v) => {
              if (v) App.sheet('share', { gid: g.id });
              else { g.share = false; if (me) me.share = false; App.update(); App.toast('응답 공개를 껐어요 · 과거 현황도 그룹에서 숨겨요'); }
            }, { key: 'share' }) }),
          row({ title: '표시 이름', value: me ? me.name : '' })
        ]),
        ig([
          g.role !== 'member' ? row({ title: '초대 링크 보내기', sub: '7일 후 만료 · 링크만으로는 가입되지 않아요', onclick: () => App.sheet('inviteLink', { gid: g.id }), key: 'g-inv' }) : null,
          row({ title: '그룹 나가기', danger: true, onclick: () => App.sheet('leave', { gid: g.id }), chev: false, key: 'g-leave' })
        ])));
  }

  /* ---------- 초대 미리보기 / 가입 ---------- */
  function invite() {
    const inv = store.s.invites.find((x) => x.id === ui.params.id) || store.s.invites[0];
    if (!inv) return together();
    if (ui.inviteName === null) ui.inviteName = store.s.user ? store.s.user.name : '';
    const err = ui.params.err;
    return h('div', null,
      topbar({ back: '닫기', onBack: () => { ui.inviteName = null; App.back(); } }),
      h('div', { class: 'pad' },
        h('p', { class: 'lbl' }, '그룹 초대'),
        title(inv.groupName, inv.inviter + ' 님이 초대했어요'),
        h('div', { class: 'meta3 card' },
          h('div', null, h('p', { class: 'lbl' }, '멤버'), h('p', { class: 'tnum t-meta' }, String(inv.memberCount))),
          h('div', null, h('p', { class: 'lbl' }, '알람'), h('p', { class: 'tnum t-meta' }, String(inv.alarms.length))),
          h('div', null, h('p', { class: 'lbl' }, '만료'), h('p', { class: 'tnum t-meta' }, inv.expiresDays + '일'))),
        sec('가입하면 그룹에 보이는 것'),
        ig([
          row({ title: '표시 이름', sub: '아래에서 정해요' }),
          row({ title: '참여한 알람과 기기 적용 상태', sub: '알람마다 직접 켤 때만' }),
          row({ title: '해제·스누즈 응답', sub: '기본 비공개 · 그룹 설정에서 켤 때만' })
        ]),
        note('이메일, 개인 알람, 수면 상태는 공유되지 않아요.'),
        sec('표시 이름'),
        ig([h('label', { class: 'row row-input' }, h('span', { class: 'row-t' }, '이름'),
          h('input', { type: 'text', value: ui.inviteName, maxlength: '20', placeholder: '그룹에서 보일 이름', 'aria-invalid': err ? 'true' : null, 'aria-describedby': err ? 'name-err' : null, 'data-k': 'inv-name',
            oninput: (e) => { ui.inviteName = e.target.value; } }))]),
        err ? h('p', { class: 'err', id: 'name-err', role: 'alert', 'data-reveal': 'inv-err' }, '표시 이름을 입력해 주세요.') : null,
        sec('이 그룹의 알람'),
        ig(inv.alarms.map((a) => row({ kicker: store.days(a.days), title: a.name, value: store.timeStr(a.hour, a.minute) }))),
        note('가입하면 모든 알람이 꺼진 상태로 시작해요. 링크를 여는 것만으로는 가입되거나 울리지 않아요.'),
        h('div', { class: 'actions' },
          btn(store.s.loggedIn ? '가입하기' : '만 16세 이상 확인 후 가입', () => {
            if (!String(ui.inviteName || '').trim()) { ui.params = Object.assign({}, ui.params, { err: 1 }); App.render(false); const i = document.querySelector('[data-k="inv-name"]'); if (i) i.focus(); return; }
            App.requireLogin(() => { ui.joinSel = {}; App.go('join', { id: inv.id }, { replace: true }); });
          }, 'btn-primary', { 'data-k': 'join' }),
          btn('나중에', () => { ui.inviteName = null; App.back(); }, 'btn-text', { 'data-k': 'later' }))));
  }
  function join() {
    const inv = store.s.invites.find((x) => x.id === ui.params.id);
    if (!inv) return together();
    const n = Object.keys(ui.joinSel).filter((k) => ui.joinSel[k]).length;
    return h('div', null,
      h('div', { class: 'pad pad-top' },
        h('p', { class: 'lbl acc' }, inv.groupName + ' · 가입 완료 전'),
        title('어떤 알람에 참여할까요?', '모두 꺼져 있어요. 원하는 것만 켜세요. 나중에 그룹에서 바꿀 수 있어요.'),
        ig(inv.alarms.map((a) => h('div', { class: 'arow' + (ui.joinSel[a.id] ? '' : ' off'), 'data-key': a.id },
          h('div', { class: 'arow-main static' }, h('span', { class: 'lbl' }, store.days(a.days)), timeEl(a.hour, a.minute, 't-row'), h('span', { class: 'arow-name' }, a.name)),
          h('div', { class: 'arow-sw' }, sw(!!ui.joinSel[a.id], a.name + ' 참여', (v) => { ui.joinSel[a.id] = v; App.render(false); }, { key: 'j-' + a.id }))))),
        note('해제·스누즈 수신 허용과 응답 공개도 기본으로 꺼져 있어요.'),
        h('div', { class: 'actions' },
          btn(n ? n + '개 참여하고 완료' : '참여 없이 완료', () => finishJoin(inv), 'btn-primary', { 'data-k': 'join-done', 'data-tx': 'join-done' }))));
  }
  function finishJoin(inv) {
    const s = store.s;
    const name = String(ui.inviteName || (s.user && s.user.name) || '나').trim();
    s.groups.push({ id: inv.groupId, name: inv.groupName, role: 'member', share: false, members: [
      { id: 'me', name, me: true, role: 'member', share: false },
      { id: 'c-1', name: inv.inviter, role: 'owner', share: true },
      { id: 'c-2', name: '지호', role: 'member', share: false },
      { id: 'c-3', name: '예린', role: 'admin', share: true },
      { id: 'c-4', name: 'Sam', role: 'member', share: false }] });
    let n = 0;
    inv.alarms.forEach((x) => {
      const on = !!ui.joinSel[x.id]; if (on) n++;
      s.alarms.push(store.alarm({ name: x.name, hour: x.hour, minute: x.minute, days: x.days.slice(), kind: 'group', groupId: inv.groupId, participating: on, sync: s.online ? 'synced' : 'pending' }));
    });
    s.invites = s.invites.filter((x) => x.id !== inv.id);
    ui.joinSel = {}; ui.inviteName = null;
    store.save();
    ui.stack = [{ route: 'together', params: {} }];
    ui.route = 'group'; ui.params = { id: inv.groupId };
    ui.filter.together = 'groups';
    ui.nav = 'push';
    App.render(true);
    App.toast(inv.groupName + '에 가입했어요 · 참여 ' + n + '개');
  }

  /* ---------- 기록 ---------- */
  function histDesc(e) {
    const sc = { group: '그룹 전체(동의한 멤버)', device: '이 기기만', self: '내 기기만' };
    switch (e.kind) {
      case 'dismiss': return '해제 · ' + (sc[e.scope] || '내 기기만');
      case 'snooze': return '스누즈 ' + e.n + '회째 · ' + e.mins + '분' + (e.scope === 'group' ? ' · 그룹 전체' : '');
      case 'applied': return '그룹 명령 적용 · ' + e.by + ' 님의 ' + (e.action === 'dismiss' ? '해제' : '스누즈');
      case 'timeout': return '자동 종료 · 10분 동안 응답 없음';
      case 'unknown': return '결과 미확인 · ' + (e.device || '다른 기기') + ' 실행 보고 없음';
      case 'test': return e.ok ? '시험 울림 · 들림 확인' : '시험 울림 · 안 들림';
      default: return '';
    }
  }
  function history() {
    const f = ui.filter.history;
    const items = store.s.history.filter((e) => f === 'all' || (f === 'dismiss' ? e.kind === 'dismiss' : f === 'snooze' ? e.kind === 'snooze' : ['dismiss', 'snooze'].indexOf(e.kind) < 0))
      .slice().sort((a, b) => b.at - a.at);
    const groups = [];
    items.forEach((e) => { const k = store.dateKey(e.at); let g = groups.find((x) => x.k === k); if (!g) { g = { k, at: e.at, items: [] }; groups.push(g); } g.items.push(e); });
    const todayK = store.dateKey(Date.now()), yK = store.dateKey(Date.now() - 86400000);
    const dayHead = (g) => {
      const d = new Date(g.at);
      const main = g.k === todayK ? '오늘' : g.k === yK ? '어제' : (d.getMonth() + 1) + '월 ' + d.getDate() + '일';
      return h('h2', { class: 'dayh' }, main, h('span', { class: 'dayh-s' }, ' / ' + store.DOW_FULL[d.getDay()]));
    };
    return h('div', { class: 'pad' },
      h('div', { class: 'hd' }, title('기록', '이 기기와 계정의 울림 결과')),
      seg([{ value: 'all', label: '전체' }, { value: 'dismiss', label: '해제' }, { value: 'snooze', label: '스누즈' }, { value: 'other', label: '기타' }], f, (v) => { ui.filter.history = v; App.render(false); }, '기록 필터', { key: 'f-hist' }),
      /* 날짜 묶음(hist-days)과 묶음 안 행(hist-날짜)을 각각 목록으로 비교 → 새 기록 한 줄이 미끄러져 들어옴 */
      groups.length ? h('div', { class: 'hdays', 'data-list': 'hist-days' }, groups.map((g) => {
        const fr = g.items.map((e) => Motion.fresh('h', e.id));
        const all = fr.every(Boolean);
        return h('div', { class: 'hday', 'data-key': g.k, 'data-fresh': all ? '1' : null }, dayHead(g), ig(g.items.map((e, i) => {
        const a = e.alarmId ? store.alarmById(e.alarmId) : null;
        return h('div', { class: 'row hrow', 'data-key': e.id, 'data-fresh': fr[i] && !all ? '1' : null },
          h('span', { class: 'tnum h-time' }, store.clock(e.at)),
          h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, e.kind === 'test' ? '시험 울림' : a ? aname(a) : '삭제된 알람'), h('span', { class: 'row-s' + (e.kind === 'applied' ? ' em' : '') }, histDesc(e))),
          h('span', { class: 'src' }, e.source === 'account' ? '계정' : '이 기기'));
      }), null, { 'data-list': 'hist-' + g.k }));
      })) : note('기록이 없어요.'),
      note('다른 멤버의 명령으로 꺼진 것은 내 기상 응답으로 세지 않아요.'));
  }

  /* ---------- 준비 상태·기기 ---------- */
  function ready() {
    const s = store.s;
    const issues = store.issues();
    const cur = s.devices.find((d) => d.current);
    return h('div', null,
      topbar({ back: '뒤로' }),
      h('div', { class: 'pad' },
        h('p', { class: 'lbl' }, '이 기기 · ' + (cur ? cur.name : 'Android')),
        h('div', { 'data-tx': 'rd-title' }, title(issues.length ? '확인할 항목 ' + issues.length + '개' : '울릴 준비가 됐어요', '거부해도 알람은 편집할 수 있어요. 항목마다 이유와 제한을 알려드려요.')),
        ig(Object.keys(READY).map((k) => {
          const v = s.readiness[k];
          return h('div', { class: 'row' },
            h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, READY[k][0]), h('span', { class: 'row-s' }, READY[k][1])),
            v === 'ok' ? h('span', { class: 'row-v', 'data-tx': 'rd-' + k }, '허용됨')
              : h('span', { class: 'row-end', 'data-tx': 'rd-' + k }, h('span', { class: 'row-v warn' }, h('span', { class: 'dot', 'aria-hidden': 'true' }), READY_VAL[v]),
                h('button', { type: 'button', class: 'btn-chip', 'data-k': 'fix-' + k, 'aria-label': READY[k][0] + ' 해결', onclick: () => {
                  s.readiness[k] = 'ok'; App.update();
                  App.toast(k === 'notif' ? '알림을 허용했어요(시스템 대화상자 모사)' : '설정에서 돌아왔어요 · ' + READY[k][0] + ' 허용됨');
                } }, '해결')));
        })),
        sec('시험 울림'),
        ig([h('div', { class: 'row' },
          h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, '1분 시험 울림'), h('span', { class: 'row-s', id: 'test-left', 'data-tx': 'test-left' }, ui.testCountdown ? ui.testCountdown + '초 후 울려요' : '시안에서는 5초 뒤 울려요. 들렸는지 직접 확인해야 기록돼요.')),
          h('button', { type: 'button', class: 'btn-chip', disabled: !!ui.testCountdown, 'data-k': 'test', onclick: App.startTest }, '시작'))]),
        sec('알람 받을 기기'),
        s.loggedIn ? ig(s.devices.map((d) => h('div', { class: 'row' },
          h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, d.name + (d.current ? ' · 이 기기' : '')),
            h('span', { class: 'row-s' }, d.web ? d.os + ' · 조회·관리 전용' : d.os + ' · ' + (d.applied ? 'rev ' + d.rev + ' 적용됨' : 'rev ' + d.rev + ' · 최신 적용 대기') + ' · ' + d.seen)),
          d.web ? h('span', { class: 'row-v' }, '알람 기기 아님') : sw(d.receive, d.name + ' 알람 받기', (v) => { d.receive = v; App.update(); App.toast(v ? d.name + '에서 알람을 받아요' : d.name + '에서 알람을 받지 않아요'); }, { key: 'dev-' + d.id }))))
          : ig([row({ title: '이 휴대폰', sub: '로그인 전 · 이 기기에만 저장' })]),
        note('알람 받을 기기는 계정당 5대까지예요. 웹 브라우저는 알람을 울리지 않아요.')));
  }

  /* ---------- 설정 ---------- */
  function settings() {
    const s = store.s;
    return h('div', null,
      topbar({ back: '오늘' }),
      h('div', { class: 'pad' },
        title('설정'),
        ig([s.loggedIn
          ? row({ lead: mono(s.user.name), title: s.user.name, sub: s.user.email + ' · Google' })
          : row({ title: '로그인하고 그룹 쓰기', sub: '만 16세 이상 · Google 계정', onclick: () => App.requireLogin(() => App.render(false)), key: 'set-login' })]),
        sec('표시'),
        ig([
          h('div', { class: 'row row-stack' }, h('span', { class: 'row-t' }, '시간 형식'),
            seg([{ value: '24', label: '24시간' }, { value: '12', label: '12시간' }], s.hour12 ? '12' : '24', (v) => { s.hour12 = v === '12'; App.update(); }, '시간 형식', { key: 'hc' })),
          h('div', { class: 'row row-stack' }, h('span', { class: 'row-t' }, '화면 모드'),
            seg([{ value: 'light', label: '라이트' }, { value: 'dark', label: '다크' }], ui.theme, App.setTheme, '화면 모드', { key: 'theme-in' })),
          row({ title: '언어', value: '한국어' }),
          row({ title: '기본 시간대', value: '서울 · Asia/Seoul' })
        ]),
        sec('기기'),
        ig([row({ title: '준비 상태·기기', value: store.issues().length ? '확인 ' + store.issues().length : '준비됨', warn: store.issues().length > 0, onclick: () => App.go('ready'), key: 'set-ready' })]),
        sec('개인정보·데이터'),
        ig([
          row({ title: '내 정보 내보내기(JSON)', sub: '본인 알람·설정·기록만 · 다른 멤버 데이터 제외', onclick: exportJson, key: 'set-export' }),
          row({ title: '운영자·문의', value: '출시 전 입력' }),
          s.loggedIn ? row({ title: '로그아웃', sub: '이 기기의 계정 알람 예약을 바로 취소해요', onclick: logout, chev: false, key: 'set-logout' }) : null,
          s.loggedIn ? row({ title: '계정 삭제', danger: true, sub: '재인증 후 삭제 요청 · 진행 상태를 알려드려요', onclick: () => App.toast('시안: 재인증 → 삭제 요청 접수 → 진행 상태 표시'), chev: false, key: 'set-del' }) : null
        ])));
  }
  function exportJson() {
    const s = store.s;
    const data = { exportedAt: new Date().toISOString(), alarms: s.alarms.map((a) => ({ name: a.name, hour: a.hour, minute: a.minute, days: a.days, tz: a.tz, kind: a.kind,
      participating: a.participating, dismissScope: a.dismissScope, snoozeScope: a.snoozeScope, allowRemoteDismiss: a.allowRemoteDismiss, allowRemoteSnooze: a.allowRemoteSnooze })),
      history: s.history.map((e) => ({ at: new Date(e.at).toISOString(), kind: e.kind, scope: e.scope || null })) };
    try {
      const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }));
      const a = h('a', { href: url, download: 'letsalarm-my-data.json' });
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 2000);
      App.toast('내 데이터를 JSON으로 내보냈어요');
    } catch (e) { App.toast('내보내기를 할 수 없어요'); }
  }
  function logout() {
    const s = store.s;
    s.loggedIn = false; s.user = null;
    s.alarms = s.alarms.filter((a) => a.sync === 'local');
    s.groups = []; s.groupOcc = {};
    store.save();
    App.tab('today');
    App.toast('로그아웃했어요 · 계정 알람 예약을 이 기기에서 취소했어요');
  }

  /* ---------- 시트 ---------- */
  function sheet() {
    const sh = ui.sheet;
    const d = sh.data;
    const close = () => App.closeSheet();
    let t = '', body = [], actions = [];
    if (sh.name === 'age16') {
      t = '만 16세 이상인가요?';
      body = [h('p', null, '계정과 그룹 기능은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 받지 않아요.'), h('p', { class: 'muted' }, '아니어도 이 기기의 알람은 그대로 쓸 수 있어요.')];
      actions = [btn('네, 만 16세 이상이에요', () => App.sheet('google'), 'btn-primary', { 'data-k': 'age-yes' }),
        btn('아니요', () => { ui.pendingAfterLogin = null; App.closeSheet(); App.toast('계정 없이 이 기기에서 계속 쓸 수 있어요'); }, 'btn-text', { 'data-k': 'age-no' })];
    } else if (sh.name === 'google') {
      t = 'Google 계정 선택';
      body = [ig([row({ lead: mono('지'), title: '지윤', sub: 'ji•••@gmail.com', onclick: App.completeLogin, key: 'g-acct' })]),
        h('p', { class: 'muted small' }, '시안 모사입니다. 실제 앱은 Credential Manager와 Google 공식 로그인 버튼을 써요.')];
      actions = [btn('취소', () => { ui.pendingAfterLogin = null; close(); }, 'btn-text', { 'data-k': 'g-cancel' })];
    } else if (sh.name === 'risk') {
      const dm = d.type === 'dismiss';
      t = dm ? '다른 멤버가 내 알람을 해제하도록 허용할까요?' : '다른 멤버가 내 알람을 스누즈하도록 허용할까요?';
      body = [
        h('ul', { class: 'risk' },
          h('li', null, h('strong', null, '효과 '), dm ? '“그룹 전체”로 해제한 멤버가 있으면 이 알람의 현재 회차가 내 기기에서도 꺼져요.' : '“그룹 전체”로 스누즈한 멤버가 있으면 지금 울리는 내 알람도 미뤄져요.'),
          h('li', null, h('strong', null, '늦잠 위험 '), dm ? '내가 깨지 않았는데 알람이 꺼질 수 있어요.' : '원격 스누즈는 울리는 중일 때만, 회차당 최대 2회예요. 내가 직접 쓰는 1회는 항상 남겨 둬요.'),
          h('li', null, h('strong', null, '철회 '), '언제든 끌 수 있고, 끄면 이 기기에서 바로 차단돼요. 다시 켜도 지난 명령은 적용되지 않아요.')),
        h('button', { type: 'button', class: 'check' + (d.ack ? ' on' : ''), role: 'checkbox', 'aria-checked': d.ack ? 'true' : 'false', 'data-k': 'ack',
          onclick: () => { d.ack = !d.ack; App.render(false); } }, h('span', { class: 'check-box', 'aria-hidden': 'true' }, d.ack ? icon('check') : null), '위험을 이해했어요')
      ];
      actions = [btn('허용', () => {
        const dr = ui.draft; if (dr) { if (dm) dr.allowRemoteDismiss = true; else dr.allowRemoteSnooze = true; }
        App.closeSheet(); App.toast((dm ? '해제' : '스누즈') + ' 수신을 허용했어요 · 저장하면 적용돼요');
      }, 'btn-primary', { disabled: !d.ack, 'data-k': 'risk-ok' }), btn('취소', close, 'btn-text', { 'data-k': 'risk-cancel' })];
    } else if (sh.name === 'share') {
      const g = store.group(d.gid);
      t = '내 해제·스누즈를 그룹에 공개할까요?';
      body = [h('p', null, (g ? g.name : '이 그룹') + ' 멤버에게 내 해제·스누즈 시각과 “그룹 명령 적용” 여부가 보여요.'), h('p', { class: 'muted' }, '수면 상태나 순위는 보여주지 않아요. 끄면 과거 현황도 그룹에서 숨겨요. 행동 전파·수신 허용과는 별개예요.')];
      actions = [btn('공개하기', () => { if (g) { g.share = true; const me = g.members.find((m) => m.me); if (me) me.share = true; } store.save(); App.closeSheet(); App.toast('응답 공개를 켰어요'); }, 'btn-primary', { 'data-k': 'share-ok' }), btn('취소', close, 'btn-text', { 'data-k': 'share-cancel' })];
    } else if (sh.name === 'inviteLink') {
      const g = store.group(d.gid);
      t = (g ? g.name : '') + ' 초대 링크';
      body = [h('div', { class: 'linkbox' }, h('span', { class: 'tnum' }, 'letsalarm.app/i/7Q2K-9XWD'), h('span', { class: 'muted small' }, '7일 후 만료 · 시안용 가짜 링크')),
        h('p', { class: 'muted' }, '링크를 연 사람은 미리보기에서 그룹 정보와 공유 범위를 확인한 뒤 직접 가입해요. 가입해도 알람은 꺼진 상태로 시작해요.')];
      actions = [btn('링크 복사', () => {
        try { if (navigator.clipboard && window.isSecureContext) navigator.clipboard.writeText('https://letsalarm.app/i/7Q2K-9XWD').catch(() => {}); } catch (e) { /* noop */ }
        App.closeSheet(); App.toast('링크를 복사했어요');
      }, 'btn-primary', { 'data-k': 'link-copy' }), btn('닫기', close, 'btn-text', { 'data-k': 'link-close' })];
    } else if (sh.name === 'leave') {
      const g = store.group(d.gid);
      t = (g ? g.name : '그룹') + '에서 나갈까요?';
      body = [h('p', null, '이 기기의 그룹 알람 예약이 바로 취소돼요. 그룹 일정은 다른 멤버에게 그대로 남아요.')];
      actions = [btn('나가기', () => {
        const s = store.s;
        s.groups = s.groups.filter((x) => x.id !== d.gid);
        s.alarms = s.alarms.filter((a) => a.groupId !== d.gid);
        delete s.groupOcc[d.gid];
        store.save(); ui.sheet = null; App.tab('together'); App.toast('그룹에서 나갔어요');
      }, 'btn-danger', { 'data-k': 'leave-ok' }), btn('취소', close, 'btn-text', { 'data-k': 'leave-cancel' })];
    } else if (sh.name === 'heard') {
      t = '실제로 들렸나요?';
      body = [h('p', null, '예약이 성공해도 실제로 울렸는지는 기기만 알 수 있어요. 들렸는지 알려주세요.')];
      actions = [btn('들렸어요', () => App.recordTest(true), 'btn-primary', { 'data-k': 'heard-yes' }), btn('안 들렸어요', () => App.recordTest(false), 'btn-outline', { 'data-k': 'heard-no' })];
    } else if (sh.name === 'newGroup') {
      t = '새 그룹 만들기';
      body = [ig([h('label', { class: 'row row-input' }, h('span', { class: 'row-t' }, '이름'),
        h('input', { type: 'text', maxlength: '30', placeholder: '예: 우리 가족', value: d.name || '', 'data-k': 'ng-name', oninput: (e) => { d.name = e.target.value; } }))]),
        d.err ? h('p', { class: 'err', role: 'alert', 'data-reveal': 'ng-err' }, '그룹 이름을 입력해 주세요.') : null,
        h('p', { class: 'muted small' }, '만든 사람이 Owner가 돼요. 초대 링크는 그룹 화면에서 보낼 수 있어요.')];
      actions = [btn('만들기', () => {
        const nm = String(d.name || '').trim();
        if (!nm) { d.err = true; App.render(false); return; }
        const s = store.s; const id = 'g-' + store.uid();
        s.groups.push({ id, name: nm, role: 'owner', share: false, members: [{ id: 'me', name: s.user ? s.user.name : '나', me: true, role: 'owner', share: false }] });
        store.save(); ui.sheet = null; App.go('group', { id }); App.toast('그룹을 만들었어요');
      }, 'btn-primary', { 'data-k': 'ng-ok' }), btn('취소', close, 'btn-text', { 'data-k': 'ng-cancel' })];
    }
    return h('div', { class: 'sheet-layer', 'data-name': sh.name },
      h('div', { class: 'scrim', onclick: close, 'aria-hidden': 'true' }),
      h('div', { class: 'sheet', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'sheet-t', tabindex: '-1' },
        h('span', { class: 'handle', 'aria-hidden': 'true' }),
        h('h2', { class: 'sheet-t', id: 'sheet-t' }, t),
        h('div', { class: 'sheet-b' }, body),
        h('div', { class: 'sheet-a' }, actions)));
  }

  window.M = { phone, timeEl };
})();
