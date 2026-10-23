/* 알람 앱 최종 시안 — 웹 관리 + 탭이 열려 있을 때만 울리는 보조 알람(PRD 개정 7, 울림 부분은 js/webring.js). 그룹 해제·스누즈 UI 없음.
   고정 배너는 “탭이 열려 있을 때만 보조로 울려요”(울리기 꺼짐·알림 차단·모바일 브라우저면 그에 맞는 문구).
   Notion 차용(시안 A 유리로 다시 그림): 일정 표 ⇄ 주간 캘린더 보기, 행 ‘열기’ → 오른쪽 사이드 피크(표는 계속 조작 가능), 그룹 사람별 역할 메뉴(설명 + 체크).
   Linear 차용: 사이드 피크·표·기기 목록의 기기별 적용 상태 아이콘. */
(function () {
  'use strict';
  const { h, icon, t, fmt, ui: UI } = LA;
  const W = (LA.web = {});
  const S = () => LA.store.s;
  const U = () => LA.store.ui;
  const rerender = () => LA.app.render();
  const save = () => LA.store.save();
  const toast = (m) => LA.mobile.toast(m);

  W.requireOnline = (key) => { if (S().online) return true; toast(t(key || 'web.offlineWrite')); return false; };

  W.render = function (phase) {
    const st = S(), ui = U();
    const host = h('div', { class: 'web skyhost', 'data-sky': LA.skyOf(phase), 'data-theme': LA.themeOf(phase) }, h('div', { class: 'sky', 'aria-hidden': 'true' }));
    host.append(W.banner());
    if (!st.loggedIn) {
      host.append(ui.webDel && ui.webDel.state === 'status' ? h('main', { class: 'web-main web-login' }, delStatus()) : loginView());
      return wrapWin(host, 'login');
    }
    const nav = h('nav', { class: 'web-nav', 'aria-label': t('web.menu') }, h('div', { class: 'logo' }, LA.logo(28), h('span', null, t('appName'))));
    [['schedules', 'alarm'], ['groups', 'users'], ['devices', 'phone'], ['account', 'user']].forEach(([k, ic]) => {
      nav.append(h('button', { 'aria-current': ui.webPage === k ? 'page' : null, 'data-k': 'wn-' + k, onclick: () => { ui.webPage = k; ui.webPeek = null; ui.webMenu = null; rerender(); } }, icon(ic, 22), t('web.nav.' + k)));
    });
    nav.append(h('div', { class: 'me' }, h('span', { class: 'avatar sm', 'aria-hidden': 'true' }, LA.loc(st.user.initial)),
      h('span', null, h('span', { class: 'me-n' }, LA.loc(st.user.name)), h('span', { class: 'muted me-e' }, st.user.email))));
    const main = h('main', { class: 'web-main', id: 'web-main' });
    const rb = replacedBand(); if (rb) main.append(rb); // 이 로그인으로 이전 브라우저가 로그아웃됨(개정 8, FR-031 — 로그인한 쪽 안내)
    W.bands().forEach((b) => main.append(b)); // 소리 잠김·스누즈 카운트다운·놓친 알람
    if (ui.webPage === 'groups') main.append(groupsPage());
    else if (ui.webPage === 'devices') main.append(devicesPage());
    else if (ui.webPage === 'account') main.append(accountPage());
    else main.append(schedulesPage());
    const body = h('div', { class: 'web-body' + (ui.webPeek && ui.webPage === 'schedules' ? ' has-peek' : '') }, main);
    if (ui.webPeek && ui.webPage === 'schedules') body.append(peek());
    host.append(nav, body);
    if (ui.webRinging) { // 웹 울림 대화상자가 가장 위(바깥을 눌러도 닫히지 않음, Esc 무시)
      nav.inert = true; body.inert = true;
      host.append(h('div', { class: 'scrim' }), W.ringDialog());
    } else if (ui.webDialog) {
      nav.inert = true; body.inert = true;
      host.append(h('div', { class: 'scrim', onclick: () => { ui.webDialog = null; ui.webPermPrompt = false; rerender(); } }), webDialog());
    }
    const nt = W.notif();
    if (nt) host.append(nt);
    if (ui.toast) host.append(h('div', { class: 'toast web-toast', role: 'status', 'aria-live': 'polite' }, ui.toast.msg));
    return wrapWin(host, ui.webPage);
  };
  function wrapWin(host, page) {
    return h('div', { class: 'webwin' }, h('div', { class: 'chrome', 'aria-hidden': 'true' }, h('i'), h('i'), h('i'), h('span', { class: 'url' }, 'larmu.app/' + page)), host);
  }
  /* 웹 로그인 = 웹 가입(개정 8): 만 16세 이상 확인 → Google → 계정이 없으면 여기서 만든다(POST /account/enroll → POST /sessions/web).
     웹 로그인은 플랜당 1개(무료) — 새 브라우저에서 로그인하면 이전 브라우저가 로그아웃되고(401 SESSION_REVOKED, reason REPLACED_BY_NEW_WEB_SESSION) 그 브라우저의 울림 등록도 풀린다 */
  function signIn(user, opts) {
    const st = S(), ui = U();
    // 웹 로그인 한도를 넘으면 서버가 먼저 로그인한 웹 세션을 철회하고, 응답 replaced[]{deviceName?, lastSeenAt?, wasRinging}(선택 필드, s1-verification 14.8)로 알려 준다
    const others = st.otherSessions || [];
    ui.webReplacedOthers = others.length ? { names: others.map((o) => o.deviceName).filter(Boolean), anon: others.some((o) => !o.deviceName), ringing: others.some((o) => o.wasRinging) } : null;
    st.otherSessions = [];
    st.loggedIn = true; st.onboarded = true; st.user = user;
    if (opts && opts.fresh) { st.groups = []; st.alarms = st.alarms.filter((a) => a.owner === 'local'); st.devices = st.devices.filter((d) => d.web); st.history = []; }
    ui.webOut = null; ui.webSignup = null; ui.webNewAccount = false;
    LA.model.flushRevokes(); save(); toast(t(opts && opts.fresh ? 'web.signup.done' : 'login.done'));
  }
  function loginView() {
    const ui = U();
    const ok = !!ui.webAge;
    if (ui.webSignup) return signupView();
    const out = ui.webOut === 'replaced' ? h('div', { class: 'note callout warn', role: 'status', 'data-k': 'wso' }, icon('alert', 20),
      h('div', null, h('b', null, t('web.sessionReplaced')), h('p', { class: 'muted small' }, t('wso.body', { n: LA.plan().webSessions })))) : null;
    return h('main', { class: 'web-main web-login' },
      h('div', { class: 'panel glass login-panel' }, LA.logo(40),
        h('h1', null, t('web.loginTitle')),
        out,
        h('p', { class: 'muted' }, t('web.loginBody')),
        out ? null : h('p', { class: 'muted small', 'data-k': 'wso-note' }, t('wso.loginNote', { n: LA.PLAN.webSessions })), // 로그인 전이라 계정 플랜을 모름 → 무료 값
        h('label', { class: 'checkrow' }, h('input', { type: 'checkbox', checked: ok, 'data-k': 'wl-age', onchange: (e) => { ui.webAge = e.target.checked; rerender(); } }), h('span', null, t('web.age'))),
      h('button', { class: 'btn btn-primary btn-lg btn-block', disabled: !ok, 'data-k': 'wl-google',
          onclick: () => {
            if (!W.requireOnline()) return;
            if (ui.webNewAccount) { ui.webSignup = { name: LA.loc({ ko: '김지민', en: 'Jimin Kim' }) }; rerender(); return; } // 이 Google 계정으로 만든 계정이 없음 → 가입 단계(아직 아무것도 만들지 않음)
            signIn({ id: 'demo-account', name: LA.ME, email: 'ji•••@gmail.com', initial: { ko: '지', en: 'J' } });
          } }, t('web.google')),
        h('p', { class: 'muted small' }, t('web.googleNote'))));
  }
  /* 로그인한 브라우저(B) 쪽 안내: 이전 브라우저(이름)가 로그아웃됐고, 울리고 있었으면 보조 울림도 꺼졌다고 알린다 */
  function replacedBand() { // 이름이 없으면 “다른 브라우저”
    const ui = U(), r = ui.webReplacedOthers;
    if (!r) return null;
    return h('div', { class: 'note glass wband', role: 'status', 'data-k': 'wso-replaced' }, icon('alert', 20),
      h('div', { class: 'grow' }, h('b', null, r.anon || !r.names.length ? t('wso.replacedAnon') : t('wso.replaced', { name: r.names.join(', ') })), r.ringing ? h('span', null, ' ', t('wso.replacedRinger')) : null),
      h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'wso-replaced-ok', onclick: () => { ui.webReplacedOthers = null; rerender(); } }, t('common.ok')));
  }
  /* 웹 가입: 이름은 Google 이름을 기본값으로(서버 규칙 1~40자), 만들기 전에는 서버에 아무것도 보내지 않는다. 시작 플랜은 무료 */
  function signupView() {
    const ui = U(), d = ui.webSignup;
    const fid = 'wsg-name';
    return h('main', { class: 'web-main web-login' },
      h('section', { class: 'panel glass login-panel', 'aria-labelledby': 'wsg-t', 'data-k': 'wsg' }, LA.logo(40),
        h('h1', { id: 'wsg-t' }, t('web.signup.title')),
        h('p', { class: 'muted' }, t('web.signup.body')),
        h('label', { class: 'lbl', for: fid }, t('inv.display')),
        h('input', { class: 'field', id: fid, autocomplete: 'name', value: d.name, placeholder: t('inv.displayPh'), maxlength: 40, 'aria-describedby': 'wsg-hint' + (d.err ? ' wsg-err' : ''), 'aria-invalid': d.err ? 'true' : null, 'data-k': 'wsg-name',
          oninput: (e) => { d.name = e.target.value; d.err = false; } }),
        d.err ? h('p', { class: 'small warn-ink', id: 'wsg-err', role: 'alert' }, t('inv.needName')) : null,
        h('p', { class: 'muted small', id: 'wsg-hint' }, t('gn.displayHint')),
        h('p', { class: 'muted small', 'data-k': 'wsg-plan' }, t('plan.freeLine', { devices: LA.plan().alarmDevices, ringers: LA.plan().webRingers, sessions: LA.plan().webSessions })),
        h('p', { class: 'muted small' }, t('web.signup.policy')),
        h('div', { class: 'dl-acts' },
          h('button', { class: 'btn btn-glass', 'data-k': 'wsg-cancel', onclick: () => { ui.webSignup = null; rerender(); } }, t('common.cancel')),
          h('button', { class: 'btn btn-primary', 'data-k': 'wsg-create', onclick: () => {
            const name = (d.name || '').trim();
            if (!name) { d.err = true; rerender(); const f = document.getElementById(fid); if (f) f.focus(); return; }
            if (!W.requireOnline()) return;
            signIn({ id: 'new-account', name: { ko: name, en: name }, email: 'mi•••@gmail.com', initial: { ko: name.slice(0, 1), en: name.slice(0, 1).toUpperCase() } }, { fresh: true });
          } }, t('web.signup.create')))));
  }
  /* 시연: 다른 브라우저에서 같은 계정으로 로그인함 → 이 브라우저는 로그아웃(울림 등록도 풀림) */
  W.demoReplaced = function () {
    const st = S(), ui = U();
    W.clearRing();
    if (st.webRing) st.webRing.on = false;
    st.loggedIn = false; ui.webOut = 'replaced'; ui.webAge = false; ui.webDialog = null; ui.webPeek = null;
    save(); rerender();
  };

  /* ---------- 일정: 표 ⇄ 캘린더 + 사이드 피크 ---------- */
  function schedulesPage() {
    const st = S(), ui = U();
    const frag = h('div');
    frag.append(h('div', { class: 'web-head' },
      h('div', null, h('h1', { id: 'web-title', tabindex: '-1' }, t('web.sched')), h('p', null, t('web.schedSub', { zone: fmt.zoneLong(LA.TZ), fmtName: t(LA.h12() ? 'set.h12' : 'set.h24') }))),
      h('div', { class: 'head-acts' },
        UI.seg(t('web.viewLabel'), [{ v: 'table', label: t('web.viewTable') }, { v: 'calendar', label: t('web.viewCal') }], ui.webView, (v) => { ui.webView = v; rerender(); }, 'wview'),
        h('button', { class: 'btn btn-primary', 'data-k': 'w-new', onclick: () => openPeek('new') }, icon('plus', 20), t('web.newPersonal')))));
    const rows = st.alarms.filter((a) => a.owner !== 'local');
    const locals = st.alarms.length - rows.length;
    frag.append(h('section', { class: 'panel glass', 'aria-labelledby': 'web-title' }, ui.webView === 'calendar' ? calendar(rows) : table(rows),
      locals ? h('p', { class: 'muted small hint' }, t('web.localHidden', { n: locals })) : null));
    frag.append(h('div', { class: 'web-cols2' },
      h('section', { class: 'panel glass' }, h('h2', null, t('web.can')), h('ul', { class: 'rules' }, ['1', '2', '3'].map((k) => h('li', null, t('web.can' + k)))),
        h('h2', { class: 'mt' }, t('web.cannot')), h('ul', { class: 'rules' }, ['1', '2'].map((k) => h('li', null, t('web.cannot' + k))))),
      h('section', { class: 'panel glass' }, h('h2', null, t('st.legend')), ['queued', 'saved', 'delivered', 'applied', 'failed'].map((k) => h('div', { class: 'lg-row' }, UI.statusIcon(k, { label: false }), h('b', null, t('st.' + k)), h('span', { class: 'muted small' }, t('st.d.' + k)))),
        h('p', { class: 'muted small mt' }, t('st.notRingLong')))));
    return frag;
  }
  function table(rows) {
    const ui = U();
    const tbl = h('table', { class: 'tbl' }, h('thead', null, h('tr', null, ['time', 'name', 'next', 'apply', 'onJoin', 'open'].map((k) => h('th', { scope: 'col' }, k === 'open' ? h('span', { class: 'sr-only' }, t('web.col.open')) : t('web.col.' + k))))));
    const tb = h('tbody');
    rows.forEach((a) => {
      const g = a.kind === 'group' ? LA.group(a.groupId) : null;
      const o = LA.armed(a) ? LA.nextOcc(a) : null;
      const sum = LA.applySummary(a);
      const sel = ui.webPeek && ui.webPeek.id === a.id;
      tb.append(h('tr', { class: (sel ? 'sel ' : '') + (LA.armed(a) ? '' : 'dim') },
        h('td', null, UI.bigTime(a.hour, a.minute), a.tz !== LA.TZ ? h('div', { class: 'sub' }, fmt.zone(a.tz)) : null),
        h('td', null, h('div', { class: 'nm' }, LA.mobile.alarmName(a)), h('div', { class: 'sub' }, (g ? t('badge.groupOf', { name: LA.loc(g.name) }) + ' · ' + t('role.' + g.role) : t('badge.personal')) + ' · ' + fmt.days(a.days))),
        h('td', null, o ? h('span', { class: 'num' }, fmt.date(o.ms) + ' ' + fmt.msTime(o.ms)) : h('span', { class: 'muted' }, a.enabled ? t('badge.notJoined') : t('badge.off'))),
        h('td', null, UI.statusLine(sum, sum === 'applied' ? 'rev ' + a.revision : null, 'wt-' + a.id)),
        h('td', null, UI.sw(g ? a.participating : a.enabled, LA.mobile.alarmName(a) + ' ' + t(g ? 'sw.join' : 'sw.on'), (v) => {
          if (!W.requireOnline()) return;
          if (g) { a.participating = v; if (!v) LA.mobile.optOutRevoke(a); } else a.enabled = v;
          pend(a); toast(t(v ? (g ? 'web.joinOn' : 'web.on') : (g ? 'web.joinOff' : 'web.off')));
        }, { k: 'wsw-' + a.id, disabled: g && !a.enabled })),
        h('td', { class: 'end' }, h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'wopen-' + a.id, 'aria-label': t('web.openA11y', { name: LA.mobile.alarmName(a) }), onclick: () => openPeek(a.id) }, icon('peek', 18), t('web.open')))));
    });
    tbl.append(tb);
    return h('div', { class: 'tbl-wrap' }, tbl);
  }
  /* 주간 캘린더: 서버가 계산한 회차를 이 브라우저 표시 시간대(서울)의 날짜에 놓는다(다른 시간대 알람은 날짜가 넘어갈 수 있음) */
  function calendar(rows) {
    const ui = U();
    const now = LA.nowMs();
    const z = LA.zoned(LA.TZ, now);
    const back = (z.dow - fmt.weekOrder()[0] + 7) % 7; // 주 시작 요일 설정(지역 기본 또는 직접)
    const days = [];
    for (let i = 0; i < 7; i++) { const dt = new Date(Date.UTC(z.y, z.m - 1, z.d - back + i)); days.push({ y: dt.getUTCFullYear(), m: dt.getUTCMonth() + 1, d: dt.getUTCDate(), dow: dt.getUTCDay() }); }
    const start = LA.wallToUtc(LA.TZ, days[0].y, days[0].m, days[0].d, 0, 0).ms;
    const end = start + 7 * 86400000;
    const ev = days.map(() => []);
    rows.forEach((a) => {
      const active = LA.armed(a);
      if (!active && !ui.webCalOff) return;
      // 이번 주 전체를 보이기 위해 주 시작 시점부터 계산
      const saved = LA.clockOffset;
      LA.clockOffset = start - Date.now() - 1;
      const occs = LA.nextOccs(Object.assign({}, a, { occ: null }), 12);
      LA.clockOffset = saved;
      occs.filter((o) => o.ms >= start && o.ms < end).forEach((o) => {
        const lz = LA.zoned(LA.TZ, o.ms);
        const idx = days.findIndex((d) => d.d === lz.d && d.m === lz.m);
        if (idx >= 0) ev[idx].push({ a, ms: o.ms, h: lz.h, mi: lz.mi, past: o.ms < now });
      });
    });
    const grid = h('div', { class: 'wcal', role: 'table', 'aria-label': t('web.calA11y') });
    const head = h('div', { class: 'wcal-row', role: 'row' });
    days.forEach((d) => {
      const today = d.d === z.d && d.m === z.m;
      head.append(h('div', { class: 'wcal-dh' + (today ? ' today' : ''), role: 'columnheader' }, h('span', { class: 'w' }, fmt.dow(d.dow)), h('span', { class: 'n num' }, String(d.d))));
    });
    const bodyRow = h('div', { class: 'wcal-row body', role: 'row' });
    days.forEach((d, i) => {
      const today = d.d === z.d && d.m === z.m;
      const col = h('div', { class: 'wcal-col' + (today ? ' today' : ''), role: 'cell' });
      ev[i].sort((x, y) => x.ms - y.ms).forEach((e) => {
        const g = e.a.kind === 'group' ? LA.group(e.a.groupId) : null;
        col.append(h('button', { class: 'ev' + (LA.armed(e.a) ? '' : ' off') + (e.past ? ' past' : '') + (g ? ' grp' : ''), 'data-k': 'wev-' + e.a.id + '-' + i,
          'aria-label': fmt.dowFull(d.dow) + ' ' + fmt.time(e.h, e.mi) + ' ' + LA.mobile.alarmName(e.a) + (g ? ', ' + LA.loc(g.name) : ''), onclick: () => openPeek(e.a.id) },
        h('span', { class: 'ev-t thin num' }, fmt.time(e.h, e.mi)), h('span', { class: 'ev-n' }, LA.mobile.alarmName(e.a)),
        e.a.tz !== LA.TZ ? h('span', { class: 'ev-z' }, fmt.zone(e.a.tz) + ' ' + fmt.time(e.a.hour, e.a.minute)) : null));
      });
      if (!ev[i].length) col.append(h('span', { class: 'ev-empty', 'aria-hidden': 'true' }, '·'));
      bodyRow.append(col);
    });
    grid.append(head, bodyRow);
    return h('div', null,
      h('div', { class: 'wcal-top' }, h('strong', null, t('web.weekOf', { from: fmt.mdDow(start), to: fmt.mdDow(end - 1) })),
        h('label', { class: 'checkrow small' }, h('input', { type: 'checkbox', checked: !!ui.webCalOff, 'data-k': 'wcal-off', onchange: (e) => { ui.webCalOff = e.target.checked; rerender(); } }), h('span', null, t('web.showOff')))),
      grid, h('p', { class: 'muted small hint' }, t('web.calNote', { zone: fmt.zone(LA.TZ) })));
  }
  function openPeek(id) {
    const ui = U();
    if (id === 'new') ui.webPeek = { id: null, d: { hour: 7, minute: 0, name: '', days: [1, 2, 3, 4, 5], tz: S().settings.tz } };
    else { const a = LA.alarm(id); ui.webPeek = { id, d: { hour: a.hour, minute: a.minute, name: LA.loc(a.name), days: a.days.slice(), tz: a.tz }, baseRev: a.revision, baseDef: LA.mobile.defPick(a) }; }
    ui.webPeek.orig = JSON.stringify(ui.webPeek.d);
    rerender();
    const p = document.querySelector('.peek h2'); if (p) p.focus({ preventScroll: true });
  }
  W.openPeek = openPeek;
  function peek() {
    const ui = U(), pk = ui.webPeek, d = pk.d;
    const a = pk.id ? LA.alarm(pk.id) : null;
    if (pk.id && !a) { ui.webPeek = null; return null; }
    const canDef = !a || LA.canEditDef(a);
    const dirty = JSON.stringify(d) !== pk.orig;
    const g = a && a.kind === 'group' ? LA.group(a.groupId) : null;
    const opt = (n, step, sel) => { const out = []; for (let i = 0; i < n; i += step) out.push(h('option', { value: String(i), selected: i === sel }, LA.pad(i))); return out; };
    const prop = (ic, label, val) => h('div', { class: 'prop' }, h('span', { class: 'pk' }, icon(ic, 18), label), h('div', { class: 'pv' }, val));
    const panel = h('aside', { class: 'peek glass', role: 'region', 'aria-label': t('web.peekA11y') });
    panel.append(h('div', { class: 'peek-top' }, h('span', { class: 'muted small' }, a ? (g ? LA.loc(g.name) : t('badge.personal')) + ' · rev ' + a.revision : t('web.newPersonal')),
      h('button', { class: 'icon-btn', 'aria-label': t('web.peekClose'), 'data-k': 'peek-close', onclick: () => { ui.webPeek = null; rerender(); } }, icon('close'))));
    panel.append(h('h2', { tabindex: '-1', class: 'peek-title' }, d.name || t('alarm.default')));
    const timeVal = canDef ? h('div', { class: 'peek-time' },
      h('select', { class: 'field sm', 'aria-label': t('edit.unit.h'), 'data-k': 'pk-h', onchange: (e) => { d.hour = +e.target.value; rerender(); } }, opt(24, 1, d.hour)), h('span', { class: 'colon' }, ':'),
      h('select', { class: 'field sm', 'aria-label': t('edit.unit.m'), 'data-k': 'pk-m', onchange: (e) => { d.minute = +e.target.value; rerender(); } }, opt(60, 5, d.minute - (d.minute % 5))),
      h('span', { class: 'muted small' }, fmt.time(d.hour, d.minute)))
      : UI.bigTime(d.hour, d.minute);
    panel.append(prop('clock', t('web.p.time'), timeVal));
    const days = h('div', { class: 'days sm', role: 'group', 'aria-label': t('edit.repeatDays') });
    fmt.weekOrder().forEach((i) => { const on = d.days.indexOf(i) >= 0;
      days.append(h('button', { class: 'day', 'aria-pressed': on ? 'true' : 'false', 'aria-label': fmt.dowFull(i), 'data-k': 'pk-d' + i, disabled: !canDef, onclick: () => { d.days = on ? d.days.filter((x) => x !== i) : d.days.concat(i); rerender(); } }, fmt.dow(i))); });
    panel.append(prop('calendar', t('web.p.repeat'), days));
    panel.append(prop('edit', t('edit.name'), canDef ? h('input', { class: 'field sm', 'data-k': 'pk-name', maxlength: '40', value: d.name, placeholder: t('edit.namePh'), 'aria-label': t('edit.name'), autocomplete: 'off',
      oninput: (e) => { d.name = e.target.value; const tt = document.querySelector('.peek-title'); if (tt) tt.textContent = d.name || t('alarm.default'); const bar = document.querySelector('.peek-save'); if (bar) bar.hidden = JSON.stringify(d) === pk.orig; } }) : d.name));
    panel.append(prop('tz', t('edit.tz'), canDef ? h('select', { class: 'field sm', 'data-k': 'pk-tz', 'aria-label': t('edit.tz'), onchange: (e) => { d.tz = e.target.value; rerender(); } },
      ['Asia/Seoul', 'America/Los_Angeles', 'Europe/London', 'Asia/Kolkata', 'Australia/Adelaide'].map((z) => h('option', { value: z, selected: z === d.tz }, fmt.zone(z) + ' · ' + fmt.utcOffset(z)))) : fmt.zoneLong(d.tz)));
    if (!canDef) panel.append(h('p', { class: 'muted small lock-line' }, icon('lock', 16), t('web.onlyAdmin')));
    if (a) {
      panel.append(prop('users', t(g ? 'sw.join' : 'sw.on'), UI.sw(g ? a.participating : a.enabled, LA.mobile.alarmName(a) + ' ' + t(g ? 'sw.join' : 'sw.on'), (v) => { if (!W.requireOnline()) return; if (g) { a.participating = v; if (!v) LA.mobile.optOutRevoke(a); } else a.enabled = v; pend(a); }, { k: 'pk-on' })));
      const rr = W.peekRingRow(a, prop); // 알람별 이 브라우저에서 울리기(브라우저 로컬)
      if (rr) panel.append(rr);
      if (g) { // 범위·원격 받기: 읽기 전용, 끄기(철회)만 웹에서 — 켜기는 Android 앱의 위험 설명 2단계(2026-10-22 결정 D9)
        panel.append(prop('shield', t('scope.dismiss'), h('span', null, LA.mobile.scopeLabel(a.dismissScope))), prop('shield', t('scope.snooze'), h('span', null, LA.mobile.scopeLabel(a.snoozeScope))));
        [['dismiss', 'allowRemoteDismiss'], ['snooze', 'allowRemoteSnooze']].forEach(([type, key]) => {
          const what = t('act.' + type);
          panel.append(prop('users', t('web.p.remoteOf', { what }), a[key]
            ? h('span', { class: 'pv-row' }, h('span', null, t('web.p.allowed')), h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'pk-revoke-' + type, 'aria-label': t('web.revokeA11y', { what }), onclick: () => revokeWeb(a, type) }, t('web.revoke')))
            : h('span', null, t('web.p.remoteNone') + ' · ' + t('web.onInApp'))));
        });
        panel.append(h('p', { class: 'muted small lock-line' }, icon('phone', 16), t('web.appOnly')));
      }
    }
    const occs = LA.nextOccs(Object.assign({ occ: null }, a || {}, d, { occ: null }), 3);
    panel.append(h('h3', null, t('web.p.next')), h('div', { class: 'occ-mini' }, occs.map((o) => h('div', { class: 'occ-row' }, h('span', { class: 'num' }, fmt.date(o.ms) + ' ' + fmt.msTime(o.ms)), h('span', { class: 'r' }, fmt.remain(o.ms))))),
      h('p', { class: 'muted small' }, t('web.serverCalc')));
    if (a) {
      const dt = h('table', { class: 'tbl mini' }, h('thead', null, h('tr', null, h('th', { scope: 'col' }, t('web.col.device')), h('th', { scope: 'col' }, t('web.col.apply')), h('th', { scope: 'col' }, h('span', { class: 'sr-only' }, t('st.resend'))))));
      const tb = h('tbody');
      LA.alarmDevices(a).forEach((x) => {
        const state = LA.applyOf(a, x);
        tb.append(h('tr', null, h('td', null, x.name), h('td', null, UI.statusLine(state, state === 'applied' ? 'rev ' + a.revision : null, 'pk-' + a.id + '-' + x.id)),
          h('td', { class: 'end' }, state === 'failed' ? h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'pk-resend-' + x.id, onclick: () => { if (!W.requireOnline()) return; a.apply[x.id] = 'saved'; save(); rerender(); setTimeout(() => { if (!S().online || LA.alarm(a.id) !== a) return; a.apply[x.id] = 'delivered'; rerender(); }, 800); setTimeout(() => { if (!S().online || LA.alarm(a.id) !== a) return; a.apply[x.id] = 'applied'; save(); rerender(); }, 1700); } }, t('st.resend')) : null)));
      });
      dt.append(tb);
      panel.append(h('h3', null, t('web.p.devices')), dt, h('p', { class: 'muted small' }, t('st.notRingLong')));
    }
    panel.append(h('div', { class: 'peek-save', hidden: !dirty }, h('span', { class: 'small', role: S().online ? null : 'status' }, !S().online ? t('web.offlineSave') : a ? t('web.saveHint', { rev: a.revision + 1 }) : t('web.saveHintNew')),
      h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'pk-cancel', onclick: () => { pk.d = JSON.parse(pk.orig); rerender(); } }, t('common.cancel')),
      h('button', { class: 'btn btn-primary btn-sm', 'data-k': 'pk-save', onclick: savePeek }, t('common.save'))));
    return panel;
  }
  function savePeek() {
    const st = S(), ui = U(), pk = ui.webPeek, d = pk.d;
    if (!W.requireOnline('web.offlineSave')) return;
    const M = LA.mobile, D = LA.model;
    let a;
    if (pk.id) {
      a = LA.alarm(pk.id);
      const pending = D.pending(pk.baseDef, pk.baseRev, d);
      const cf = M.definitionConflict(a, pending);
      if (cf) { ui.webDialog = Object.assign({ kind: 'conflict' }, cf); rerender(); return; }
      D.commitDef(a, pending);
    }
    else { a = LA.newAlarm({ hour: d.hour, minute: d.minute, name: d.name, days: d.days.slice(), tz: d.tz, owner: 'account' }); st.alarms.push(a); }
    pk.id = a.id; pk.d = { hour: a.hour, minute: a.minute, name: LA.loc(a.name), days: a.days.slice(), tz: a.tz }; pk.orig = JSON.stringify(pk.d); pk.baseRev = a.revision; pk.baseDef = LA.mobile.defPick(a);
    LA.mobile.markSync(a); save(); rerender();
    toast(t('web.savedToast'));
  }
  function pend(a) { LA.mobile.markSync(a); save(); rerender(); }
  /* 웹 철회: 온라인 전용(웹은 오프라인 원장이 없음). 서버가 수락하면 내 기기에 CONSENT_CHANGED로 알린다 */
  function revokeWeb(a, type) {
    if (!W.requireOnline()) return;
    const n = LA.mobile.revokeConsent(a, type);
    toast(t('web.revokedToast', { what: t('act.' + type), n }));
  }

  /* ---------- 그룹: 현황(조회 전용) · 멤버와 권한 · 알람 ---------- */
  function groupsPage() {
    const st = S(), ui = U();
    const g = LA.group(ui.webGroup) || st.groups[0];
    const frag = h('div');
    frag.append(h('div', { class: 'web-head' }, h('div', null, h('h1', { id: 'web-title', tabindex: '-1' }, t('web.groups')), h('p', null, t('web.groupsSub')))));
    if (!g) { frag.append(h('p', { class: 'muted' }, t('web.noGroups'))); return frag; }
    const pick = h('div', { class: 'gpick' });
    st.groups.forEach((x) => pick.append(h('button', { class: 'gcard glass', 'aria-current': x.id === g.id ? 'true' : null, 'data-k': 'wg-' + x.id, onclick: () => { ui.webGroup = x.id; ui.webMenu = null; rerender(); } },
      h('span', { class: 'top' }, UI.orb(x.orb, 44), h('span', { class: 'gtxt' }, h('span', { class: 'nm' }, LA.loc(x.name)), h('span', { class: 'sub' }, t('tg.membersRole', { n: x.members.length, role: t('role.' + x.role) })))))));
    const TABS = ['status', 'members', 'alarms'];
    const pickTab = (k) => { ui.webTab = k; ui.webMenu = null; rerender(); };
    const tabs = h('div', { class: 'wtabs', role: 'tablist', 'aria-label': t('web.groupTabs'), onkeydown: (e) => {
      const items = Array.from(tabs.querySelectorAll('[role=tab]'));
      const i = items.indexOf(document.activeElement);
      if (i < 0) return;
      const rtl = getComputedStyle(tabs).direction === 'rtl' ? -1 : 1;
      let j = null;
      if (e.key === 'ArrowRight') j = i + rtl; else if (e.key === 'ArrowLeft') j = i - rtl;
      else if (e.key === 'Home') j = 0; else if (e.key === 'End') j = items.length - 1;
      else if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); pickTab(TABS[i]); return; }
      if (j == null) return;
      e.preventDefault();
      items[(j + items.length) % items.length].focus();
    } });
    TABS.forEach((k) => tabs.append(h('button', { role: 'tab', id: 'wgt-tab-' + k, 'aria-controls': 'wgt-panel', 'aria-selected': ui.webTab === k ? 'true' : 'false', 'data-k': 'wgt-' + k, tabindex: ui.webTab === k ? '0' : '-1',
      onclick: () => pickTab(k) }, t('web.gt.' + k))));
    const panel = h('section', { class: 'panel glass', role: 'tabpanel', id: 'wgt-panel', 'aria-labelledby': 'wgt-tab-' + (TABS.indexOf(ui.webTab) >= 0 ? ui.webTab : 'status'), tabindex: '0' });
    if (ui.webTab === 'members') panel.append(membersTab(g));
    else if (ui.webTab === 'alarms') panel.append(alarmsTab(g));
    else panel.append(statusTab(g));
    const notice = g.ownerNotice && g.role === 'owner' ? h('div', { class: 'note callout', role: 'status', 'data-k': 'wg-owner-new' }, icon('crown', 20),
      h('div', null, h('b', null, t('own.newB') + ' '), g.ownerNotice.from ? t('own.newBody', { name: LA.loc(g.ownerNotice.from) }) : t('own.newBodyAnon'),
        h('div', { class: 'note-acts' }, h('button', { class: 'btn btn-glass btn-sm', 'data-k': 'wg-owner-give', onclick: () => { ui.webTab = 'members'; rerender(); } }, t('own.handOn')),
          h('button', { class: 'btn btn-text btn-sm', 'data-k': 'wg-owner-ok', onclick: () => { g.ownerNotice = null; save(); rerender(); } }, t('common.ok'))))) : null;
    frag.append(h('div', { class: 'web-gcols' }, pick, h('div', null, h('div', { class: 'wg-head' }, UI.orb(g.orb, 48), h('div', null, h('h2', null, LA.loc(g.name)), h('p', { class: 'muted small' }, t('tg.membersRole', { n: g.members.length, role: t('role.' + g.role) })))), notice, tabs, panel)));
    return frag;
  }
  function statusTab(g) {
    const st = S();
    const occ = st.groupOcc[g.id];
    const out = h('div');
    if (!occ) { out.append(h('p', { class: 'muted' }, t('web.noOcc'))); return out; }
    const a = LA.alarm(occ.alarmId);
    const upd = LA.publicUpdated(g, occ);
    out.append(h('h2', null, (a ? LA.mobile.alarmName(a) : t('alarm.default')) + ' · ' + t('grp.occOf', { day: fmt.date(occ.occMs), time: fmt.msTime(occ.occMs) })),
      h('p', { class: 'muted small' }, (upd ? t('grp.updated', { time: fmt.msTime(upd) }) : t('grp.noPublic')) + ' · ' + t('web.readOnly')));
    const others = g.members.filter((m) => m.id !== 'me');
    const shown = (g.shareResponse ? g.members.filter((m) => m.id === 'me') : []).concat(others.filter((m) => m.share));
    shown.forEach((m) => {
      const [t1, t2] = LA.mobile.respLabel(g, occ.responses[m.id]);
      out.append(h('div', { class: 'resp' }, UI.orb(g.orb, 36, LA.loc(m.ini)), h('div', { class: 'grow' }, h('div', { class: 't1' }, LA.loc(m.name) + (m.id === 'me' ? ' ' + t('common.meTag') : '')), h('div', { class: 't2' }, t('role.' + m.role))), h('div', { class: 'st' }, t1, t2 ? h('small', null, t2) : null)));
    });
    const hidden = others.filter((m) => !m.share).length;
    if (hidden) out.append(h('div', { class: 'resp private' }, h('span', { class: 'lockcircle', 'aria-hidden': 'true' }, icon('lock', 18)), h('div', { class: 'grow' }, h('div', { class: 't1' }, t('grp.hidden', { n: hidden })))));
    out.append(h('p', { class: 'muted small mt' }, t('web.noActions')));
    return out;
  }
  function membersTab(g) {
    const ui = U();
    const owner = g.role === 'owner';
    const out = h('div');
    out.append(h('div', { class: 'note callout' }, icon('shield', 20), h('span', null, h('b', null, t('mem.calloutB')), t('mem.callout'))));
    const tbl = h('table', { class: 'tbl' }, h('thead', null, h('tr', null, ['member', 'role', 'joined'].map((k) => h('th', { scope: 'col' }, t('web.mc.' + k))))));
    const tb = h('tbody');
    const al = S().alarms.filter((a) => a.groupId === g.id);
    g.members.forEach((m) => {
      const menuOpen = ui.webMenu && ui.webMenu.mid === m.id && ui.webMenu.gid === g.id;
      let roleCell;
      if (owner && m.id !== 'me') {
        roleCell = h('div', { class: 'menu-anchor' }, h('button', { class: 'btn btn-glass btn-sm', 'aria-haspopup': 'menu', 'aria-expanded': menuOpen ? 'true' : 'false', 'data-k': 'wrole-' + m.id,
          'aria-label': t('mem.changeRole', { name: LA.loc(m.name), role: t('role.' + m.role) }), onclick: () => { ui.webMenu = menuOpen ? null : { gid: g.id, mid: m.id }; rerender(); } }, t('role.' + m.role), icon('chevDown', 16)),
        menuOpen ? roleMenu(g, m) : null);
      } else roleCell = h('span', null, t('role.' + m.role));
      tb.append(h('tr', null, h('td', null, h('div', { class: 'mcell' }, UI.orb(g.orb, 30, LA.loc(m.ini)), h('span', null, LA.loc(m.name) + (m.id === 'me' ? ' ' + t('common.meTag') : '')))),
        h('td', null, roleCell), h('td', { class: 'num' }, m.id === 'me' ? String(al.filter((a) => a.participating).length) + '/' + al.length : '—')));
    });
    tbl.append(tb);
    out.append(h('div', { class: 'tbl-wrap' }, tbl), h('p', { class: 'muted small mt' }, owner ? t('mem.ownerNote') : t('mem.memberNote')), h('p', { class: 'muted small' }, t('web.joinPrivate')));
    return out;
  }
  function roleMenu(g, m) {
    const ui = U();
    const menu = h('div', { class: 'role-menu glass', role: 'menu', 'aria-label': t('role.title', { name: LA.loc(m.name) }),
      onkeydown: (e) => {
        const items = Array.from(menu.querySelectorAll('[role=menuitemradio]'));
        const i = items.indexOf(document.activeElement);
        if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); items[(i + (e.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length].focus(); }
        if (e.key === 'Escape') { e.stopPropagation(); ui.webMenu = null; rerender(); const b = document.querySelector('[data-k="wrole-' + m.id + '"]'); if (b) b.focus(); }
      } });
    ['owner', 'admin', 'member'].forEach((r) => menu.append(h('button', { role: 'menuitemradio', 'aria-checked': m.role === r ? 'true' : 'false', 'data-k': 'wrm-' + r, class: 'rm-item',
      onclick: () => {
        if (!W.requireOnline()) return;
        ui.webMenu = null;
        if (r === m.role) { rerender(); return; }
        if (r === 'owner') { ui.webDialog = { kind: 'transfer', gid: g.id, mid: m.id }; rerender(); return; }
        m.role = r; save(); rerender(); toast(t('role.changed', { name: LA.loc(m.name), role: t('role.' + r) }));
      } }, h('span', { class: 'rm-t' }, t('role.' + r), m.role === r ? icon('check', 18) : null), h('span', { class: 'rm-d' }, t('role.desc.' + r)))));
    menu.append(h('p', { class: 'rm-note' }, t('mem.calloutShort')));
    setTimeout(() => { const f = menu.querySelector('[aria-checked="true"]'); if (f && menu.isConnected) f.focus(); }, 0);
    return menu;
  }
  function alarmsTab(g) {
    const out = h('div');
    S().alarms.filter((a) => a.groupId === g.id).forEach((a) => out.append(h('div', { class: 'resp' },
      UI.bigTime(a.hour, a.minute, { class: 'tm thin tm-row' }),
      h('div', { class: 'grow' }, h('div', { class: 't1' }, LA.mobile.alarmName(a)), h('div', { class: 't2' }, fmt.days(a.days))),
      UI.statusLine(LA.applySummary(a), null, 'wga-' + a.id),
      UI.sw(a.participating, LA.mobile.alarmName(a) + ' ' + t('sw.join'), (v) => { if (!W.requireOnline()) return; a.participating = v; const r = v ? 0 : LA.mobile.optOutRevoke(a); pend(a); toast(t(v ? 'web.joinOn' : r ? 'web.joinOffRevoked' : 'web.joinOff')); }, { k: 'wgs-' + a.id }))));
    out.append(h('div', { class: 'opt mt' }, h('div', { class: 'grow' }, h('div', { class: 't1' }, t('share.toggle')), h('div', { class: 't2' }, t('share.toggleSub'))),
      UI.sw(g.shareResponse, t('share.toggle'), (v) => {
        if (!W.requireOnline()) return;
        if (v) { U().webDialog = { kind: 'share', gid: g.id }; rerender(); return; } // 켜기는 앱과 같은 설명을 거친다
        g.shareResponse = false; const me = g.members.find((m) => m.id === 'me'); if (me) me.share = false; save(); rerender(); toast(t('share.offToast'));
      }, { k: 'wg-share' })));
    return out;
  }
  function webDialog() {
    const ui = U(), d = ui.webDialog;
    const close = () => { ui.webDialog = null; rerender(); };
    if (d.kind === 'ringSetup') return W.setupDialog(d);
    if (d.kind === 'transfer') {
      const g = LA.group(d.gid), m = g.members.find((x) => x.id === d.mid);
      return h('div', { class: 'wdialog glass', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'wd-t' },
        h('h2', { id: 'wd-t' }, t('own.transferTo', { name: LA.loc(m.name) })), h('p', null, t('own.transferToBody', { name: LA.loc(m.name) })),
        h('div', { class: 'dl-acts' }, h('button', { class: 'btn btn-glass', 'data-k': 'wd-no', onclick: close }, t('common.cancel')),
          h('button', { class: 'btn btn-primary', 'data-k': 'wd-yes', onclick: () => LA.mobile.transferOwnership(g.id, m.id, () => W.requireOnline()) }, t('own.give'))));
    }
    if (d.kind === 'share') {
      const g = LA.group(d.gid);
      if (!g) return null;
      return h('div', { class: 'wdialog glass', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'wd-t' },
        h('h2', { id: 'wd-t' }, t('share.title', { name: LA.loc(g.name) })), h('p', null, t('share.body1')), h('p', null, t('share.body2')), h('p', { class: 'muted small' }, t('privacy.smallGroup')),
        h('div', { class: 'dl-acts' }, h('button', { class: 'btn btn-glass', 'data-k': 'wsh-no', onclick: close }, t('share.no')),
          h('button', { class: 'btn btn-primary', 'data-k': 'wsh-yes', onclick: () => {
            if (!W.requireOnline()) return;
            g.shareResponse = true; const me = g.members.find((m) => m.id === 'me'); if (me) me.share = true;
            ui.webDialog = null; save(); rerender(); toast(t('share.onToast'));
          } }, t('share.yes'))));
    }
    if (d.kind === 'conflict') return conflictDialog(d, close);
    if (d.kind === 'reauth') {
      const exp = d.purpose === 'export';
      return h('div', { class: 'wdialog glass', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'wd-t' },
        h('h2', { id: 'wd-t' }, t('reauth.title')), h('p', null, t(exp ? 'reauth.bodyExport' : 'web.delBody')),
        h('button', { class: 'acct', 'data-k': 'wr-acct', onclick: () => {
          ui.webDialog = null;
          if (exp) { LA.mobile.runExport('web'); return; }
          LA.mobile.requestDeletion('web');
        } }, h('span', { class: 'avatar', 'aria-hidden': 'true' }, LA.loc({ ko: '지', en: 'J' })), h('span', null, h('span', { class: 'acct-n' }, LA.loc(LA.ME)), h('span', { class: 't2' }, 'ji•••@gmail.com'))),
        h('div', { class: 'dl-acts' }, h('button', { class: 'btn btn-glass', 'data-k': 'wr-cancel', onclick: close }, t('common.cancel'))));
    }
    if (d.kind === 'limit') {
      return h('div', { class: 'wdialog glass', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'wd-t' },
        h('h2', { id: 'wd-t' }, t('lim.devTitle', { n: LA.plan().alarmDevices })), h('p', null, t('lim.devBody')), h('p', { class: 'code-chip' }, '422 DEVICE_LIMIT_EXCEEDED'),
        h('div', { class: 'dl-acts' }, h('button', { class: 'btn btn-primary', 'data-k': 'wd-ok', onclick: close }, t('common.ok'))));
    }
    return null;
  }
  /* 웹 409: 앱과 같은 비교 규칙(LA.mobile.cfModel) — 겹친 필드만 고르고 rev+1, 자동 병합 없음 */
  function conflictDialog(d, close) {
    const ui = U(), M = LA.mobile;
    const a = LA.alarm(d.id);
    const g = a.kind === 'group' ? LA.group(a.groupId) : null;
    const by = g && d.theirs.by && g.members.find((m) => m.id === d.theirs.by);
    const byName = by ? LA.loc(by.name) : t('cf.someone');
    const rows = M.cfModel(d.baseDef, d.theirs, d.mine, d.pick);
    const nextRevision = d.theirs.revision + (LA.model.sameDef(d.theirs, M.cfMerge(d.theirs, d.mine, d.pick)) ? 0 : 1);
    const reopen = () => { const pk = ui.webPeek; if (pk && pk.id === a.id) { pk.baseRev = a.revision; pk.baseDef = M.defPick(a); } };
    return h('div', { class: 'wdialog glass cfdlg', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'wd-t' },
      h('h2', { id: 'wd-t' }, t('cf.title')),
      h('p', null, t('cf.who', { name: byName, rev: d.theirs.revision, ago: fmt.ago(Math.round((LA.nowMs() - d.theirs.atMs) / 60000)) }) + ' · ' + t('cf.mineBase', { rev: d.base })),
      M.cfList(rows, byName, 'wcf-', (k, v) => { d.pick[k] = v; rerender(); }),
      h('p', { class: 'muted small' }, t('cf.ruleB') + t('cf.rule', { rev: d.theirs.revision, next: nextRevision })),
      h('div', { class: 'dl-acts' },
        h('button', { class: 'btn btn-text', 'data-k': 'wcf-back', onclick: close }, t('cf.reedit')),
        h('button', { class: 'btn btn-glass', 'data-k': 'wcf-theirs', onclick: () => {
          reopen(); const pk = ui.webPeek; if (pk && pk.id === a.id) { pk.d = { hour: a.hour, minute: a.minute, name: LA.loc(a.name), days: a.days.slice(), tz: a.tz }; pk.orig = JSON.stringify(pk.d); }
          close(); toast(t('cf.keptToast', { rev: a.revision }));
        } }, t('cf.discardMine')),
        h('button', { class: 'btn btn-primary', 'data-k': 'wcf-apply', onclick: () => {
          if (!W.requireOnline() || !M.canConfirmConflict(d, a)) return;
          const merged = M.cfMerge(d.theirs, d.mine, d.pick);
          LA.model.commitDef(a, LA.model.pending(d.theirs, d.theirs.revision, merged));
          const pk = ui.webPeek; if (pk && pk.id === a.id) { pk.d = { hour: a.hour, minute: a.minute, name: LA.loc(a.name), days: a.days.slice(), tz: a.tz }; pk.orig = JSON.stringify(pk.d); }
          reopen(); M.markSync(a); save(); close(); toast(t('web.savedToast'));
        } }, t('cf.apply', { rev: nextRevision }))));
  }

  /* ---------- 기기 · 계정 ---------- */
  function devicesPage() {
    const st = S();
    const frag = h('div');
    const n = st.devices.filter((d) => !d.web && d.receive).length;
    frag.append(h('div', { class: 'web-head' }, h('div', null, h('h1', { id: 'web-title', tabindex: '-1' }, t('set.devices')), h('p', null, t('dev.count', { n, max: LA.plan().alarmDevices }) + ' · ' + t('dev.webNotCounted', { n: LA.plan().alarmDevices })))));
    frag.append(W.ringPanel());
    const tbl = h('table', { class: 'tbl' }, h('thead', null, h('tr', null, ['device', 'receive', 'apply', 'seen'].map((k) => h('th', { scope: 'col' }, t('web.col.' + k))))));
    const tb = h('tbody');
    st.devices.forEach((d) => {
      const w = LA.mobile.deviceWorst(d);
      tb.append(h('tr', null,
        h('td', null, h('div', { class: 'mcell' }, icon(d.kind === 'web' ? 'globe' : d.kind, 22), h('div', null, h('div', { class: 'nm' }, d.name + (d.web && !d.other ? ' · ' + t('web.thisBrowser') : '')), h('div', { class: 'sub' }, d.web ? W.webRowSub(d) : d.os)))),
        h('td', null, d.web ? h('span', { class: 'muted' }, t('dev.notAlarm', { n: LA.plan().alarmDevices })) : UI.sw(d.receive, t('dev.receiveA11y', { name: d.name }), (v) => {
          if (!W.requireOnline()) return;
          if (v && st.devices.filter((x) => !x.web && x.receive).length >= LA.plan().alarmDevices) { U().webDialog = { kind: 'limit' }; rerender(); return; }
          d.receive = v; save(); rerender(); toast(t(v ? 'dev.onToast' : 'dev.offToast', { name: d.name }));
        }, { k: 'wdv-' + d.id })),
        h('td', null, d.web ? '—' : UI.statusLine(w.state, w.failed ? t('dev.failedN', { n: w.failed }) : d.rev ? 'rev ' + d.rev : null, 'wd-' + d.id)),
        h('td', null, fmt.ago(d.seenMin))));
    });
    tbl.append(tb);
    frag.append(h('section', { class: 'panel glass' }, h('div', { class: 'tbl-wrap' }, tbl), h('p', { class: 'muted small hint' }, t('dev.inactive90')),
      LA.plan().name !== 'free' ? null : h('p', { class: 'muted small hint', 'data-k': 'wdev-plan' }, t('plan.freeLine', { devices: LA.plan().alarmDevices, ringers: LA.plan().webRingers, sessions: LA.plan().webSessions }))));
    return frag;
  }
  function accountPage() {
    const st = S();
    const frag = h('div');
    frag.append(h('div', { class: 'web-head' }, h('div', null, h('h1', { id: 'web-title', tabindex: '-1' }, t('web.nav.account')), h('p', null, t('web.accountSub')))));
    const prop = (ic, k, v) => h('div', { class: 'prop' }, h('span', { class: 'pk' }, icon(ic, 18), k), h('div', { class: 'pv' }, v));
    frag.append(h('section', { class: 'panel glass' },
      prop('user', t('web.p.name'), LA.loc(st.user.name)), prop('send', t('web.p.email'), st.user.email),
      prop('globe', t('set.lang'), t('lang.' + st.settings.lang)), prop('clock', t('set.timeFmt'), t(st.settings.h12 ? 'set.h12' : 'set.h24')), prop('tz', t('set.tz'), fmt.zoneLong(st.settings.tz))));
    frag.append(h('div', { class: 'web-cols2' },
      h('section', { class: 'panel glass' }, h('h2', null, t('data.export')), h('ul', { class: 'rules' }, h('li', null, t('data.inc1')), h('li', null, t('data.inc2')), h('li', null, t('data.exc1'))),
        LA.mobile.exportStatus(U().webExport, 'wa-export', () => { U().webDialog = { kind: 'reauth', purpose: 'export' }; rerender(); }),
        h('button', { class: 'btn btn-primary mt', 'data-k': 'wa-export', disabled: !!(U().webExport && U().webExport.state === 'preparing'), onclick: () => { U().webDialog = { kind: 'reauth', purpose: 'export' }; rerender(); } }, icon('download', 20), t('data.exportBtn'))),
      U().webDel ? delStatus() : h('section', { class: 'panel glass' }, h('h2', null, t('data.deleteAccount')), h('p', { class: 'muted small' }, t('web.delPath')),
        ownedHandover(),
        h('button', { class: 'btn btn-danger mt', 'data-k': 'wa-delete', onclick: () => { U().webDialog = { kind: 'reauth', purpose: 'delete' }; rerender(); } }, icon('trash', 20), t('data.deleteAccount')))));
    return frag;
  }
  /* 계정 삭제 전 소유 그룹: 그룹마다 넘길 사람(기본 = 자동 승계 대상, 고르지 않으면 서버가 자동 규칙). 앱의 승계 단계와 같은 상태(ui.delSucc) */
  function ownedHandover() {
    const owned = S().groups.filter((g) => g.role === 'owner');
    if (!owned.length) return null;
    const box = h('div', { class: 'mt', 'data-k': 'wa-owned' }, h('h3', { class: 'small' }, t('del.ownedGroups')));
    owned.forEach((g) => {
      const ho = LA.mobile.ownedHandover(g);
      const auto = LA.autoSuccessor(g);
      const cands = LA.ownerCandidates(g);
      const id = 'wa-succ-' + g.id;
      box.append(h('div', { class: 'prop' }, h('label', { class: 'pk', for: id }, UI.orb(g.orb, 22), LA.loc(g.name)),
        h('div', { class: 'pv' }, cands.length
          ? h('select', { class: 'field sm', id, 'data-k': id, onchange: (e) => { const d = Object.assign({}, U().delSucc); if (e.target.value) d[g.id] = e.target.value; else delete d[g.id]; U().delSucc = d; rerender(); } },
            h('option', { value: '', selected: !ho.picked }, auto ? t('web.delAuto', { name: LA.loc(auto.name) }) : t('web.delAutoNone')),
            cands.map((m) => h('option', { value: m.id, selected: ho.picked && ho.to && ho.to.id === m.id }, LA.loc(m.name) + ' · ' + t('role.' + m.role))))
          : h('span', null, t('del.archive')))));
    });
    box.append(h('p', { class: 'muted small' }, t('del.noBlock')));
    return box;
  }
  /* 웹 계정 삭제 진행(PRD 7.2 POST /account/deletion 202 jobId → GET 상태). 서버 삭제와 기기 정리를 나눠 보인다 */
  function delStatus() {
    if (U().webDel.state === 'failed') return h('section', { class: 'panel glass' }, h('h2', null, t('del.failed')),
      h('p', { role: 'status' }, t('del.failedBody')),
      h('button', { class: 'btn btn-primary mt', 'data-k': 'wa-delete-retry', onclick: () => { U().webDialog = { kind: 'reauth', purpose: 'delete' }; rerender(); } }, t('exp.retry')));
    const steps = [['applied', 'del.s1'], ['applied', 'del.s2'], ['saved', 'del.s3'], ['queued', 'del.s4']];
    return h('section', { class: 'panel glass' }, h('h2', null, t('del.statusTitle')),
      h('div', { class: 'web-del-steps', role: 'list' }, steps.map(([st, k], i) => h('div', { class: 'lg-row', role: 'listitem' }, UI.statusIcon(st, { key: 'wdel-' + i }), h('b', null, t(k)), h('span', { class: 'muted small' }, t(k + 'Sub'))))),
      h('p', { class: 'muted small mt' }, t('del.split')),
      h('p', { class: 'muted small' }, t('web.delSession')),
      h('button', { class: 'btn btn-glass mt', 'data-k': 'wa-del-done', onclick: () => { U().webDel = null; rerender(); } }, t('common.ok')));
  }
})();
