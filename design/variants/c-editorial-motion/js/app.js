/* 시안 C · Editorial social (모션 판) — 뷰어, Android 앱 화면, 울림 시뮬레이션.
   사용자 입력(알람·그룹 이름)은 LAUI.h가 만드는 텍스트 노드로만 렌더한다.
   모션: js/motion.js(엔진)·js/choreo.js(연출). 이 파일은 data-mk/data-sig/data-flip 표시와 전환 호출만 더한다. */
(function () {
  'use strict';

  const L = window.LA;
  const { h, icon, svgEl, em, sw, seg, chip, avatar } = window.LAUI;
  const S = () => L.s;
  const Mo = window.LAMotion, Ch = window.LAChoreo;
  const devRadius = () => (ui.shot ? '0px' : '48px');

  const ui = {
    view: 'app', theme: 'dark', shot: false,
    route: { name: 'today' }, stack: [],
    sheet: null, ring: null, toasts: [],
    proposals: true, lockRing: false, histFilter: 'all',
    draft: null, testAlarm: null,
    resetScroll: false, focusTitle: false, focusSheet: false,
    web: { page: 'schedules', groupId: 'g-family', drawer: null, age: false }
  };

  /* ---------- 공통 ---------- */
  const timers = [];
  function later(ms, fn) { const t = setTimeout(fn, ms); timers.push(t); return t; }
  function clearTimers() { timers.splice(0).forEach(clearTimeout); }

  let renderQueued = false;
  function queueRender() {
    if (renderQueued) return;
    renderQueued = true;
    Promise.resolve().then(() => { renderQueued = false; render(); });
  }
  function toast(text) {
    const id = L.uid();
    ui.toasts = ui.toasts.concat({ id, text, t0: Date.now() }).slice(-2);
    queueRender();
    later(3600, () => { ui.toasts = ui.toasts.filter((t) => t.id !== id); render(); });
  }

  function josa(word, a, b) {
    const c = word.charCodeAt(word.length - 1);
    if (c >= 0xAC00 && c <= 0xD7A3) return word + ((c - 0xAC00) % 28 ? a : b);
    return word + a + '(' + b + ')';
  }
  const nameOf = (a) => (a && a.name) || '알람';
  const scopeLabel = (v) => (v === 'group' ? '그룹 전체 · 동의한 멤버만' : v === 'device' ? '이 기기만' : '내 기기만');
  const ROLE = { owner: '소유자', admin: '관리자', member: '멤버' };
  const parseHM = (t) => { const p = String(t).split(':'); return (+p[0]) * 60 + (+p[1]); };

  /* ---------- 라우팅 ---------- */
  /* kind: push | pop | tab | up | down | share | share-back | invite | invite-back | none(뷰어 바로가기: 즉시) */
  function go(name, params, kind, info) {
    Ch.nav(kind || (name === 'edit' ? 'up' : 'push'), info, () => {
      ui.stack.push(ui.route);
      ui.route = Object.assign({ name }, params || {});
      ui.sheet = null; ui.resetScroll = true; ui.focusTitle = true;
    }, render);
  }
  function back() {
    const prev = ui.stack[ui.stack.length - 1] || { name: 'today' };
    const cur = ui.route;
    let kind = 'pop', info = {};
    if (cur.name === 'edit') kind = 'down';
    else if (cur.name === 'group' && prev.name === 'together' && L.group(cur.id)) { kind = 'share-back'; info = { gid: cur.id, color: L.group(cur.id).color }; }
    else if (cur.name === 'invite' && prev.name === 'together') {
      const inv = S().invites.find((x) => x.id === cur.id);
      if (inv) { kind = 'invite-back'; info = { id: cur.id, color: inv.group.color }; }
    }
    Ch.nav(kind, info, () => {
      ui.route = ui.stack.pop() || { name: 'today' };
      ui.sheet = null; ui.resetScroll = true; ui.focusTitle = true;
    }, render);
  }
  function tab(name) {
    const same = ui.route.name === name && !ui.stack.length;
    Ch.nav(same ? 'none' : 'tab', null, () => {
      ui.stack = []; ui.route = { name }; ui.sheet = null; ui.resetScroll = true; ui.focusTitle = true;
    }, render);
  }
  function openSheet(sheet) { ui.sheet = sheet; ui.focusSheet = true; ui.sheetOpener = document.activeElement && document.activeElement.getAttribute('data-k'); render(); }
  function closeSheet() {
    Ch.sheetOut(devRadius());
    ui.sheet = null; render();
    const k = ui.sheetOpener; ui.sheetOpener = null;
    if (k) { const el = document.querySelector('[data-k="' + CSS.escape(k) + '"]'); if (el) el.focus({ preventScroll: true }); }
  }

  /* ---------- 상단 · 상태바 · 탭 ---------- */
  function statusBar(onColor, bg) {
    const d = new Date();
    return h('div', { class: 'statusbar' + (onColor ? ' on-color' : ''), style: bg ? '--sb:' + bg : null, 'aria-hidden': 'true' },
      h('span', { class: 'sb-time' }, L.fmtT(d.getHours(), d.getMinutes())),
      h('span', { class: 'sb-icons' },
        S().online ? h('span', { class: 'sb-wifi' }) : icon('wifiOff', 'sb-off'),
        h('span', { class: 'sb-bat' }, h('span'))));
  }

  function tabBar() {
    const cur = { today: 'today', edit: 'today', together: 'together', group: 'together', invite: 'together', join: 'together', history: 'history' }[ui.route.name];
    const items = [['today', '오늘', 'sun'], ['together', '함께', 'people'], ['history', '기록', 'journal']];
    return h('nav', { class: 'tabbar', 'aria-label': '주 메뉴' },
      items.map(([k, label, ic]) => h('button', {
        class: 'tab' + (cur === k ? ' on' : ''), 'data-k': 'tab-' + k, 'aria-current': cur === k ? 'page' : null,
        onclick: () => tab(k)
      }, h('span', { class: 'tab-ic' }, icon(ic)), h('span', { class: 'tab-l' }, label))));
  }

  function topHeader(title, kicker, right) {
    return h('header', { class: 'top' },
      h('div', { class: 'top-txt' },
        kicker ? h('p', { class: 'kicker' }, kicker) : null,
        h('h1', { class: 'display', tabindex: '-1', 'data-title': '' }, title)),
      right ? h('div', { class: 'top-act' }, right) : null);
  }

  function accountBtn() {
    const s = S();
    if (!s.loggedIn) {
      return h('button', { class: 'icon-btn', 'data-k': 'acct', 'aria-label': '로그인 (만 16세 이상)', onclick: () => askAge({ type: 'account' }) }, icon('user'));
    }
    return h('button', { class: 'icon-btn av-btn', 'data-k': 'acct', 'aria-label': '계정과 기기: ' + s.me.name, onclick: () => openSheet({ type: 'account' }) },
      avatar({ ini: s.me.ini, hue: 18 }, { size: 'm' }));
  }

  function readyBtn() {
    const n = L.readyIssues().length;
    return h('button', {
      class: 'icon-btn' + (n ? ' warn' : ''), 'data-k': 'ready', onclick: () => openSheet({ type: 'ready' }),
      'aria-label': n ? '울림 준비 상태: 확인할 것 ' + n + '개' : '울림 준비 상태: 준비 완료'
    }, icon(n ? 'alert' : 'shield'), n ? h('span', { class: 'dot-badge', 'aria-hidden': 'true' }, String(n)) : null);
  }

  function offlineNote() {
    return h('div', { class: 'note note-off', role: 'note' }, icon('wifiOff'),
      h('p', null, h('strong', null, '오프라인'), ' · 이 기기에 예약된 알람은 그대로 울려요. 그룹 변경·전달은 연결되면 이어서 해요.'));
  }

  function dateKicker() {
    const z = L.zoned(S().tz);
    return z.m + '월 ' + z.d + '일 ' + L.DOW_FULL[z.dow];
  }

  /* ---------- 화면: 첫 시작 ---------- */
  function scrWelcome() {
    return {
      bg: L.BRAND, onColor: true,
      el: h('div', { class: 'scr welcome grain', style: '--c:' + L.BRAND },
        h('p', { class: 'wordmark' }, 'let’s ', h('i', null, 'alarm')),
        h('figure', { class: 'cover' },
          h('img', { src: L.TEX('morning-sea'), alt: '항구 위로 해가 뜨는 아침 바다 그림' }),
          h('figcaption', null, 'Joseph Vernet, 「바다의 아침」 · 퍼블릭 도메인')),
        h('h1', { class: 'wel-title', tabindex: '-1', 'data-title': '' }, '같은 아침을,', h('br'), h('span', { class: 'hl-sun' }, '각자의 방식'), '으로.'),
        h('p', { class: 'wel-lead' }, '알람은 이 기기에서 바로 울려요. 계정이 없어도, 인터넷이 끊겨도요.'),
        h('div', { class: 'wel-actions' },
          h('button', { class: 'btn btn-cream btn-l', 'data-k': 'wel-local', onclick: startLocal }, '바로 알람 만들기'),
          h('button', { class: 'btn btn-line-light btn-l', 'data-k': 'wel-account', onclick: () => askAge({ type: 'account' }) },
            '계정·그룹으로 시작', h('span', { class: 'btn-sub' }, '만 16세 이상')),
          h('button', { class: 'btn-text on-color', 'data-k': 'wel-invite', onclick: () => openInvite('inv-camp') }, '받은 초대 링크 열기 (시안)')))
    };
  }
  function startLocal() {
    S().onboarded = true;
    ui.stack = []; ui.route = { name: 'today' };
    openEdit(null);
  }

  /* ---------- 화면: 오늘 ---------- */
  function scrToday() {
    const s = S();
    const nx = L.nextOverall();
    const list = s.alarms.slice().sort((a, b) => (a.hour * 60 + a.minute) - (b.hour * 60 + b.minute));
    const armedN = s.alarms.filter((a) => L.armed(a)).length;
    return {
      tabs: true,
      fab: h('button', { class: 'fab', 'data-k': 'fab', onclick: () => openEdit(null) }, icon('plus'), h('span', null, '새 알람')),
      el: h('div', { class: 'scr' },
        topHeader('오늘', dateKicker(), [readyBtn(), accountBtn()]),
        s.online ? null : offlineNote(),
        hero(nx),
        h('div', { class: 'sec-head' },
          h('h2', { class: 'sec-title' }, '알람'),
          h('span', { class: 'sec-meta' }, list.length ? armedN + '개가 이 기기에서 울려요' : '')),
        list.length
          ? h('ul', { class: 'alist', role: 'list' }, list.map(rowLi))
          : h('div', { class: 'empty' },
            h('p', { class: 'empty-t' }, '아직 알람이 없어요.'),
            h('p', { class: 'empty-s' }, '로그인하지 않아도 이 기기에서 바로 울려요.')),
        s.loggedIn ? null : h('div', { class: 'note' }, icon('people'),
          h('div', null,
            h('p', null, '가족·친구와 같은 시간에 맞추려면 계정이 필요해요. 만 16세 이상만 쓸 수 있어요.'),
            h('button', { class: 'btn-text', 'data-k': 'today-login', onclick: () => askAge({ type: 'account' }) }, '계정으로 시작'))))
    };
  }

  function hero(nx) {
    if (!nx) {
      return h('section', { class: 'hero grain', style: '--c:' + L.BRAND, 'aria-label': '다음 울림' },
        h('p', { class: 'hero-kick' }, '다음 울림'),
        h('p', { class: 'hero-empty serif' }, '울릴 알람이 없어요.'),
        h('button', { class: 'btn btn-cream', 'data-k': 'hero-add', onclick: () => openEdit(null) }, '첫 알람 만들기'));
    }
    const a = nx.a, o = nx.o, g = a.kind === 'group' ? L.group(a.groupId) : null;
    const s = S();
    const devs = s.loggedIn ? s.devices.filter((d) => d.receive && !d.web).length : 1;
    const people = g ? g.members.filter((m) => m.id !== 'me').slice(0, 4) : [];
    return h('section', { class: 'hero grain', style: '--c:' + (g ? g.color : L.BRAND), 'aria-label': '다음 울림',
      'data-mk': 'hero', 'data-mu': 'hero', 'data-sig': a.id + '|' + L.fmtT(o.h, o.mi) + '|' + (o.snoozed ? 's' : '') },
      h('p', { class: 'hero-kick' }, o.snoozed ? '스누즈 중 · 다시 울림' : '다음 울림', ' · ', L.relDur(o.mins)),
      h('p', { class: 'hero-time it' }, L.fmtT(o.h, o.mi)),
      h('p', { class: 'hero-line' }, nameOf(a), h('span', { class: 'hero-when' }, ' — ' + L.dayWord(o, a.tz) + (a.tz !== s.tz ? ' (' + L.zoneName(a.tz) + ')' : ''))),
      h('div', { class: 'hero-foot' },
        h('span', { class: 'pill-on-color' }, g ? g.name : '개인 알람'),
        h('span', { class: 'pill-on-color' }, devs > 1 ? '이 기기 외 ' + (devs - 1) + '대' : '이 기기'),
        people.length ? h('span', { class: 'av-stack', 'aria-label': g.name + ' 멤버 ' + g.members.length + '명', role: 'img' },
          people.map((m) => avatar(m, { size: 's' }))) : null),
      o.snoozed ? h('button', { class: 'btn btn-cream hero-btn', 'data-k': 'hero-rering', onclick: () => startRing(a.id) }, '지금 다시 울리기 (시안)') : null);
  }

  function alarmBadges(a) {
    const s = S(), b = [];
    if (a.kind === 'group' && !a.participating) b.push(['참여 안 함', 'quiet']);
    else if (!a.enabled) b.push(['꺼짐', 'quiet']);
    if (a.occ.state === 'snoozed') { const o = L.nextOcc(a); b.push(['스누즈 중 · ' + L.fmtT(o.h, o.mi), 'snooze']); }
    if (a.sync === 'pending') b.push(['동기화 대기', 'sun']);
    if (a.remoteUnconfirmed) b.push(['원격 미확인', 'ring']);
    if (a.tz !== s.tz) b.push([L.zoneName(a.tz) + ' 시간', 'quiet']);
    return b;
  }

  /* 목록 항목: data-mk = 처음 보이는 알람이면 등장 연출, data-flip = 같은 화면에서 자리가 바뀌면 FLIP */
  const rowLi = (a) => h('li', { 'data-mk': 'ar-' + a.id, 'data-sig': '1', 'data-mu': 'row', 'data-flip': 'ar-' + a.id }, alarmRow(a));

  function alarmRow(a) {
    const g = a.kind === 'group' ? L.group(a.groupId) : null;
    const on = a.kind === 'group' ? a.enabled && a.participating : a.enabled;
    const badges = alarmBadges(a);
    const nm = nameOf(a);
    return h('div', { class: 'arow' + (on ? '' : ' is-off') },
      h('button', { class: 'arow-main', 'data-k': 'row-' + a.id, onclick: () => openEdit(a.id), 'aria-label': L.fmtT(a.hour, a.minute) + ' ' + nm + ' 편집' },
        h('span', { class: 'arow-time it' }, L.fmtT(a.hour, a.minute)),
        h('span', { class: 'arow-body' },
          h('span', { class: 'arow-name' }, nm),
          h('span', { class: 'arow-meta' },
            g ? h('span', { class: 'gdot', style: '--g:' + g.color }) : null,
            (g ? g.name : '개인') + ' · ' + L.daysLabel(a.days)),
          badges.length ? h('span', { class: 'badges', 'data-mk': 'bd-' + a.id, 'data-mu': 'badge' }, badges.map(([t, tone]) => h('span', { class: 'badge b-' + tone }, t))) : null)),
      sw({ k: 'sw-' + a.id, checked: on, label: a.kind === 'group' ? nm + ' — 내 참여' : nm + ' — 켜기', onchange: (v) => toggleAlarm(a, v) }));
  }

  function toggleAlarm(a, v) {
    if (a.kind === 'group') {
      a.participating = v;
      toast(v ? nameOf(a) + ' — 참여했어요. 이 기기에서 울려요.' : nameOf(a) + ' — 참여를 껐어요. 이 기기 예약을 바로 취소했어요.');
    } else {
      a.enabled = v;
      if (!v && a.occ.state === 'snoozed') a.occ = { state: 'idle', snoozeCount: 0, snoozeUntil: null };
      toast(v ? nameOf(a) + ' — 켰어요.' : nameOf(a) + ' — 껐어요.');
    }
    if (S().loggedIn && !S().online) a.sync = 'pending';
    render();
  }

  /* ---------- 화면: 알람 편집 ---------- */
  function openEdit(id, preset, kind) {
    const a = id ? L.alarmById(id) : null;
    if (a) ui.draft = JSON.parse(JSON.stringify(a));
    else {
      ui.draft = L.alarm(Object.assign({ tz: S().tz }, preset || {}));
      if (ui.draft.kind === 'group') ui.draft.participating = false;
    }
    ui.draft._new = !a;
    go('edit', null, kind || 'up');
  }

  function managedGroups() { return S().groups.filter((g) => g.role === 'owner' || g.role === 'admin'); }

  function scrEdit() {
    const d = ui.draft, s = S();
    if (!d) return scrToday();
    const g = d.kind === 'group' ? L.group(d.groupId) : null;
    const o = L.nextOcc(Object.assign({}, d, { occ: { state: 'idle' } }));
    const setD = (k, v) => { d[k] = v; render(); };
    const bump = (k, delta, max) => { d[k] = ((d[k] + delta) % max + max) % max; render(); };
    const timeInput = (k, max, label) => h('input', {
      class: 'tin it', type: 'number', inputmode: 'numeric', min: '0', max: String(max - 1), 'aria-label': label,
      'data-k': 'tin-' + k, value: k === 'minute' ? L.pad(d[k]) : String(d[k]),
      onchange: (e) => { let v = parseInt(e.target.value, 10); if (isNaN(v)) v = d[k]; d[k] = Math.max(0, Math.min(max - 1, v)); render(); }
    });
    const stepper = (k, delta, max, label, dir) => h('button', { class: 'step', 'data-k': 'st-' + k + dir, 'aria-label': label, onclick: () => bump(k, delta, max) }, icon(dir));

    let devLine = '이 기기';
    if (s.loggedIn) {
      const others = s.devices.filter((x) => x.receive && !x.web && !x.current).map((x) => x.name);
      if (others.length) devLine += ', ' + others.join(', ');
    }
    const otherTz = d.tz !== s.tz && o;
    let localEq = null;
    if (otherTz) {
      const z = L.zoned(s.tz, new Date(Date.now() + o.mins * 60000));
      localEq = '내 시간대(' + L.zoneName(s.tz) + ')로는 ' + L.dayWord(z, s.tz) + ' ' + L.fmtT(z.h, z.mi);
    }

    const body = h('div', { class: 'scr edit' },
      h('div', { class: 'edit-time', role: 'group', 'aria-label': '울릴 시각' },
        h('div', { class: 'tcol' }, stepper('hour', 1, 24, '시 올리기', 'up'), timeInput('hour', 24, '시 (0–23)'), stepper('hour', -1, 24, '시 내리기', 'down')),
        h('span', { class: 'tcolon it', 'aria-hidden': 'true' }, ':'),
        h('div', { class: 'tcol' }, stepper('minute', 5, 60, '분 5분 올리기', 'up'), timeInput('minute', 60, '분 (0–59)'), stepper('minute', -5, 60, '분 5분 내리기', 'down'))),
      h('p', { class: 'edit-sentence' }, L.daysLabel(d.days), ' ', em(L.fmtT(d.hour, d.minute)), '에 울려요.'),
      h('dl', { class: 'facts' },
        h('div', null, h('dt', null, '다음 울림'), h('dd', null, o ? L.dayWord(o, d.tz) + ' ' + L.fmtT(o.h, o.mi) + ' · ' + L.relDur(o.mins) : '—')),
        localEq ? h('div', null, h('dt', null, '내 시간'), h('dd', null, localEq)) : null,
        h('div', null, h('dt', null, '적용 기기'), h('dd', null, d.kind === 'group' && !d.participating ? '참여를 켜야 이 기기에서 울려요' : devLine))),

      field('반복', 'f-days', h('div', { class: 'days', role: 'group', 'aria-labelledby': 'f-days' },
        L.DOW.map((n, i) => h('button', {
          class: 'day' + (d.days.indexOf(i) >= 0 ? ' on' : ''), 'aria-pressed': d.days.indexOf(i) >= 0 ? 'true' : 'false',
          'aria-label': L.DOW_FULL[i], 'data-k': 'day-' + i,
          onclick: () => { d.days = d.days.indexOf(i) >= 0 ? d.days.filter((x) => x !== i) : d.days.concat(i); render(); }
        }, n))),
        h('div', { class: 'chips' }, [['매일', [0, 1, 2, 3, 4, 5, 6]], ['평일', [1, 2, 3, 4, 5]], ['주말', [0, 6]], ['한 번', []]].map(([t, v]) =>
          chip({ label: t, k: 'preset-' + t, pressed: d.days.slice().sort().join() === v.join(), onclick: () => setD('days', v.slice()) })))),

      field('이름', 'f-name', h('input', {
        class: 'tf', id: 'f-name-in', type: 'text', maxlength: '40', placeholder: '예: 출근 준비', 'aria-labelledby': 'f-name', 'data-k': 'name',
        value: d.name, oninput: (e) => { d.name = e.target.value; }
      })),

      field('시간대', 'f-tz', h('div', { class: 'select-wrap' }, h('select', {
        class: 'tf', 'aria-labelledby': 'f-tz', 'data-k': 'tz', onchange: (e) => setD('tz', e.target.value)
      }, L.ZONES.map(([v, n]) => h('option', { value: v, selected: v === d.tz }, n + ' · ' + v))), icon('down', 'sel-ic'))),

      field('종류', 'f-kind', seg({
        k: 'kind', labelledby: 'f-kind', value: d.kind,
        opts: [{ v: 'personal', label: '개인', disabled: !d._new && d.kind !== 'personal' }, { v: 'group', label: '그룹', disabled: !d._new && d.kind !== 'group' }],
        onchange: (v) => {
          if (v === 'group' && !s.loggedIn) { askAge({ type: 'draftGroup' }); return; }
          d.kind = v;
          if (v === 'group') { const mg = managedGroups()[0]; d.groupId = d.groupId || (mg ? mg.id : null); d.participating = false; }
          else { d.groupId = null; d.dismissScope = 'self'; d.snoozeScope = 'self'; d.allowRemoteDismiss = false; d.allowRemoteSnooze = false; }
          render();
        }
      }), !d._new ? h('p', { class: 'hint' }, '저장된 알람의 개인/그룹 종류는 바꿀 수 없어요.') : null),

      d.kind === 'group' && d._new ? field('그룹', 'f-group', h('div', { class: 'chips', role: 'radiogroup', 'aria-labelledby': 'f-group' },
        s.groups.map((x) => {
          const can = x.role === 'owner' || x.role === 'admin';
          return chip({ label: x.name + (can ? '' : ' · 관리자만'), k: 'grp-' + x.id, role: 'radio', checked: d.groupId === x.id, disabled: !can,
            onclick: () => setD('groupId', x.id) });
        })), h('p', { class: 'hint' }, '그룹 알람은 그룹의 소유자·관리자만 만들 수 있어요.')) : null,

      field('소리', 'f-sound', seg({ k: 'sound', labelledby: 'f-sound', value: d.sound,
        opts: [{ v: 'both', label: '소리+진동' }, { v: 'sound', label: '소리' }, { v: 'vibrate', label: '진동' }], onchange: (v) => setD('sound', v) }),
      h('p', { class: 'hint' }, '소리·진동·스누즈 길이는 기기별 내 설정이에요. 다른 멤버에게 적용되지 않아요.')),

      field('스누즈', 'f-snooze', seg({ k: 'snz', labelledby: 'f-snooze', value: d.snoozeMin,
        opts: [5, 10, 15].map((m) => ({ v: m, label: m + '분' })), onchange: (v) => setD('snoozeMin', v) }),
      h('p', { class: 'hint' }, '한 회차에 최대 ' + L.SNOOZE_TOTAL + '번까지 미룰 수 있어요.')),

      d.kind === 'group' ? groupFields(d, g) : h('div', { class: 'note' }, icon('phone'), h('p', null, '개인 알람의 해제·스누즈는 ', h('strong', null, '내 기기에만'), ' 적용돼요. 그룹에는 보이지 않아요.')),

      !d._new && d.kind === 'personal' ? h('button', { class: 'btn-text danger', 'data-k': 'del', onclick: () => delAlarm(d.id) }, icon('trash'), '이 알람 삭제') : null,
      h('div', { class: 'edit-save' }, h('button', { class: 'btn btn-ink btn-l', 'data-k': 'save2', onclick: saveDraft }, '저장'))
    );

    return {
      bar: h('div', { class: 'subbar' },
        h('button', { class: 'icon-btn', 'data-k': 'edit-close', 'aria-label': '저장하지 않고 닫기', onclick: back }, icon('close')),
        h('h1', { class: 'subbar-t', tabindex: '-1', 'data-title': '' }, d._new ? '새 알람' : '알람 편집'),
        h('button', { class: 'btn btn-ink btn-s', 'data-k': 'save', onclick: saveDraft }, '저장')),
      el: body
    };
  }

  function field(label, id, control, extra) {
    return h('section', { class: 'field' }, h('h2', { class: 'field-l', id }, label), control, extra || null);
  }

  function groupFields(d, g) {
    const s = S();
    return h('div', { class: 'gfields' },
      h('div', { class: 'gf-head' },
        g ? h('span', { class: 'gdot', style: '--g:' + g.color }) : null,
        h('p', null, h('strong', null, g ? g.name : '그룹을 골라 주세요'), ' — 정의는 그룹이 함께 쓰고, 아래 설정은 ', em('나에게만'), ' 적용돼요.')),
      h('div', { class: 'row-sw' },
        h('div', { class: 'row-sw-t' }, h('p', { class: 'row-sw-l', id: 'lb-part' }, '이 알람에 참여'),
          h('p', { class: 'row-sw-d', id: 'ds-part' }, '그룹에 가입만 해서는 울리지 않아요. 켜야 이 기기에서 울려요.')),
        sw({ k: 'part', checked: d.participating, labelledby: 'lb-part', describedby: 'ds-part', onchange: (v) => { d.participating = v; render(); } })),

      field('해제 범위', 'f-dscope', seg({
        k: 'dscope', labelledby: 'f-dscope', value: d.dismissScope, cls: 'seg-2l',
        opts: [{ v: 'self', label: '내 기기만', sub: '기본' }, { v: 'group', label: '그룹 전체', sub: '동의한 멤버만', disabled: !d.allowRemoteDismiss }],
        onchange: (v) => { d.dismissScope = v; render(); }
      }), h('p', { class: 'hint' }, d.allowRemoteDismiss
        ? '그룹 전체 = 내 해제를, 해제 수신을 허용한 참여 멤버에게만 보내요. 모두에게 즉시 닿는다는 보장은 없어요.'
        : '그룹 전체는 아래 “해제 수신 허용”을 켠 사람만 고를 수 있어요.')),

      field('스누즈 범위', 'f-sscope', seg({
        k: 'sscope', labelledby: 'f-sscope', value: d.snoozeScope, cls: 'seg-2l',
        opts: [{ v: 'self', label: '내 기기만', sub: '기본' }, { v: 'group', label: '그룹 전체', sub: '동의한 멤버만', disabled: !d.allowRemoteSnooze }],
        onchange: (v) => { d.snoozeScope = v; render(); }
      }), h('p', { class: 'hint' }, '원격 스누즈는 지금 울리는 멤버에게만, 한 회차에 1인 최대 ' + L.REMOTE_SNOOZE_MAX + '회 적용돼요. 이미 스누즈 중인 멤버에겐 이어지지 않고, 같은 사람에게는 60초에 한 번만 보낼 수 있어요.')),

      h('h2', { class: 'field-l sep' }, '다른 멤버가 내 알람을…'),
      consentRow(d, 'dismiss'),
      consentRow(d, 'snooze'),
      h('p', { class: 'hint' }, '해제 허용과 스누즈 허용은 따로예요. 끄면 이 기기에서 바로 막히고, 다시 켜도 지난 요청은 적용되지 않아요.'),
      s.online ? null : h('div', { class: 'note note-off' }, icon('wifiOff'), h('p', null, '오프라인이라 저장하면 ', h('strong', null, '초안'), '으로 보관해요. 서버가 확정하기 전에는 “공유 완료”로 표시하지 않아요.')));
  }

  function consentRow(d, which) {
    const key = which === 'dismiss' ? 'allowRemoteDismiss' : 'allowRemoteSnooze';
    const scopeKey = which === 'dismiss' ? 'dismissScope' : 'snoozeScope';
    const t = which === 'dismiss' ? '해제하도록 허용' : '스누즈하도록 허용';
    return h('div', { class: 'row-sw' },
      h('div', { class: 'row-sw-t' },
        h('p', { class: 'row-sw-l', id: 'lb-' + key }, t),
        h('p', { class: 'row-sw-d', id: 'ds-' + key }, d[key] ? '켜짐 · 그룹 전체 범위의 ' + (which === 'dismiss' ? '해제' : '스누즈') + '가 나에게도 적용돼요.' : '꺼짐(기본) · 누구도 내 알람을 대신 ' + (which === 'dismiss' ? '끌' : '미룰') + ' 수 없어요.')),
      sw({ k: 'cs-' + which, checked: d[key], labelledby: 'lb-' + key, describedby: 'ds-' + key,
        onchange: (v) => {
          if (v) { openSheet({ type: 'risk', which, ack: false }); return; }
          d[key] = false; d[scopeKey] = 'self'; render();
          toast((which === 'dismiss' ? '해제' : '스누즈') + ' 수신 허용을 껐어요. 범위도 “내 기기만”으로 돌렸어요.');
        } }));
  }

  function saveDraft() {
    const d = ui.draft, s = S();
    if (d.kind === 'group' && !d.groupId) { toast('그룹을 먼저 골라 주세요.'); return; }
    d.name = (d.name || '').trim().slice(0, 40);
    const isNew = d._new; delete d._new;
    if (d.kind === 'personal') { d.sync = s.loggedIn ? (s.online ? 'synced' : 'pending') : 'local'; }
    else d.sync = s.online ? 'synced' : 'pending';
    if (isNew) s.alarms.push(d);
    else { const i = s.alarms.findIndex((x) => x.id === d.id); if (i >= 0) { d.occ = s.alarms[i].occ; s.alarms[i] = d; } }
    ui.draft = null;
    const o = L.nextOcc(d);
    if (d.kind === 'group' && !s.online) toast('초안으로 보관했어요. 연결되면 그룹에 올려요.');
    else if (!L.armed(d)) toast(nameOf(d) + ' — 저장했어요. ' + (d.kind === 'group' ? '참여가 꺼져 있어 이 기기에선 울리지 않아요.' : '꺼져 있어요.'));
    else toast('저장했어요 · ' + (o ? L.dayWord(o, d.tz) + ' ' + L.fmtT(o.h, o.mi) + '에 울려요' : ''));
    back();
  }

  function delAlarm(id) {
    S().alarms = S().alarms.filter((a) => a.id !== id);
    ui.draft = null; toast('알람을 삭제했어요. 이 기기 예약도 취소했어요.'); back();
  }

  /* ---------- 화면: 함께 ---------- */
  function scrTogether() {
    const s = S();
    if (!s.loggedIn) {
      return {
        tabs: true,
        el: h('div', { class: 'scr' },
          topHeader('함께', '그룹', [accountBtn()]),
          h('section', { class: 'explain' },
            h('p', { class: 'explain-lead' }, '가까운 사람들과 ', em('같은 시간'), '을 맞춰요. 깨는 방식은 각자 정해요.'),
            explainList(),
            h('button', { class: 'btn btn-ink btn-l', 'data-k': 'tg-login', onclick: () => askAge({ type: 'account' }) }, '계정으로 시작 (만 16세 이상)'),
            h('button', { class: 'btn-text', 'data-k': 'tg-invite', onclick: () => openInvite('inv-camp') }, '받은 초대 링크 열기 (시안)')))
      };
    }
    return {
      tabs: true,
      el: h('div', { class: 'scr' },
        topHeader('함께', '그룹 ' + s.groups.length, [
          h('button', { class: 'icon-btn', 'data-k': 'tg-new', 'aria-label': '그룹 만들기', onclick: () => openSheet({ type: 'createGroup', name: '', color: 'cobalt' }) }, icon('plus')),
          accountBtn()]),
        s.online ? null : offlineNote(),
        s.invites.map(inviteCard),
        h('ul', { class: 'gcards', role: 'list' }, s.groups.map((g) => h('li', { 'data-flip': 'gc-' + g.id }, groupCard(g)))),
        h('div', { class: 'add-circle', 'data-flip': 'add-circle' },
          h('button', { class: 'circle-btn', 'data-k': 'tg-new2', 'aria-labelledby': 'add-g-l', onclick: () => openSheet({ type: 'createGroup', name: '', color: 'cobalt' }) }, icon('plus')),
          h('p', { class: 'add-l', id: 'add-g-l' }, '그룹 만들기'),
          h('p', { class: 'add-s' }, '초대받았다면 받은 링크를 열어 주세요.')))
    };
  }

  function explainList() {
    return h('dl', { class: 'xlist' },
      h('div', null, h('dt', null, '가입만으로는 울리지 않아요'), h('dd', null, '그룹의 알람은 모두 꺼진 채로 시작해요. 원하는 알람만 직접 켜요.')),
      h('div', null, h('dt', null, '응답 공개는 기본 꺼짐'), h('dd', null, '내 해제·스누즈를 그룹에 보여줄지는 그룹마다 내가 정해요. 공개하지 않으면 다른 멤버에겐 “비공개”로만 보여요.')),
      h('div', null, h('dt', null, '누구도 몰래 끌 수 없어요'), h('dd', null, '다른 멤버의 원격 해제·스누즈는 알람마다 내가 허용했을 때만 적용돼요.')));
  }

  function inviteCard(inv) {
    return h('article', { class: 'req-card', 'data-inv': inv.id, 'data-flip': 'inv-' + inv.id },
      h('div', { class: 'req-chips' },
        chip({ label: '미리 보기', k: 'inv-open-' + inv.id, cls: 'chip-solid', onclick: () => openInvite(inv.id, 'invite') }),
        chip({ label: '나중에', k: 'inv-later-' + inv.id, cls: 'chip-ghost', onclick: () => {
          Ch.cardOut(document.querySelector('#frame [data-inv="' + CSS.escape(inv.id) + '"]'));
          S().invites = S().invites.filter((x) => x.id !== inv.id); toast('초대를 숨겼어요. 링크는 ' + inv.expiresDays + '일 동안 유효해요.'); render();
        } })),
      h('div', { class: 'req-body' },
        h('div', null,
          h('p', { class: 'req-who serif' }, inv.inviter),
          h('p', { class: 'req-what serif' }, h('span', { class: 'it-k' }, inv.group.name), '에 초대했어요')),
        h('span', { class: 'req-thumb', style: '--c:' + inv.group.color }, inv.group.tex ? h('img', { src: inv.group.tex, alt: '' }) : null)));
  }

  function latestPublic(g) {
    const occ = S().groupOcc[g.id];
    if (!occ) return null;
    const list = g.members.filter((m) => visibleResp(g, m) && ['dismiss', 'snooze', 'applied'].indexOf((occ.responses[m.id] || {}).kind) >= 0)
      .map((m) => ({ m, r: occ.responses[m.id] }))
      .sort((x, y) => parseHM(y.r.at) - parseHM(x.r.at));
    return list[0] || null;
  }

  /* 응답을 보여도 되는 멤버인가: 본인은 내 공개 설정, 타인은 그 사람의 공개 설정 */
  function visibleResp(g, m) { return m.id === 'me' ? g.shareResponse : m.share; }

  function respWords(r) {
    if (!r) r = { kind: 'none' };
    if (r.kind === 'dismiss') return [em(r.at), ' ', h('span', { class: 't-dismiss' }, '해제했어요')];
    if (r.kind === 'snooze') return [em(r.at), ' ', h('span', { class: 't-snooze' }, '미뤘어요')];
    if (r.kind === 'applied') return [em(r.at), ' ', h('span', { class: 't-applied' }, '그룹 명령 적용')];
    if (r.kind === 'ringing') return [h('span', { class: 't-ring' }, '울리는 중')];
    return [h('span', { class: 't-quiet' }, '아직 응답 없음')];
  }

  function groupCard(g) {
    const s = S();
    const next = s.alarms.filter((a) => a.groupId === g.id && L.armed(a)).map((a) => ({ a, o: L.nextOcc(a) })).filter((x) => x.o).sort((x, y) => x.o.mins - y.o.mins)[0];
    const anyAlarm = s.alarms.filter((a) => a.groupId === g.id)[0];
    const lp = latestPublic(g);
    return h('button', { class: 'gcard', style: '--c:' + g.color, 'data-k': 'gc-' + g.id, onclick: () => go('group', { id: g.id }, 'share', { gid: g.id, color: g.color }),
      'aria-label': g.name + ' 그룹 열기' },
      g.tex ? h('img', { class: 'gcard-img', src: g.tex, alt: '' }) : h('span', { class: 'gcard-img gen grain' }),
      h('span', { class: 'gcard-scrim' }),
      h('span', { class: 'gcard-top' },
        h('span', { class: 'chip-p chip-light' }, ROLE[g.role]),
        h('span', { class: 'av-stack' }, g.members.filter((m) => m.id !== 'me').slice(0, 4).map((m) => avatar(m, { size: 's' })))),
      h('span', { class: 'gcard-bot' },
        h('span', { class: 'gcard-kick' }, next ? '다음 함께 울림 · ' + L.dayWord(next.o, next.a.tz) : anyAlarm ? '참여 중인 알람 없음' : '아직 알람 없음'),
        h('span', { class: 'gcard-name serif' }, g.name),
        next ? h('span', { class: 'gcard-line serif' }, em(L.fmtT(next.o.h, next.o.mi), 'sun'), ' ' + nameOf(next.a)) : null,
        h('span', { class: 'gcard-resp', 'data-mk': 'gr-' + g.id, 'data-mu': 'line' }, lp ? [lp.m.id === 'me' ? '나' : lp.m.name, ' · ', respWords(lp.r)] : '응답은 공개한 멤버 것만 보여요')));
  }

  /* ---------- 화면: 그룹 상세 ---------- */
  function scrGroup(r) {
    const s = S(), g = L.group(r.id);
    if (!g) return scrTogether();
    const occ = s.groupOcc[g.id];
    const occAlarm = occ ? L.alarmById(occ.alarmId) : null;
    const galarms = s.alarms.filter((a) => a.groupId === g.id);
    const canEdit = g.role === 'owner' || g.role === 'admin';
    const hiddenN = g.members.filter((m) => !visibleResp(g, m)).length;
    return {
      bg: g.color, onColor: true,
      el: h('div', { class: 'scr gd' },
        h('section', { class: 'gd-head grain', style: '--c:' + g.color },
          h('div', { class: 'gd-bar' },
            h('button', { class: 'icon-btn on-color', 'data-k': 'gd-back', 'aria-label': '뒤로', onclick: back }, icon('back')),
            h('button', { class: 'btn btn-glass btn-s', 'data-k': 'gd-invite', onclick: () => openSheet({ type: 'inviteShare', gid: g.id }) }, icon('link'), '초대')),
          h('h1', { class: 'gd-title serif', tabindex: '-1', 'data-title': '' }, g.name),
          h('p', { class: 'gd-meta' }, '멤버 ' + g.members.length + '명 · 내 역할 ' + ROLE[g.role]),
          occ && occAlarm ? track(g, occ, occAlarm) : h('p', { class: 'gd-none' }, '아직 이 그룹에 진행된 회차가 없어요.'),
          occ && occAlarm ? h('p', { class: 'gd-legend' },
            h('span', { class: 'lg lg-dismiss' }, '해제'), h('span', { class: 'lg lg-snooze' }, '스누즈'),
            h('span', { class: 'lg lg-applied' }, '그룹 명령'), h('span', { class: 'lg lg-ring' }, '울리는 중'),
            hiddenN ? h('span', { class: 'lg-note' }, '비공개 ' + hiddenN + '명은 트랙에 없어요') : null) : null),

        h('div', { class: 'gd-body' },
          h('div', { class: 'sec-head' }, h('h2', { class: 'sec-title' }, '지금 이 회차'), h('span', { class: 'sec-meta' }, occ ? '업데이트 ' + occ.updated : '')),
          h('p', { class: 'sec-sub' }, '응답을 공개한 멤버만 보여요. 해제는 “응답”이지 기상 확인이 아니에요.'),
          h('ul', { class: 'mcards', role: 'list' }, g.members.map((m) => h('li', { 'data-flip': 'mc-' + g.id + '-' + m.id }, memberCard(g, m, occ)))),

          h('div', { class: 'sec-head' }, h('h2', { class: 'sec-title' }, '이 그룹의 알람')),
          h('ul', { class: 'alist', role: 'list' }, galarms.map(rowLi)),
          galarms.length ? null : h('p', { class: 'sec-sub' }, '아직 알람이 없어요.'),
          canEdit ? h('button', { class: 'btn btn-line btn-l', 'data-k': 'gd-add', onclick: () => openEdit(null, { kind: 'group', groupId: g.id }) }, icon('plus'), '그룹 알람 만들기')
            : h('p', { class: 'hint' }, '일정은 소유자·관리자가 정해요. 나는 참여 여부와 내 설정만 바꿔요.'),

          h('div', { class: 'sec-head' }, h('h2', { class: 'sec-title' }, '나의 공개')),
          h('div', { class: 'row-sw card' },
            h('div', { class: 'row-sw-t' },
              h('p', { class: 'row-sw-l', id: 'lb-share' }, '내 해제·스누즈를 그룹에 공개'),
              h('p', { class: 'row-sw-d', id: 'ds-share' }, g.shareResponse ? '켜짐 · 내 응답 시각이 이 그룹에 보여요.' : '꺼짐(기본) · 다른 멤버에겐 “비공개”로만 보여요. 내 기록에는 남아요.')),
            sw({ k: 'share', checked: g.shareResponse, labelledby: 'lb-share', describedby: 'ds-share',
              onchange: (v) => {
                if (v) { openSheet({ type: 'share', gid: g.id }); return; }
                g.shareResponse = false; toast('공개를 껐어요. 지난 응답도 그룹에서 숨겨요.'); render();
              } })),
          h('div', { class: 'gd-foot' },
            h('button', { class: 'btn btn-line btn-l', 'data-k': 'gd-invite2', onclick: () => openSheet({ type: 'inviteShare', gid: g.id }) }, icon('link'), '사람 초대하기'),
            h('button', { class: 'btn-text danger', 'data-k': 'gd-leave', onclick: () => openSheet({ type: 'leave', gid: g.id }) }, '그룹 나가기'))))
    };
  }

  /* Runbuds의 트랙 시각화를 응용: 한 바퀴 = 회차 시작부터 60분. 순위·메달 없음. */
  function track(g, occ, a) {
    const W = 364, H = 232, x0 = 22, y0 = 22, w = W - 44, hh = H - 44, rr = hh / 2, ls = w - 2 * rr;
    const P = 2 * ls + 2 * Math.PI * rr;
    const svg = svgEl('svg', { viewBox: '0 0 ' + W + ' ' + H, class: 'track-svg', 'aria-hidden': 'true' });
    for (let i = 0; i < 6; i++) {
      const k = i * 9;
      svg.appendChild(svgEl('rect', { x: x0 - 10 + k, y: y0 - 10 + k, width: w + 20 - 2 * k, height: hh + 20 - 2 * k, rx: (hh + 20 - 2 * k) / 2, fill: 'none', stroke: 'rgba(255,255,255,' + (i === 2 ? 0.55 : 0.22) + ')', 'stroke-width': i === 2 ? 1.6 : 1 }));
    }
    svg.appendChild(svgEl('line', { x1: x0 + w / 2, y1: y0 + hh - 22, x2: x0 + w / 2, y2: y0 + hh + 22, stroke: 'rgba(255,255,255,.75)', 'stroke-width': 2 }));
    function pos(t) {
      let d = t * P;
      const cx = x0 + w / 2, by = y0 + hh;
      if (d <= ls / 2) return [cx - d, by];
      d -= ls / 2;
      if (d <= Math.PI * rr) { const ang = Math.PI / 2 + d / rr; return [x0 + rr + rr * Math.cos(ang), y0 + rr + rr * Math.sin(ang)]; }
      d -= Math.PI * rr;
      if (d <= ls) return [x0 + rr + d, y0];
      d -= ls;
      if (d <= Math.PI * rr) { const ang = -Math.PI / 2 + d / rr; return [x0 + w - rr + rr * Math.cos(ang), y0 + rr + rr * Math.sin(ang)]; }
      d -= Math.PI * rr;
      return [x0 + w - rr - d, by];
    }
    const start = a.hour * 60 + a.minute;
    const used = [];
    const pins = g.members.filter((m) => visibleResp(g, m)).map((m) => ({ m, r: occ.responses[m.id] }))
      .filter((x) => x.r && x.r.kind !== 'none')
      .map((x) => {
        let t = x.r.kind === 'ringing' ? 0 : Math.min(60, ((parseHM(x.r.at) - start) % 1440 + 1440) % 1440) / 60 * 0.9;
        while (used.some((u) => Math.abs(u - t) < 0.09)) t += 0.09;
        used.push(t);
        const p = pos(t);
        const word = { dismiss: '해제', snooze: '스누즈', applied: '그룹 명령', ringing: '울리는 중' }[x.r.kind];
        const tone = { dismiss: 'dismiss', snooze: 'snooze', applied: 'applied', ringing: 'ring' }[x.r.kind];
        const lx = (p[0] / W * 100).toFixed(2), ty = (p[1] / H * 100).toFixed(2);
        /* 공개 멤버만 핀이 있다. 서명은 화면에 보이는 상태·시각, 위치는 이동 연출의 출발점 */
        return h('li', { class: 'pin', style: 'left:' + lx + '%;top:' + ty + '%',
          'data-mk': 'pin-' + g.id + '-' + x.m.id, 'data-mu': 'pin', 'data-sig': x.r.kind + '|' + (x.r.at || ''), 'data-pos': lx + ',' + ty },
          avatar(x.m, { size: 'm', ring: tone }),
          h('span', { class: 'pin-l' }, x.m.id === 'me' ? '나' : x.m.name, h('span', null, (x.r.at && x.r.kind !== 'ringing' ? x.r.at + ' ' : '') + word)));
      });
    return h('div', { class: 'track' },
      svg,
      h('div', { class: 'track-c' },
        h('p', { class: 'track-k' }, '오늘 회차'),
        h('p', { class: 'track-t it' }, L.fmtT(a.hour, a.minute)),
        h('p', { class: 'track-n serif' }, nameOf(a)),
        h('p', { class: 'track-k' }, '한 바퀴 = 60분')),
      h('ul', { class: 'pins', 'aria-label': '공개한 멤버의 응답 시각' }, pins));
  }

  const CARD_TEX = ['wc-crimson', 'wc-arch', 'wc-ring'];
  function memberCard(g, m, occ) {
    const r = occ ? occ.responses[m.id] : null;
    const isMe = m.id === 'me';
    const nm = isMe ? m.name + ' (나)' : m.name;
    const roleTxt = m.role !== 'member' ? ROLE[m.role] : null;
    if (!visibleResp(g, m)) {
      /* 비공개: 서명이 늘 같고 data-private라 어떤 모션도 걸리지 않는다 */
      return h('article', { class: 'mcard flat', 'data-mk': 'mc-' + g.id + '-' + m.id, 'data-sig': 'private', 'data-private': '' },
        h('div', { class: 'mcard-txt' },
          h('p', { class: 'mcard-kick' }, [roleTxt, isMe ? '내 공개 설정 꺼짐' : null].filter(Boolean).join(' · ') || ' '),
          h('p', { class: 'mcard-name serif' }, nm),
          h('p', { class: 'mcard-state serif' }, em('현황 비공개', 'quiet'))),
        avatar(m, { size: 'l' }));
    }
    const kind = r ? r.kind : 'none';
    const tex = kind === 'none' ? null : CARD_TEX[(m.hue || 0) % CARD_TEX.length];
    const kick = {
      dismiss: '본인 해제', snooze: '본인 스누즈 ' + (r && r.n ? r.n + '회' : ''), applied: (r && r.by) + '의 ' + (r && r.action === 'snooze' ? '스누즈' : '해제') + '가 적용됨 · 본인 응답 아님',
      ringing: (r && r.at) + '부터', none: '이 회차 응답 기록 없음'
    }[kind];
    const chips = [];
    if (ui.proposals && !isMe && (kind === 'dismiss' || kind === 'snooze')) chips.push(chip({ label: '반응', icon: 'spark', k: 'react-' + m.id, cls: 'chip-prop', aria: m.name + '에게 반응 보내기 (제안 기능, PRD 범위 밖)', onclick: proposal }));
    if (ui.proposals && !isMe && kind === 'ringing') chips.push(chip({ label: '콕', icon: 'wave', k: 'nudge-' + m.id, cls: 'chip-prop', aria: m.name + ' 콕 찌르기 (제안 기능, PRD 범위 밖)', onclick: proposal }));
    return h('article', { class: 'mcard' + (tex ? ' photo' : ' flat') + ' k-' + kind, style: '--h:' + (m.hue || 0),
      'data-mk': 'mc-' + g.id + '-' + m.id, 'data-mu': 'card', 'data-sig': [kind, r && r.at, r && r.n, r && r.by, r && r.action].join('|') },
      tex ? h('img', { class: 'mcard-img', src: L.TEX(tex), alt: '' }) : null,
      tex ? h('span', { class: 'mcard-scrim' }) : null,
      chips.length ? h('div', { class: 'mcard-chips' }, chips) : null,
      h('div', { class: 'mcard-txt' },
        h('p', { class: 'mcard-kick' }, [roleTxt, kick].filter(Boolean).join(' · ')),
        h('p', { class: 'mcard-name serif' }, nm),
        h('p', { class: 'mcard-state serif' }, respWords(r))),
      avatar(m, { size: 'l', ring: { dismiss: 'dismiss', snooze: 'snooze', applied: 'applied', ringing: 'ring' }[kind] }));
  }

  function proposal() { toast('제안 기능이에요. PRD 범위 밖이라 실제로 보내지 않아요.'); render(); }

  /* ---------- 화면: 초대 미리보기 · 참여 선택 ---------- */
  function demoInvite() { return JSON.parse(JSON.stringify(L.seedDemo().invites[0])); }
  function openInvite(id, kind) {
    const s = S();
    if (s.groups.some((g) => g.id === 'g-camp')) { toast('이미 가입한 그룹이에요.'); go('group', { id: 'g-camp' }, kind === 'none' ? 'none' : 'push'); return; }
    if (!s.invites.find((x) => x.id === id)) s.invites.push(demoInvite());
    const inv = s.invites.find((x) => x.id === id);
    go('invite', { id }, kind || 'push', { id, color: inv.group.color });
  }

  function scrInvite(r) {
    const s = S(), inv = s.invites.find((x) => x.id === r.id);
    if (!inv) return scrTogether();
    const gi = inv.group;
    return {
      bg: '#14110f', onColor: true,
      footer: h('div', { class: 'sticky-foot' },
        h('button', { class: 'btn btn-ink btn-l', 'data-k': 'inv-join', onclick: () => joinInvite(inv.id) }, '가입하기'),
        h('button', { class: 'btn-text', 'data-k': 'inv-no', onclick: () => { back(); } }, '지금은 안 할래요')),
      el: h('div', { class: 'scr inv' },
        h('section', { class: 'inv-hero', style: '--c:' + gi.color },
          h('img', { class: 'inv-img', src: gi.tex, alt: '' }),
          h('span', { class: 'inv-scrim' }),
          h('button', { class: 'icon-btn on-color inv-back', 'data-k': 'inv-back', 'aria-label': '뒤로', onclick: back }, icon('back')),
          h('div', { class: 'inv-txt' },
            h('p', { class: 'kicker on-photo' }, '초대장'),
            h('h1', { class: 'inv-title serif', tabindex: '-1', 'data-title': '' }, josa(inv.inviter + '님', '이', '가'), ' 당신을 ', h('span', { class: 'hl-sun' }, gi.name), '에 초대했어요.'),
            h('p', { class: 'inv-meta' }, '멤버 ' + gi.memberCount + '명 · ' + inv.expiresDays + '일 후 만료'))),
        h('div', { class: 'inv-body' },
          h('h2', { class: 'xhead serif' }, '가입하기 전에'),
          h('dl', { class: 'xlist' },
            h('div', null, h('dt', null, '가입만으로는 울리지 않아요'), h('dd', null, '모든 알람이 꺼진 채로 시작해요. 다음 화면에서 원하는 알람만 켜요.')),
            h('div', null, h('dt', null, '그룹이 보게 되는 것'), h('dd', null, '표시 이름 “' + (s.me ? s.me.name : 'Google 계정 이름') + '”과 내가 참여한 알람. 해제·스누즈 공개는 기본 꺼짐이에요.')),
            h('div', null, h('dt', null, '누구도 몰래 끌 수 없어요'), h('dd', null, '다른 멤버의 원격 해제·스누즈는 알람마다 내가 허용했을 때만 적용돼요.'))),
          h('h2', { class: 'xhead serif' }, '이 그룹의 알람'),
          h('ul', { class: 'plist', role: 'list' }, inv.alarms.map((a) => h('li', { class: 'prow' },
            h('span', { class: 'arow-time it' }, L.fmtT(a.hour, a.minute)),
            h('span', { class: 'arow-body' }, h('span', { class: 'arow-name' }, a.name), h('span', { class: 'arow-meta' }, L.daysLabel(a.days)))))),
          s.loggedIn ? null : h('p', { class: 'hint' }, '가입하려면 만 16세 이상 확인과 Google 로그인이 필요해요. 링크를 연 것만으로는 아무것도 바뀌지 않아요.')))
    };
  }

  function joinInvite(id, kind) {
    if (!S().loggedIn) { askAge({ type: 'join', id }); return; }
    Ch.nav(kind || 'push', null, () => {
      ui.stack = [{ name: 'together' }];
      ui.route = { name: 'join', id, picks: {} };
      ui.resetScroll = true; ui.focusTitle = true; ui.sheet = null;
    }, render);
  }

  function scrJoin(r) {
    const s = S(), inv = s.invites.find((x) => x.id === r.id);
    if (!inv) return scrTogether();
    const picks = r.picks;
    return {
      footer: h('div', { class: 'sticky-foot' },
        h('button', { class: 'btn btn-ink btn-l', 'data-k': 'join-done', onclick: () => finishJoin(inv, picks) },
          Object.values(picks).filter(Boolean).length ? Object.values(picks).filter(Boolean).length + '개 참여하고 시작' : '참여 없이 시작')),
      el: h('div', { class: 'scr' },
        h('header', { class: 'top' }, h('div', { class: 'top-txt' },
          h('p', { class: 'kicker' }, inv.group.name + ' · 가입됨'),
          h('h1', { class: 'display', tabindex: '-1', 'data-title': '' }, '어떤 알람에 ', h('span', { class: 'hl-brand' }, '함께'), '할까요?'))),
        h('p', { class: 'sec-sub pad' }, '모두 꺼진 상태예요. 켠 알람만 이 기기에서 울려요. 나중에 언제든 바꿀 수 있어요.'),
        h('ul', { class: 'alist', role: 'list' }, inv.alarms.map((a) => h('li', null, h('div', { class: 'arow' + (picks[a.id] ? '' : ' is-off') },
          h('div', { class: 'arow-main static' },
            h('span', { class: 'arow-time it' }, L.fmtT(a.hour, a.minute)),
            h('span', { class: 'arow-body' }, h('span', { class: 'arow-name', id: 'jl-' + a.id }, a.name), h('span', { class: 'arow-meta' }, L.daysLabel(a.days)))),
          sw({ k: 'pick-' + a.id, checked: !!picks[a.id], label: a.name + ' — 참여', onchange: (v) => { picks[a.id] = v; render(); } }))))))
    };
  }

  function finishJoin(inv, picks) {
    const s = S(), gi = inv.group;
    const g = { id: gi.id, name: gi.name, color: gi.color, tex: gi.tex, role: 'member', shareResponse: false,
      members: [L.member('me', s.me.name, s.me.ini, 'member', false, false, false, 18)].concat(gi.members) };
    s.groups.push(g);
    inv.alarms.forEach((a) => s.alarms.push(L.alarm({ id: 'a-' + L.uid(), name: a.name, hour: a.hour, minute: a.minute, days: a.days, kind: 'group', groupId: g.id, participating: !!picks[a.id], sync: s.online ? 'synced' : 'pending' })));
    s.invites = s.invites.filter((x) => x.id !== inv.id);
    toast(g.name + '에 가입했어요. 응답 공개는 꺼져 있어요.');
    Ch.nav('push', null, () => {
      ui.stack = [{ name: 'together' }];
      ui.route = { name: 'group', id: g.id };
      ui.resetScroll = true; ui.focusTitle = true;
    }, render);
  }

  /* ---------- 화면: 기록 ---------- */
  const HF = [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['missed', '미응답·미확인'], ['applied', '그룹 명령']];
  function scrHistory() {
    const s = S();
    const f = ui.histFilter;
    const items = s.history.filter((e) => f === 'all' || e.kind === f || (f === 'missed' && (e.kind === 'timeout' || e.kind === 'unknown')))
      .slice().sort((a, b) => b.at - a.at);
    const groups = [];
    items.forEach((e) => {
      const d = new Date(e.at); const key = d.getFullYear() + '-' + d.getMonth() + '-' + d.getDate();
      let gg = groups.find((x) => x.key === key);
      if (!gg) { gg = { key, d, items: [] }; groups.push(gg); }
      gg.items.push(e);
    });
    return {
      tabs: true,
      el: h('div', { class: 'scr' },
        topHeader('기록', '내 응답과 울림 결과', [accountBtn()]),
        h('div', { class: 'chips hscroll', role: 'radiogroup', 'aria-label': '기록 필터' },
          HF.map(([v, t]) => chip({ label: t, k: 'hf-' + v, role: 'radio', checked: f === v, onclick: () => { ui.histFilter = v; render(); } }))),
        groups.length ? groups.map((gg) => h('section', { class: 'hday' },
          h('h2', { class: 'hday-t serif' }, dayTitle(gg.d)),
          h('ul', { class: 'hlist', role: 'list' }, gg.items.map((e) => h('li', { 'data-mk': 'h-' + e.id, 'data-sig': '1', 'data-mu': 'hist' }, histItem(e))))))
          : h('div', { class: 'empty' }, h('p', { class: 'empty-t' }, '아직 기록이 없어요.'), h('p', { class: 'empty-s' }, '알람이 울리고 해제·스누즈하면 여기에 남아요.')),
        h('p', { class: 'hint pad' }, '같은 회차가 여러 기기에서 보고돼도 한 번만 보여요. 그룹에는 공개를 켠 그룹에만 내 응답이 보여요.'))
    };
  }

  function dayTitle(d) {
    const t = new Date(); t.setHours(0, 0, 0, 0);
    const x = new Date(d); x.setHours(0, 0, 0, 0);
    const diff = Math.round((t - x) / 86400000);
    const base = (d.getMonth() + 1) + '월 ' + d.getDate() + '일';
    if (diff === 0) return ['오늘 ', em(base, 'quiet')];
    if (diff === 1) return ['어제 ', em(base, 'quiet')];
    return [base + ' ', em(L.DOW_FULL[d.getDay()], 'quiet')];
  }

  function histItem(e) {
    const d = new Date(e.at);
    const nm = e.name || '알람';
    let line, meta = [];
    const src = e.source === 'account' ? '계정 · 다른 기기' : '이 기기';
    switch (e.kind) {
      case 'dismiss': line = [josa(nm, '을', '를') + ' ', h('span', { class: 't-dismiss' }, '해제했어요')]; meta = [scopeLabel(e.scope), src]; break;
      case 'snooze': line = [josa(nm, '을', '를') + ' ', h('span', { class: 't-snooze' }, e.mins + '분 미뤘어요')]; meta = ['스누즈 ' + e.n + '/' + L.SNOOZE_TOTAL, scopeLabel(e.scope), src]; break;
      case 'timeout': line = [nm + ' — ', h('span', { class: 't-ring' }, '응답 없이 자동 종료')]; meta = ['10분 울린 뒤 멈춤 · 미응답', src]; break;
      case 'unknown': line = [nm + ' — ', h('span', { class: 't-quiet' }, '결과 미확인')]; meta = [(e.device || '다른 기기') + ' · 실행 보고 없음']; break;
      case 'applied': line = [nm + ' — ' + e.by + '의 그룹 ' + (e.action === 'snooze' ? '스누즈' : '해제') + '가 ', h('span', { class: 't-applied' }, '적용됐어요')]; meta = ['본인 응답 아님', src]; break;
      case 'test': line = ['시험 울림 — ', h('span', { class: e.ok ? 't-dismiss' : 't-ring' }, e.ok ? '들렸어요' : '안 들렸어요')]; meta = [e.ok ? '실제 소리 확인됨' : '준비 상태를 확인하세요', src]; break;
      default: line = [nm];
    }
    return h('article', { class: 'hitem k-' + e.kind },
      h('span', { class: 'hitem-time it' }, L.fmtT(d.getHours(), d.getMinutes())),
      h('div', { class: 'hitem-body' },
        h('p', { class: 'hitem-line serif' }, line),
        h('p', { class: 'hitem-meta' }, meta.join(' · '))));
  }

  /* ---------- 울림 ---------- */
  let ringTick = null;
  function ringAlarm() {
    const r = ui.ring; if (!r) return null;
    return r.test ? ui.testAlarm : L.alarmById(r.alarmId);
  }

  function startRing(id, opts) {
    const s = S();
    opts = opts || {};
    if (ui.view === 'web') { ui.view = 'app'; toast('웹에서는 알람이 울리지 않아요. 앱 화면으로 바꿔 시연해요.'); }
    let a;
    if (id === 'test') {
      ui.testAlarm = L.alarm({ id: 'test', name: '시험 울림', snoozeMin: 5, occ: { state: 'ringing', snoozeCount: L.SNOOZE_TOTAL } });
      a = ui.testAlarm;
    } else {
      a = L.alarmById(id); if (!a) return;
      a.occ = { state: 'ringing', snoozeCount: a.occ.snoozeCount || 0, snoozeUntil: null };
    }
    ui.sheet = null;
    ui.ring = { alarmId: a.id, test: id === 'test', started: Date.now(), locked: ui.lockRing, done: null };
    const g = a.kind === 'group' ? L.group(a.groupId) : null;
    if (g && !opts.keepOcc) {
      const now = L.nowHM();
      const prev = s.groupOcc[g.id];
      const occ = { alarmId: a.id, updated: now, responses: {} };
      if (prev && prev.alarmId === a.id && a.occ.snoozeCount) Object.assign(occ.responses, prev.responses);
      g.members.forEach((m) => { if (!occ.responses[m.id] || m.id === 'me') occ.responses[m.id] = { kind: 'ringing', at: now }; });
      s.groupOcc[g.id] = occ;
      const p = g.members.find((m) => m.id !== 'me' && m.share && occ.responses[m.id].kind === 'ringing');
      if (p) later(3000, () => {
        if (S().groupOcc[g.id] === occ && occ.responses[p.id].kind === 'ringing') {
          occ.responses[p.id] = { kind: 'dismiss', at: L.nowHM() }; occ.updated = L.nowHM(); render();
        }
      });
    }
    clearInterval(ringTick);
    ringTick = setInterval(() => {
      if (!ui.ring || ui.ring.done) { clearInterval(ringTick); return; }
      const left = L.RING_LIMIT_SEC - Math.floor((Date.now() - ui.ring.started) / 1000);
      if (left <= 0) { ringTimeout(); return; }
      const el = document.querySelector('[data-ring-count]');
      if (el) el.textContent = countText(left);
    }, 1000);
    ui.focusSheet = true;
    render();
  }

  const countText = (left) => '자동 종료까지 ' + Math.floor(left / 60) + ':' + L.pad(left % 60);

  function myResp(a, resp) {
    const g = a.kind === 'group' ? L.group(a.groupId) : null;
    if (!g) return;
    const occ = S().groupOcc[g.id];
    if (occ) { occ.responses.me = resp; occ.updated = L.nowHM(); }
  }

  function pushHist(e) { S().history.push(Object.assign({ id: L.uid(), at: Date.now(), source: 'this' }, e)); }

  function ringDismiss(scope) {
    const r = ui.ring, a = ringAlarm(); if (!r || !a) return;
    const t = L.nowHM();
    if (r.test) { r.done = { kind: 'test', at: t }; render(); return; }
    a.occ = { state: 'idle', snoozeCount: 0, snoozeUntil: null };
    pushHist({ alarmId: a.id, name: nameOf(a), kind: 'dismiss', scope });
    myResp(a, { kind: 'dismiss', at: t });
    r.done = { kind: 'dismiss', scope, at: t, delivery: null };
    if (scope === 'group' && a.kind === 'group') deliver(a, 'dismiss');
    render();
  }

  function ringSnooze() {
    const r = ui.ring, a = ringAlarm(); if (!r || !a || r.test) return;
    const n = (a.occ.snoozeCount || 0) + 1;
    if (n > L.SNOOZE_TOTAL) return;
    const until = Date.now() + a.snoozeMin * 60000;
    a.occ = { state: 'snoozed', snoozeCount: n, snoozeUntil: until };
    const z = new Date(until);
    pushHist({ alarmId: a.id, name: nameOf(a), kind: 'snooze', n, mins: a.snoozeMin, scope: a.snoozeScope });
    myResp(a, { kind: 'snooze', n, at: L.nowHM() });
    r.done = { kind: 'snooze', at: L.fmtT(z.getHours(), z.getMinutes()), n, scope: a.snoozeScope, delivery: null };
    if (a.snoozeScope === 'group' && a.kind === 'group') deliver(a, 'snooze');
    render();
  }

  function ringTimeout() {
    const r = ui.ring, a = ringAlarm(); if (!r || !a) return;
    clearInterval(ringTick);
    if (!r.test) {
      a.occ = { state: 'idle', snoozeCount: 0, snoozeUntil: null };
      pushHist({ alarmId: a.id, name: nameOf(a), kind: 'timeout' });
      myResp(a, { kind: 'none' });
    }
    r.done = { kind: 'timeout', at: L.nowHM() };
    render();
  }

  /* 그룹 범위 전달: 해당 유형을 허용한 멤버에게만. 비공개 멤버의 적용 결과는 보이지 않는다. */
  function deliver(a, action) {
    const r = ui.ring, g = L.group(a.groupId), occ = S().groupOcc[g.id];
    if (!S().online) { r.done.delivery = 'offline'; return; }
    r.done.delivery = 'sending';
    later(1400, () => {
      const vis = [];
      g.members.forEach((m) => {
        if (m.id === 'me' || !occ) return;
        const cur = occ.responses[m.id] || { kind: 'none' };
        const ok = action === 'dismiss' ? m.rd && (cur.kind === 'ringing' || cur.kind === 'snooze') : m.rs && cur.kind === 'ringing';
        if (!ok) return;
        if (action === 'snooze') { m.remoteSnoozes = m.remoteSnoozes || 0; if (m.remoteSnoozes >= L.REMOTE_SNOOZE_MAX) return; m.remoteSnoozes++; }
        occ.responses[m.id] = { kind: 'applied', action, by: S().me.name, at: L.nowHM() };
        if (m.share) vis.push(m.name);
      });
      if (occ) occ.updated = L.nowHM();
      if (ui.ring && ui.ring.done) { ui.ring.done.delivery = 'done'; ui.ring.done.vis = vis; }
      render();
    });
  }

  function closeRing(to) {
    Ch.ringOut(devRadius());
    clearInterval(ringTick);
    ui.ring = null; ui.testAlarm = null;
    if (to) { ui.stack = []; ui.route = { name: to }; ui.resetScroll = true; ui.focusTitle = true; }
    render();
  }

  function ringLayer() {
    const r = ui.ring, a = ringAlarm();
    if (!r || !a) return null;
    const g = a.kind === 'group' ? L.group(a.groupId) : null;
    const color = g ? g.color : L.BRAND;
    if (r.done) return ringDone(r, a, g, color);
    const left = L.SNOOZE_TOTAL - (a.occ.snoozeCount || 0);
    const d = new Date();
    const remain = L.RING_LIMIT_SEC - Math.floor((Date.now() - r.started) / 1000);
    const s = S();
    /* --ring-age: 해제 버튼 둘레 숨결(반복)이 재렌더돼도 끊기지 않게 울림 시작 시각 기준 위상으로 */
    return h('div', { class: 'ring grain', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-title', 'aria-describedby': 'ring-desc',
      style: '--c:' + color + ';--ring-age:' + (900 - (Date.now() - r.started)) + 'ms', 'data-ring': 'ring:' + a.id },
      statusBar(true, 'transparent'),
      h('div', { class: 'ring-top' },
        h('span', { class: 'ring-kind' }, r.locked ? '잠금 화면' : r.test ? '시험 울림' : g ? '그룹 알람 · ' + g.name : '개인 알람'),
        h('span', { class: 'ring-count', 'data-ring-count': '' }, countText(Math.max(0, remain)))),
      h('p', { class: 'ring-time it', 'data-mk': 'ring-time' }, L.fmtT(d.getHours(), d.getMinutes())),
      h('h2', { class: 'ring-name serif', id: 'ring-title' }, r.locked ? '알람' : nameOf(a)),
      h('p', { class: 'ring-desc', id: 'ring-desc' },
        r.locked ? '자세한 내용은 잠금을 해제하면 보여요.' : (left < L.SNOOZE_TOTAL && !r.test ? '스누즈 ' + (L.SNOOZE_TOTAL - left) + '회 뒤 다시 울림' : '울리는 중')),
      !r.locked && g ? ringSocial(g) : null,
      s.online ? null : h('p', { class: 'ring-off' }, icon('wifiOff'), '오프라인 — 이 기기 해제·스누즈는 바로 돼요. 그룹 전달은 연결된 뒤 시도해요.'),
      h('div', { class: 'ring-actions' },
        h('button', { class: 'rbtn rbtn-dismiss', 'data-k': 'ring-dismiss', 'aria-describedby': 'rd-scope', onclick: () => ringDismiss(a.dismissScope) },
          h('span', { class: 'rbtn-l' }, '해제'),
          h('span', { class: 'rbtn-s', id: 'rd-scope' }, '범위 · ' + scopeLabel(a.dismissScope))),
        h('button', { class: 'rbtn rbtn-snooze', 'data-k': 'ring-snooze', disabled: left <= 0 || r.test, 'aria-describedby': 'rs-scope', onclick: ringSnooze },
          h('span', { class: 'rbtn-l' }, r.test ? '스누즈 없음' : left <= 0 ? '스누즈 모두 사용' : a.snoozeMin + '분 스누즈'),
          h('span', { class: 'rbtn-s', id: 'rs-scope' }, r.test ? '시험 울림' : '범위 · ' + scopeLabel(a.snoozeScope) + ' · 남은 ' + Math.max(0, left) + '회')),
        h('button', { class: 'rbtn-escape', 'data-k': 'ring-escape', onclick: () => ringDismiss('device') }, '이 기기만 해제')));
  }

  function ringSocial(g) {
    const occ = S().groupOcc[g.id];
    if (!occ) return null;
    const pub = g.members.filter((m) => m.id !== 'me' && m.share);
    const hidden = g.members.filter((m) => m.id !== 'me' && !m.share).length;
    return h('div', { class: 'ring-social' },
      h('p', { class: 'rs-k' }, '함께 울리는 사람들'),
      h('ul', { class: 'rs-list', role: 'list' }, pub.map((m) => {
        const r = occ.responses[m.id] || { kind: 'none' };
        const word = { dismiss: '해제 ' + r.at, snooze: '스누즈', applied: '그룹 명령', ringing: '울리는 중', none: '—' }[r.kind];
        return h('li', { class: 'rs-i', 'data-mk': 'rs-' + m.id, 'data-mu': 'rs', 'data-sig': r.kind + '|' + (r.at || '') },
          avatar(m, { size: 'm', ring: { dismiss: 'dismiss', snooze: 'snooze', applied: 'applied', ringing: 'ring' }[r.kind] }),
          h('span', { class: 'rs-n' }, m.name), h('span', { class: 'rs-w' }, word));
      })),
      hidden ? h('p', { class: 'rs-hidden' }, '그 밖의 ' + hidden + '명은 현황 비공개') : null);
  }

  function ringDone(r, a, g, color) {
    const d = r.done;
    let title, lines = [], actions;
    const dtime = (t) => h('em', { class: 'it', 'data-mk': 'done-time' }, t);
    const rest = (...kids) => h('span', { class: 'done-rest' }, kids);
    if (d.kind === 'test') {
      title = [dtime(d.at), h('br'), rest('실제로 들렸나요?')];
      lines = ['예약 성공은 울림 성공이 아니에요. 소리·진동을 직접 확인해야 기록에 “들렸어요”로 남겨요.'];
      actions = [
        h('button', { class: 'rbtn rbtn-dismiss', 'data-k': 'test-yes', onclick: () => { pushHist({ alarmId: null, name: '시험 울림', kind: 'test', ok: true }); toast('시험 울림 — 들렸어요. 기록에 남겼어요.'); closeRing(); } }, h('span', { class: 'rbtn-l' }, '들렸어요')),
        h('button', { class: 'rbtn rbtn-snooze', 'data-k': 'test-no', onclick: () => { pushHist({ alarmId: null, name: '시험 울림', kind: 'test', ok: false }); closeRing(); openSheet({ type: 'ready' }); } }, h('span', { class: 'rbtn-l' }, '안 들렸어요'), h('span', { class: 'rbtn-s' }, '준비 상태 확인하기'))];
    } else {
      if (d.kind === 'dismiss') title = [dtime(d.at), h('br'), rest(josa(nameOf(a), '을', '를'), ' 해제했어요.')];
      else if (d.kind === 'snooze') title = [dtime(d.at), '에', h('br'), rest('다시 울려요.')];
      else title = [rest('응답이 없어', h('br'), '자동으로 멈췄어요.')];
      if (d.kind === 'dismiss') lines.push('범위 · ' + scopeLabel(d.scope) + (d.scope === 'device' ? ' — 내 다른 기기는 계속 울릴 수 있어요.' : d.scope === 'self' ? ' — 내 다른 기기에도 전해요.' : ''));
      if (d.kind === 'snooze') lines.push(a.snoozeMin + '분 스누즈 · ' + d.n + '/' + L.SNOOZE_TOTAL + '회 · 범위 · ' + scopeLabel(d.scope));
      if (d.kind === 'timeout') lines.push('10분 동안 울린 뒤 멈췄어요. 기록에 “미응답”으로 남겨요.');
      if (d.delivery === 'sending') lines.push('그룹에 전달 중… 이 기기는 이미 멈췄어요.');
      if (d.delivery === 'offline') lines.push('오프라인 — 그룹 전달은 연결되면 시도해요. 전달되기 전엔 다른 멤버에게 적용되지 않아요.');
      if (d.delivery === 'done') lines.push(d.vis && d.vis.length ? '공개한 멤버 중 ' + d.vis.join(', ') + '에게 적용됐어요. 비공개 멤버의 결과는 보이지 않아요.' : '전달했어요. 공개한 멤버 중 적용된 사람은 없어요. 비공개 멤버의 결과는 보이지 않아요.');
      if (g && !g.shareResponse) lines.push('내 응답 공개가 꺼져 있어 그룹에는 “비공개”로 보여요.');
      actions = [
        h('button', { class: 'rbtn rbtn-dismiss', 'data-k': 'done-ok', onclick: () => closeRing('today') }, h('span', { class: 'rbtn-l' }, '확인')),
        h('button', { class: 'rbtn-escape', 'data-k': 'done-hist', onclick: () => closeRing('history') }, '기록에서 보기')];
    }
    return h('div', { class: 'ring done grain', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-title', style: '--c:' + color, 'data-ring': 'done:' + d.kind },
      statusBar(true, 'transparent'),
      h('div', { class: 'ring-top' }, h('span', { class: 'ring-kind' }, r.test ? '시험 울림' : g ? '그룹 알람 · ' + g.name : '개인 알람')),
      h('h2', { class: 'done-title serif', id: 'ring-title' }, title),
      h('div', { class: 'done-lines', role: 'status' }, lines.map((t, i) => h('p', { 'data-mk': 'dl-' + i, 'data-mu': 'line' }, t))),
      h('div', { class: 'ring-actions' }, actions));
  }

  /* ---------- 시트 ---------- */
  function askAge(next) {
    if (S().loggedIn) { afterLogin(next); return; }
    openSheet({ type: 'age', next });
  }

  function afterLogin(next) {
    if (!next) return;
    if (next.type === 'account') { ui.sheet = null; tab('together'); return; }
    if (next.type === 'join') { joinInvite(next.id); return; }
    if (next.type === 'draftGroup' && ui.draft) {
      const mg = managedGroups()[0];
      ui.draft.kind = 'group'; ui.draft.groupId = mg ? mg.id : null; ui.draft.participating = false;
      Ch.sheetOut(devRadius()); ui.sheet = null; render(); return;
    }
    Ch.sheetOut(devRadius()); ui.sheet = null; render();
  }

  function doLogin(next) {
    const s = S();
    s.loggedIn = true; s.age16 = true; s.onboarded = true;
    s.me = { name: '지윤', ini: '지' };
    if (!s.devices.length) s.devices = [{ id: 'd-phone', name: 'Pixel 8', kind: 'phone', receive: true, applied: true, current: true, seen: '지금' },
      { id: 'd-web', name: 'Chrome · Windows', kind: 'web', receive: false, applied: null, seen: '—', web: true }];
    const n = s.alarms.filter((a) => a.sync === 'local').length;
    s.alarms.forEach((a) => { if (a.sync === 'local') a.sync = s.online ? 'synced' : 'pending'; });
    toast(n ? '로그인했어요. 로컬 알람 ' + n + '개를 계정으로 옮겼어요.' : '로그인했어요.');
    if (ui.route.name === 'welcome') { ui.stack = []; ui.route = { name: 'today' }; }
    afterLogin(next);
  }

  function sheetLayer() {
    const sh = ui.sheet;
    const body = SHEETS[sh.type] ? SHEETS[sh.type](sh) : null;
    if (!body) return null;
    return h('div', { class: 'sheet-layer' },
      h('div', { class: 'scrim', onclick: closeSheet }),
      h('div', { class: 'sheet', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'sheet-title', 'data-sheet': sh.type },
        h('span', { class: 'handle', 'aria-hidden': 'true' }), body));
  }

  const sheetTitle = (...kids) => h('h2', { class: 'sheet-t serif', id: 'sheet-title' }, kids);

  const SHEETS = {
    age: (sh) => [
      sheetTitle('만 16세 이상인가요?'),
      h('p', { class: 'sheet-p' }, '계정과 그룹은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 묻지 않아요. 로컬 알람은 나이와 상관없이 쓸 수 있어요.'),
      h('div', { class: 'sheet-actions' },
        h('button', { class: 'btn btn-ink btn-l', 'data-k': 'age-yes', 'data-autofocus': '', onclick: () => { ui.sheet = { type: 'google', next: sh.next }; ui.focusSheet = true; render(); } }, '네, 만 16세 이상이에요'),
        h('button', { class: 'btn btn-line btn-l', 'data-k': 'age-no', onclick: () => { S().onboarded = true; closeSheet(); toast('괜찮아요. 이 기기의 로컬 알람은 그대로 쓸 수 있어요.'); if (ui.route.name === 'welcome') tab('today'); } }, '아니요'))],
    google: (sh) => [
      h('p', { class: 'sys-k' }, icon('globe'), 'Google 계정으로 로그인 · 시스템 화면 모사'),
      sheetTitle('계정 선택'),
      h('p', { class: 'sheet-p' }, 'Let’s alarm에 이름·이메일·프로필 사진이 공유돼요. 실제 앱은 Credential Manager와 공식 Google 버튼을 써요.'),
      h('button', { class: 'acct-row', 'data-k': 'g-acct', 'data-autofocus': '', onclick: () => doLogin(sh.next) },
        avatar({ ini: '지', hue: 18 }, { size: 'm' }), h('span', { class: 'acct-t' }, h('strong', null, '지윤'), h('span', null, 'ji•••@gmail.com'))),
      h('button', { class: 'btn-text', 'data-k': 'g-cancel', onclick: closeSheet }, '취소')],
    account: () => {
      const s = S();
      return [
        h('div', { class: 'acct-head' }, avatar({ ini: s.me.ini, hue: 18 }, { size: 'l' }),
          h('div', null, sheetTitle(s.me.name), h('p', { class: 'sheet-p' }, 'Google 계정 · ji•••@gmail.com · 만 16세 이상 확인'))),
        h('h3', { class: 'sheet-h' }, '알람 받을 기기 ' + s.devices.filter((d) => d.receive).length + '/5'),
        h('ul', { class: 'dlist', role: 'list' }, s.devices.map((d) => h('li', { class: 'drow' }, icon(d.web ? 'monitor' : 'phone'),
          h('span', { class: 'drow-t' }, h('strong', null, d.name + (d.current ? ' · 이 기기' : '')),
            h('span', null, d.web ? '웹 · 알람 기기 아님(울리지 않음)' : (d.applied ? '최신 일정 적용됨' : '적용 대기') + ' · 접속 ' + d.seen))))),
        h('h3', { class: 'sheet-h' }, '그룹별 응답 공개'),
        h('ul', { class: 'dlist', role: 'list' }, s.groups.map((g) => h('li', { class: 'drow' }, h('span', { class: 'gdot', style: '--g:' + g.color }),
          h('span', { class: 'drow-t' }, h('strong', null, g.name), h('span', null, g.shareResponse ? '공개 중' : '비공개(기본)'))))),
        h('div', { class: 'sheet-actions' },
          h('button', { class: 'btn btn-line btn-l', 'data-k': 'logout', 'data-autofocus': '', onclick: logout }, '로그아웃'),
          h('p', { class: 'hint' }, '로그아웃하면 계정 예약은 이 기기에서 바로 취소하고, 로컬 개인 알람은 남겨요.'))];
    },
    ready: () => {
      const r = S().readiness;
      const items = [
        ['exact', '정확한 알람', '정해진 시각에 울리기 위해 필요해요.'],
        ['notif', '알림', '잠금 화면에 울림과 버튼을 띄워요.'],
        ['fullscreen', '전체 화면 알림', '잠금 화면 위로 울림 화면을 열어요.'],
        ['volume', '알람 음량', '음량이 0이면 진동만 남아요.'],
        ['battery', '배터리 최적화 예외', '제조사 절전이 예약을 늦출 수 있어요.']];
      const word = { ok: '준비됨', ask: '허용 필요', check: '확인 필요', limited: '제한됨' };
      return [
        sheetTitle('울림 준비 상태'),
        h('p', { class: 'sheet-p' }, '무엇이 울림을 막을 수 있는지 보여줘요. 거부해도 알람은 편집할 수 있어요.'),
        h('ul', { class: 'rlist', role: 'list' }, items.map(([k, t, dsc]) => h('li', { class: 'rrow' + (r[k] === 'ok' ? '' : ' warn') },
          icon(r[k] === 'ok' ? 'check' : 'alert'),
          h('span', { class: 'rrow-t' }, h('strong', null, t), h('span', null, word[r[k]] + ' · ' + dsc)),
          r[k] === 'ok' ? null : h('button', { class: 'btn btn-line btn-s', 'data-k': 'fix-' + k, onclick: () => { r[k] = 'ok'; toast(t + ' — 해결했어요 (시안).'); render(); } }, k === 'notif' ? '허용' : '설정 열기')))),
        h('div', { class: 'sheet-actions' },
          h('button', { class: 'btn btn-ink btn-l', 'data-k': 'test-ring', 'data-autofocus': '', onclick: () => { closeSheet(); toast('1분 시험 울림을 예약했어요 — 시안에선 3초 뒤 울려요.'); later(3000, () => startRing('test')); } }, '1분 시험 울림'),
          h('p', { class: 'hint' }, '예약 성공은 울림 성공이 아니에요. 실제로 들렸는지 확인해 기록해요.'))];
    },
    risk: (sh) => {
      const dsm = sh.which === 'dismiss';
      const w = dsm ? '해제' : '스누즈';
      return [
        sheetTitle('다른 멤버가 내 알람을 ', h('span', { class: 'hl-brand' }, w), '할 수 있게 할까요?'),
        h('dl', { class: 'xlist tight' },
          h('div', null, h('dt', null, '이렇게 돼요'), h('dd', null, dsm ? '그룹 전체 범위로 해제한 멤버가 있으면, 지금 울리는 내 알람도 멈춰요.' : '그룹 전체 범위로 스누즈한 멤버가 있으면, 지금 울리는 내 알람도 미뤄져요. 회차당 최대 ' + L.REMOTE_SNOOZE_MAX + '회, 내가 직접 쓸 1회는 남겨둬요.')),
          h('div', null, h('dt', null, '늦잠 위험'), h('dd', null, '내가 일어나기 전에 다른 사람이 ' + w + '하면 알람이 ' + (dsm ? '꺼져서' : '늦어져서') + ' 늦잠을 잘 수 있어요.')),
          h('div', null, h('dt', null, '언제든 끌 수 있어요'), h('dd', null, '끄면 이 기기에서 바로 막혀요. 연결이 끊긴 다른 기기에는 늦게 전해질 수 있어요.'))),
        h('label', { class: 'check-row' },
          h('input', { type: 'checkbox', 'data-k': 'risk-ack', 'data-autofocus': '', checked: sh.ack, onchange: (e) => { sh.ack = e.target.checked; render(); } }),
          h('span', null, '늦잠 위험을 이해했어요')),
        h('div', { class: 'sheet-actions' },
          h('button', { class: 'btn btn-ink btn-l', 'data-k': 'risk-ok', disabled: !sh.ack, onclick: () => {
            if (!ui.draft) { closeSheet(); return; }
            ui.draft[dsm ? 'allowRemoteDismiss' : 'allowRemoteSnooze'] = true; closeSheet(); toast(w + ' 수신을 허용했어요. 이제 ' + w + ' 범위에서 “그룹 전체”를 고를 수 있어요.');
          } }, '허용하기'),
          h('button', { class: 'btn btn-line btn-l', 'data-k': 'risk-no', onclick: closeSheet }, '그대로 두기'))];
    },
    share: (sh) => {
      const g = L.group(sh.gid);
      return [
        sheetTitle('내 해제·스누즈를 ', h('span', { class: 'hl-brand' }, g.name), '에 공개할까요?'),
        h('dl', { class: 'xlist tight' },
          h('div', null, h('dt', null, '공개되는 것'), h('dd', null, '이 그룹 알람에서 내가 해제·스누즈한 시각, 그룹 명령이 나에게 적용됐는지.')),
          h('div', null, h('dt', null, '공개되지 않는 것'), h('dd', null, '수면 상태, 기기 정보, 다른 그룹과 개인 알람의 기록.')),
          h('div', null, h('dt', null, '언제든 끌 수 있어요'), h('dd', null, '끄면 지난 응답도 그룹 화면에서 숨겨요. 내 기록과 내 기기 동기화는 그대로예요.'))),
        h('div', { class: 'sheet-actions' },
          h('button', { class: 'btn btn-ink btn-l', 'data-k': 'share-ok', 'data-autofocus': '', onclick: () => { g.shareResponse = true; closeSheet(); toast(g.name + '에 내 응답을 공개해요.'); } }, '공개하기'),
          h('button', { class: 'btn btn-line btn-l', 'data-k': 'share-no', onclick: closeSheet }, '비공개로 두기'))];
    },
    inviteShare: (sh) => {
      const g = L.group(sh.gid);
      const code = '7Q2K-' + g.id.slice(2, 6).toUpperCase();
      return [
        sheetTitle(h('span', { class: 'hl-brand' }, g.name), '에 초대하기'),
        h('p', { class: 'sheet-p' }, '링크를 받은 사람은 그룹 이름·초대자·멤버 수를 먼저 보고, 직접 가입을 눌러야 들어와요. 링크를 여는 것만으로는 가입·울림이 시작되지 않아요.'),
        h('div', { class: 'linkbox' }, h('span', { class: 'link-t' }, 'letsalarm.app/i/' + code),
          h('button', { class: 'btn btn-ink btn-s', 'data-k': 'copy', 'data-autofocus': '', onclick: () => {
            const txt = 'https://letsalarm.app/i/' + code;
            try { navigator.clipboard.writeText(txt).catch(() => {}); } catch (e) { /* file:// 등 */ }
            toast('초대 링크를 복사했어요 (시안 주소).');
          } }, icon('copy'), '복사')),
        h('p', { class: 'hint' }, '7일 후 만료 · 그룹당 최대 20명 · 소유자·관리자는 링크를 언제든 회수할 수 있어요.'),
        h('div', { class: 'sheet-actions' },
          h('button', { class: 'btn btn-line btn-l', 'data-k': 'inv-preview', onclick: () => { ui.sheet = null; openInvite('inv-camp'); } }, '받는 사람 화면 보기 (시안)'))];
    },
    createGroup: (sh) => [
      sheetTitle('새 그룹'),
      h('label', { class: 'field-l', for: 'cg-name' }, '그룹 이름'),
      h('input', { class: 'tf', id: 'cg-name', type: 'text', maxlength: '30', placeholder: '예: 우리 집', value: sh.name, 'data-k': 'cg-name', 'data-autofocus': '', oninput: (e) => { sh.name = e.target.value; } }),
      h('p', { class: 'field-l', id: 'cg-color' }, '그룹 색'),
      h('div', { class: 'swatches', role: 'radiogroup', 'aria-labelledby': 'cg-color' },
        [['cobalt', '코발트'], ['forest', '숲'], ['plum', '자두'], ['persimmon', '감']].map(([k, n]) => h('button', {
          class: 'swatch', role: 'radio', 'aria-checked': sh.color === k ? 'true' : 'false', 'aria-label': n, style: '--c:' + L.COLORS[k], 'data-k': 'sw-c-' + k,
          onclick: () => { sh.color = k; render(); } }, sh.color === k ? icon('check') : null))),
      h('div', { class: 'sheet-actions' },
        h('button', { class: 'btn btn-ink btn-l', 'data-k': 'cg-ok', onclick: () => {
          const nm = (sh.name || '').trim().slice(0, 30);
          if (!nm) { toast('그룹 이름을 적어 주세요.'); return; }
          const s = S();
          const g = { id: 'g-' + L.uid(), name: nm, color: L.COLORS[sh.color], tex: null, role: 'owner', shareResponse: false,
            members: [L.member('me', s.me.name, s.me.ini, 'owner', false, false, false, 18)] };
          s.groups.push(g); ui.sheet = null; toast(nm + ' 그룹을 만들었어요. 사람을 초대해 보세요.'); go('group', { id: g.id });
        } }, '만들기'))],
    leave: (sh) => {
      const g = L.group(sh.gid);
      return [
        sheetTitle(h('span', { class: 'hl-brand' }, g.name), '에서 나갈까요?'),
        h('p', { class: 'sheet-p' }, '이 그룹 알람의 이 기기 예약을 바로 취소해요. 이미 울리고 있는 알람은 내가 직접 끝내요.' + (g.role === 'owner' ? ' 소유자는 먼저 소유권을 넘겨야 해요(시안에서는 생략).' : '')),
        h('div', { class: 'sheet-actions' },
          h('button', { class: 'btn btn-danger btn-l', 'data-k': 'leave-ok', onclick: () => {
            const s = S(); s.groups = s.groups.filter((x) => x.id !== g.id); s.alarms = s.alarms.filter((a) => a.groupId !== g.id); delete s.groupOcc[g.id];
            ui.sheet = null; toast(g.name + '에서 나왔어요.'); tab('together');
          } }, '나가기'),
          h('button', { class: 'btn btn-line btn-l', 'data-k': 'leave-no', 'data-autofocus': '', onclick: closeSheet }, '취소'))];
    }
  };

  function logout() {
    const s = S();
    s.loggedIn = false; s.me = null; s.groups = []; s.groupOcc = {}; s.invites = [];
    s.alarms = s.alarms.filter((a) => a.kind === 'personal').map((a) => Object.assign(a, { sync: 'local' }));
    ui.sheet = null; toast('로그아웃했어요. 계정 예약은 이 기기에서 취소하고 개인 알람은 남겼어요.'); tab('today');
  }

  function toastLayer() {
    /* --age: 재렌더로 요소가 바뀌어도 등장·퇴장 CSS 애니메이션이 이어지도록 생성 시각 기준 음수 지연 */
    return h('div', { class: 'toasts', role: 'status', 'aria-live': 'polite' }, ui.toasts.map((t) => h('p', { class: 'toast', style: '--age:' + (-(Date.now() - (t.t0 || Date.now()))) + 'ms' }, t.text)));
  }

  /* ---------- 앱 셸 ---------- */
  const SCREENS = { welcome: scrWelcome, today: scrToday, edit: scrEdit, together: scrTogether, group: scrGroup, invite: scrInvite, join: scrJoin, history: scrHistory };

  function phone() {
    const r = ui.route;
    if (r.name !== 'welcome' && !S().onboarded) { ui.route = { name: 'welcome' }; return phone(); }
    const def = (SCREENS[r.name] || scrToday)(r);
    return h('div', { class: 'screen' + (ui.ring ? ' is-ringing' : ''), 'data-route': r.name + ':' + (r.id || '') },
      statusBar(def.onColor, def.bg),
      def.bar || null,
      h('div', { class: 'scroll' + (def.tabs ? ' has-tabs' : '') + (def.footer ? ' has-foot' : '') + (def.bar ? ' has-bar' : ''), 'data-scroll': 'app:' + r.name + ':' + (r.id || ''), inert: ui.sheet || ui.ring ? '' : null }, def.el),
      def.fab ? h('div', { class: 'fab-wrap', inert: ui.sheet || ui.ring ? '' : null }, def.fab) : null,
      def.footer ? h('div', { class: 'foot-wrap', inert: ui.sheet || ui.ring ? '' : null }, def.footer) : null,
      def.tabs ? h('div', { class: 'tab-wrap', inert: ui.sheet || ui.ring ? '' : null }, tabBar()) : null,
      ui.sheet && !ui.ring ? sheetLayer() : null,
      ui.ring ? ringLayer() : null,
      toastLayer(),
      h('span', { class: 'gesture', 'aria-hidden': 'true' }));
  }

  /* ---------- 뷰어 ---------- */
  const JUMPS = [
    ['welcome', '첫 시작'], ['today', '오늘'], ['edit', '알람 편집 (그룹)'], ['ring', '울림 (그룹)'], ['together', '함께'],
    ['group', '그룹 상세'], ['invite', '초대 미리보기'], ['join', '참여 선택'], ['history', '기록'], ['web', '웹 관리']];

  function jump(k) {
    const s = S();
    clearInterval(ringTick); ui.ring = null; ui.sheet = null; ui.view = 'app';
    if (k !== 'welcome' && !s.onboarded) s.onboarded = true;
    if (k === 'web') { ui.view = 'web'; render(); return; }
    if (k === 'ring') {
      ui.stack = []; ui.route = { name: 'today' };
      const a = s.alarms.find((x) => x.kind === 'group' && L.armed(x)) || s.alarms.find((x) => L.armed(x));
      if (a) startRing(a.id); else { toast('울릴 알람이 없어요. 먼저 알람을 만들어 주세요.'); render(); }
      return;
    }
    if (k === 'edit') {
      ui.stack = []; ui.route = { name: 'today' };
      const a = s.alarms.find((x) => x.kind === 'group' && (L.group(x.groupId) || {}).role !== 'member') || s.alarms[0];
      if (a) openEdit(a.id, null, 'none'); else openEdit(null, null, 'none');
      return;
    }
    if (k === 'group') {
      if (!s.groups.length) { toast('가입한 그룹이 없어요. 데모 데이터를 불러오세요.'); tab('together'); return; }
      ui.stack = []; ui.route = { name: 'together' }; go('group', { id: s.groups[0].id }, 'none'); return;
    }
    if (k === 'invite') { ui.stack = []; ui.route = { name: 'together' }; openInvite('inv-camp', 'none'); return; }
    if (k === 'join') {
      if (!s.loggedIn) { toast('참여 선택은 로그인 뒤에 보여요.'); }
      if (s.groups.some((g) => g.id === 'g-camp')) { toast('이미 가입한 그룹이에요. 데모 데이터를 다시 불러오세요.'); render(); return; }
      if (!s.invites.find((x) => x.id === 'inv-camp')) s.invites.push(demoInvite());
      joinInvite('inv-camp', 'none'); return;
    }
    ui.stack = []; ui.route = { name: k }; ui.sheet = null; ui.resetScroll = true; ui.focusTitle = true;
    render();
  }

  function sidebar() {
    const s = S();
    const armed = s.alarms.filter((a) => L.armed(a));
    const cur = ui.view === 'web' ? 'web' : ui.ring ? 'ring' : ui.route.name;
    const ctl = (label, control) => h('div', { class: 'v-ctl' }, h('span', { class: 'v-ctl-l' }, label), control);
    return h('aside', { class: 'v-side', 'aria-label': '시안 뷰어' },
      h('div', { class: 'v-brand' }, h('p', { class: 'v-logo' }, 'let’s ', h('i', null, 'alarm')), h('p', { class: 'v-sub' }, '시안 C · Editorial social · 모션')),
      h('nav', { class: 'v-nav', 'aria-label': '화면 바로가기' }, JUMPS.map(([k, t], i) => h('button', {
        class: 'v-jump' + (cur === k ? ' on' : ''), 'data-k': 'jump-' + k, 'aria-current': cur === k ? 'true' : null, onclick: () => jump(k)
      }, h('span', { class: 'v-n' }, String(i + 1).padStart(2, '0')), t))),
      h('div', { class: 'v-ctls' },
        ctl('테마', seg({ k: 'v-theme', label: '테마', value: ui.theme, opts: [{ v: 'dark', label: '다크' }, { v: 'light', label: '라이트' }], onchange: (v) => { ui.theme = v; render(); } })),
        ctl('네트워크', seg({ k: 'v-net', label: '네트워크', value: s.online ? 'on' : 'off', opts: [{ v: 'on', label: '온라인' }, { v: 'off', label: '오프라인' }], onchange: (v) => { s.online = v === 'on'; toast(s.online ? '다시 연결됐어요.' : '오프라인이에요. 예약된 알람은 그대로 울려요.'); render(); } })),
        ctl('울림 시뮬레이션', h('div', { class: 'v-ring' },
          h('select', { class: 'v-sel', 'aria-label': '울릴 알람', 'data-k': 'v-ring-sel', id: 'v-ring-sel' },
            armed.map((a) => h('option', { value: a.id }, L.fmtT(a.hour, a.minute) + ' ' + nameOf(a))), h('option', { value: 'test' }, '시험 울림')),
          h('button', { class: 'v-btn v-btn-strong', 'data-k': 'v-ring-go', onclick: () => { const sel = document.getElementById('v-ring-sel'); startRing(sel.value); } }, '울리기'))),
        h('label', { class: 'v-check' }, h('input', { type: 'checkbox', checked: ui.lockRing, 'data-k': 'v-lock', onchange: (e) => { ui.lockRing = e.target.checked; render(); } }), '잠금 화면에서 울림'),
        h('label', { class: 'v-check' }, h('input', { type: 'checkbox', checked: ui.proposals, 'data-k': 'v-prop', onchange: (e) => { ui.proposals = e.target.checked; render(); } }), '제안 기능(반응·콕) 표시'),
        ctl('모션', h('div', { class: 'v-motion' },
          h('label', { class: 'v-check' }, h('input', { type: 'checkbox', checked: Mo.reduced(), disabled: Mo.system(), 'data-k': 'v-reduce',
            onchange: (e) => { Mo.force = e.target.checked; Mo.applyClass(); toast(Mo.reduced() ? '모션 줄이기 — 이동·튐·반복을 끄고 짧은 페이드만 남겨요.' : '모션을 다시 켰어요.'); render(); } }), '모션 줄이기'),
          Mo.system() ? h('p', { class: 'v-hint' }, '시스템 설정(prefers-reduced-motion)이 켜져 있어 항상 줄여요.') : null,
          h('label', { class: 'v-check' }, h('input', { type: 'checkbox', checked: Mo.rate !== 1, 'data-k': 'v-slow',
            onchange: (e) => { Mo.rate = e.target.checked ? 0.25 : 1; render(); } }), '느리게 보기 ×¼ (검토용)'),
          ui.view === 'app' && !ui.ring && ui.route.name === 'group' && s.groupOcc[ui.route.id]
            ? h('button', { class: 'v-btn', 'data-k': 'v-replay', onclick: replayOcc }, '응답 도착 재생 (시연)') : null)),
        ui.ring && !ui.ring.done ? h('button', { class: 'v-btn', 'data-k': 'v-timeout', onclick: ringTimeout }, '10분 경과 → 자동 종료') : null,
        h('div', { class: 'v-row' },
          h('button', { class: 'v-btn', 'data-k': 'v-demo', onclick: () => { clearTimers(); clearInterval(ringTick); L.reset('demo'); primeMotion(); ui.ring = null; ui.sheet = null; ui.view = 'app'; ui.stack = []; ui.route = { name: 'today' }; toast('데모 데이터를 불러왔어요.'); render(); } }, '데모 데이터'),
          h('button', { class: 'v-btn', 'data-k': 'v-first', onclick: () => { clearTimers(); clearInterval(ringTick); L.reset('first'); primeMotion(); ui.ring = null; ui.sheet = null; ui.view = 'app'; ui.stack = []; ui.route = { name: 'welcome' }; render(); } }, '첫 실행부터'))));
  }

  /* 뷰어 시연: 지금 그룹 상세의 회차를 “모두 울리는 중”으로 되돌린 뒤, 멤버 목록 순서대로 1.2초마다 원래 응답을 다시 넣는다.
     공개 멤버는 카드 문장·트랙 핀이 갱신되고, 비공개 멤버 차례에는 화면에 아무 변화도 없다(데이터만 바뀜). */
  function replayOcc() {
    const g = L.group(ui.route.id), occ = g && S().groupOcc[g.id];
    if (!occ) return;
    const a = L.alarmById(occ.alarmId);
    const startT = a ? L.fmtT(a.hour, a.minute) : occ.updated;
    const fin = JSON.parse(JSON.stringify(occ.responses));
    const order = g.members.filter((m) => m.id !== 'me' && fin[m.id] && fin[m.id].kind !== 'none' && fin[m.id].kind !== 'ringing');
    if (!order.length) { toast('다시 재생할 응답이 없어요.'); return; }
    order.forEach((m) => { occ.responses[m.id] = { kind: 'ringing', at: startT }; });
    Ch.quietOnce(); render();
    order.forEach((m, i) => later(900 + i * 1200, () => {
      if (S().groupOcc[g.id] !== occ) return;
      occ.responses[m.id] = fin[m.id]; render();
    }));
    toast('응답 도착을 다시 재생해요 (시연, 멤버 목록 순서).');
  }

  const NOTES = {
    welcome: ['대담한 단색(감 #AD3A14) + 잡지 표지 같은 사진 액자 + 세리프 헤드라인.', '로컬 우선: “바로 알람 만들기”가 첫 버튼, 계정은 16+ 확인 뒤.',
      '모션: 헤드라인이 활판에서 올라오듯 줄 단위로 등장. “바로 알람 만들기”는 편집 화면이 아래에서 올라와요.'],
    today: ['다음 울림을 단색 히어로와 큰 이탤릭 숫자로 — Runbuds의 한 화면 한 메시지.', '목록 시각은 Instrument Serif 이탤릭, 이름·메타는 Pretendard.', '스위치: 개인=켜기, 그룹=내 참여.',
      '모션: 다음 울림 숫자만 글자 단위로 올라와요(46ms 간격, 절제). 스위치 손잡이는 스프링, 새 알람 행은 종이색으로 잠깐 표시되며 들어와요.'],
    edit: ['해제 범위·스누즈 범위를 따로, 수신 허용은 기본 꺼짐 + 위험 설명 확인.', '그룹 전체는 해당 수신 허용을 켠 뒤에만 고를 수 있어요.', '원격 스누즈 제한(울리는 중만·1인 2회·60초) 고정 표기.',
      '모션: 세그먼트 선택 알약이 미끄러지고, 요일·프리셋 칩은 잉크처럼 눌려요. 위험 시트는 스프링으로 올라와요.'],
    ring: ['그룹 색 단색 배경, 큰 해제(크림)·스누즈(유리) 분리, 버튼마다 범위.', '“이 기기만 해제” 탈출 동작 항상 표시, 10분 자동 종료 카운트.', '함께 울리는 사람은 공개 멤버만, 나머지는 인원수만.',
      '모션: 그룹 색이 아래에서 차오르며 화면을 채우고, 시각·이름·사람·버튼이 차례로 앉아요. 해제 버튼 둘레 숨결은 보일 때만 반복.', '해제하면 큰 시각이 줄어들어 결과 문장의 첫 단어가 돼요. 닫으면 색이 아래로 빠져요.'],
    together: ['How We Feel 친구 카드 패턴: 질감 사진 카드 + 세리프 이름 + 상태 단어.', '초대 요청 카드의 “미리 보기/나중에” 칩.', '응답 줄은 공개 멤버 것만.',
      '모션: 카드를 누르면 질감 사진이 상단 그룹 색 영역으로 펼쳐지고 그룹 이름이 제목 자리로 옮겨가요(View Transitions).', '“미리 보기”는 썸네일이 초대장 표지로 커지고, “나중에”는 카드가 물러나며 아래 카드가 올라와요.'],
    group: ['Runbuds 트랙을 “회차 60분” 시계로 재해석. 순위·메달·속도 비교 없음.', '멤버 카드: “민지 · 7:32 미뤘어요”식 에디토리얼 문장.', '비공개 멤버는 상태 대신 “현황 비공개”.', '반응·콕 칩은 점선 = 제안(PRD 밖).',
      '모션: 공개 멤버 응답이 들어오면 카드에 질감이 번지고 문장이 써지며, 트랙 핀은 같은 시간(0.8초·넘침 0)으로 동시에 자리를 찾아가요 — 빠르기·순서 비교 없음.', '비공개 멤버는 어떤 모션도 없어요. 왼쪽 “응답 도착 재생”으로 확인.'],
    invite: ['How We Feel 공유 안내처럼 굵은 제목 + 설명 3블록.', '링크 열기만으로 가입·울림 없음, 16+·Google은 가입 때.', '모션: 받은 초대 카드의 썸네일이 표지로 커지고, 뒤로 가면 다시 썸네일로 돌아가요.'],
    join: ['모든 알람 OFF로 시작, 켠 것만 참여.', '모션: 켠 알람 스위치만 손잡이가 미끄러져요. 가입 뒤 그룹 상세에 새 알람 행이 들어와요.'],
    history: ['How We Feel 체크인 기록처럼 날짜 + 이탤릭 시각 + 문장.', '본인 해제와 “그룹 명령 적용(본인 응답 아님)” 구분.', '모션: 방금 남은 기록은 위에서 내려앉고 상태 띠가 그어진 뒤 문장이 써져요.'],
    web: ['웹은 울리지 않음 배너 고정, 해제·스누즈 UI 없음.', '같은 세리프·단색 언어로 관리 화면 구성.', '웹 관리 화면은 원본과 같고 모션을 더하지 않았어요.']
  };

  function notes() {
    const cur = ui.view === 'web' ? 'web' : ui.ring ? 'ring' : ui.route.name;
    const list = NOTES[cur] || [];
    return h('aside', { class: 'v-notes', 'aria-label': '디자인 노트' },
      h('p', { class: 'v-notes-k' }, '디자인 노트'),
      h('h2', { class: 'v-notes-t' }, (JUMPS.find((j) => j[0] === cur) || [0, '알람 편집'])[1]),
      h('ul', null, list.map((t) => h('li', null, t))),
      h('p', { class: 'v-notes-f' }, '참고: Mobbin — How We Feel(Friends), Runbuds(트랙·챌린지). 패턴만 차용, 로고·일러스트·글꼴 복제 없음.'));
  }

  function stage() {
    if (ui.view === 'web') {
      return h('main', { class: 'stage stage-web' }, h('div', { class: 'fit' }, h('div', { class: 'browser', id: 'frame' }, window.LAWeb.render(api))));
    }
    return h('main', { class: 'stage' }, h('div', { class: 'fit' }, h('div', { class: 'device', id: 'frame' }, phone())));
  }

  function fit() {
    const fr = document.getElementById('frame'); if (!fr) return;
    const wrap = fr.parentElement, st = wrap.parentElement;
    if (ui.shot) { fr.style.transform = ''; wrap.style.width = ''; wrap.style.height = ''; return; }
    const w = fr.offsetWidth, hh = fr.offsetHeight;
    const pad = ui.view === 'web' ? 56 : 80;
    const k = Math.min(1, (st.clientWidth - pad) / w, (st.clientHeight - pad) / hh);
    fr.style.transform = 'scale(' + k + ')';
    wrap.style.width = w * k + 'px'; wrap.style.height = hh * k + 'px';
  }

  /* ---------- 렌더 ---------- */
  function render() {
    if (Mo.holding()) return; // View Transition이 이전 화면을 캡처하기 전 — 콜백이 최신 상태로 렌더한다
    const before = Ch.capture();
    L.save();
    const active = document.activeElement;
    const fk = active && active.getAttribute ? active.getAttribute('data-k') : null;
    const scrolls = {};
    document.querySelectorAll('[data-scroll]').forEach((el) => { scrolls[el.getAttribute('data-scroll')] = el.scrollTop; });
    document.documentElement.setAttribute('data-theme', ui.theme);
    document.documentElement.classList.toggle('shot', ui.shot);
    document.documentElement.style.setProperty('--vt-r', devRadius());
    const root = document.getElementById('viewer');
    root.replaceChildren(ui.shot ? stage() : h('div', { class: 'vw' }, sidebar(), stage(), notes()));
    if (!ui.resetScroll) document.querySelectorAll('[data-scroll]').forEach((el) => { const k = el.getAttribute('data-scroll'); if (scrolls[k] != null) el.scrollTop = scrolls[k]; });
    ui.resetScroll = false;
    let focused = false;
    if (ui.focusSheet) {
      ui.focusSheet = false;
      const box = root.querySelector('.ring, .sheet');
      const t = box && (box.querySelector('[data-autofocus]') || box.querySelector('button:not([disabled]), input, select'));
      if (t) { t.focus({ preventScroll: true }); focused = true; }
    }
    if (!focused && ui.focusTitle) {
      const t = root.querySelector('#frame [data-title]');
      if (t) { t.focus({ preventScroll: true }); focused = true; }
    }
    ui.focusTitle = false;
    if (!focused && fk) {
      const el = root.querySelector('[data-k="' + CSS.escape(fk) + '"]');
      if (el && !el.disabled) el.focus({ preventScroll: true });
    }
    fit();
    Ch.after(before);
  }

  /* 아직 그려 본 적 없는 화면의 “본 상태”를 미리 거둔다(첫 방문에서 갱신 연출이 잘못 나오지 않게, 이후 변화는 연출되게) */
  function primeMotion() {
    const keep = ui.histFilter;
    ui.histFilter = 'all';
    const els = [];
    try {
      els.push(scrToday().el, scrHistory().el);
      if (S().loggedIn) { els.push(scrTogether().el); S().groups.forEach((g) => els.push(scrGroup({ id: g.id }).el)); }
    } catch (e) { /* 시드가 비었으면 건너뜀 */ }
    ui.histFilter = keep;
    Ch.prime(els);
  }

  /* 시트·울림 화면 안에서 Tab 가두기, Esc로 시트 닫기 */
  document.addEventListener('keydown', (e) => {
    const box = document.querySelector('#frame .ring, #frame .sheet, #frame .drawer');
    if (e.key === 'Escape' && ui.sheet && !ui.ring) { e.preventDefault(); closeSheet(); return; }
    if (e.key === 'Escape' && ui.web.drawer && ui.view === 'web') { e.preventDefault(); ui.web.drawer = null; render(); return; }
    if (e.key !== 'Tab' || !box) return;
    const f = Array.from(box.querySelectorAll('button:not([disabled]), input:not([disabled]), select, [tabindex="0"]')).filter((x) => x.offsetParent !== null);
    if (!f.length) return;
    const first = f[0], last = f[f.length - 1];
    if (!box.contains(document.activeElement)) { e.preventDefault(); first.focus(); return; }
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  });
  window.addEventListener('resize', fit);

  /* 스누즈 시간이 지나면 다시 울림 */
  setInterval(() => {
    if (ui.ring) return;
    const a = S().alarms.find((x) => x.occ && x.occ.state === 'snoozed' && x.occ.snoozeUntil && x.occ.snoozeUntil <= Date.now());
    if (a) startRing(a.id, { keepOcc: true });
  }, 5000);

  /* 해시: #screen=today&theme=light&offline=1&lock=1&shot=1&seed=first */
  function applyHash() {
    const p = new URLSearchParams(location.hash.slice(1));
    if (p.get('seed') === 'first') L.reset('first');
    if (p.get('seed') === 'demo') L.reset('demo');
    if (p.has('theme')) ui.theme = p.get('theme') === 'light' ? 'light' : 'dark';
    if (p.has('offline')) S().online = p.get('offline') !== '1';
    if (p.has('lock')) ui.lockRing = p.get('lock') === '1';
    if (p.has('proposals')) ui.proposals = p.get('proposals') !== '0';
    if (p.has('motion')) { Mo.force = p.get('motion') === 'reduce'; Mo.applyClass(); }
    if (p.has('slow')) Mo.rate = p.get('slow') === '1' ? 0.25 : 1;
    ui.shot = p.get('shot') === '1';
    primeMotion();
    const scr = p.get('screen');
    if (scr) jump(scr); else render();
  }

  const api = { L, ui, render, toast, later, go, back, tab, jump, startRing, openSheet, closeSheet, josa, nameOf, login: () => doLogin(), replayOcc };
  window.LAC = api;
  Ch.init(api);
  window.addEventListener('hashchange', applyHash);
  applyHash();
})();
