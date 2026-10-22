/* Let's alarm — 시안 A: 웹 관리(조회·관리 전용). 해제·스누즈 UI 없음, 알람이 울리지 않는다는 고정 배너. */
(function () {
  'use strict';
  const { h, icon } = LA;
  const W = (LA.web = {});
  const S = () => LA.store.s;
  const U = () => LA.store.ui;
  const rerender = () => LA.app.render();
  const save = () => LA.store.save();

  function badge(text, kind) { return h('span', { class: 'badge' + (kind ? ' b-' + kind : '') }, h('span', { class: 'dot', 'aria-hidden': 'true' }), text); }
  function sw(on, label, onchange, k, disabled) {
    return h('button', { class: 'sw', role: 'switch', 'aria-checked': on ? 'true' : 'false', 'aria-label': label, 'data-k': k, disabled, onclick: () => onchange(!on) });
  }
  function orb(colors, size, text) {
    return h('span', { class: 'orb', 'aria-hidden': 'true', style: { width: size + 'px', height: size + 'px', '--o1': colors[0], '--o2': colors[1], '--o3': colors[2], 'font-size': Math.round(size * 0.36) + 'px' } }, text || '');
  }
  const alarmName = (a) => a.name || (a.kind === 'group' ? '그룹 알람' : '알람');
  const ROLE = { owner: '소유자', admin: '관리자', member: '멤버' };

  W.render = function (phase) {
    const st = S(), ui = U();
    const host = h('div', { class: 'web skyhost', 'data-sky': phase, 'data-theme': LA.themeOf(phase) }, h('div', { class: 'sky', 'aria-hidden': 'true' }));
    host.append(h('div', { class: 'web-banner', role: 'note' }, icon('bell', 22),
      h('div', null, h('b', null, '이 브라우저에서는 알람이 울리지 않아요. '), h('span', null, '웹은 일정·참여·그룹·계정 관리와 현황 조회만 해요. 해제·스누즈는 Android 앱에서만 할 수 있어요.'))));
    if (!st.loggedIn) { host.append(loginView()); return wrapWin(host, 'login'); }
    const nav = h('nav', { class: 'web-nav', 'aria-label': '관리 메뉴' },
      h('div', { class: 'logo' }, orb(['#FFE3CF', '#F4B7A0', '#6A5BD0'], 28), 'let’s alarm'));
    [['schedules', '일정', 'alarm'], ['groups', '그룹', 'users'], ['devices', '기기', 'phone']].forEach(([k, t, ic]) => {
      nav.append(h('button', { 'aria-current': ui.webPage === k ? 'page' : null, 'data-k': 'wn-' + k, onclick: () => { ui.webPage = k; ui.webDrawer = null; rerender(); } }, icon(ic, 22), t));
    });
    nav.append(h('div', { class: 'me' }, h('span', { class: 'avatar', 'aria-hidden': 'true', style: { width: '36px', height: '36px', 'font-size': '.875rem' } }, st.user.initial),
      h('span', null, h('span', { style: { display: 'block', 'font-weight': '600' } }, st.user.name), h('span', { class: 'muted', style: { display: 'block', 'font-size': '.75rem' } }, st.user.email))));
    const main = h('main', { class: 'web-main', id: 'web-main' });
    if (ui.webPage === 'groups') main.append(groupsPage());
    else if (ui.webPage === 'devices') main.append(devicesPage());
    else main.append(schedulesPage());
    host.append(nav, main);
    if (ui.webDrawer) {
      nav.inert = true; main.inert = true;
      host.append(h('div', { class: 'scrim', onclick: () => { ui.webDrawer = null; rerender(); } }), drawer());
    }
    if (ui.toast) host.append(h('div', { class: 'toast', role: 'status', 'aria-live': 'polite' }, ui.toast.msg));
    return wrapWin(host, ui.webPage);
  };
  function wrapWin(host, page) {
    return h('div', { class: 'webwin' },
      h('div', { class: 'chrome', 'aria-hidden': 'true' }, h('i'), h('i'), h('i'), h('span', { class: 'url' }, 'letsalarm.example/app/' + page)), host);
  }

  function loginView() {
    const ui = U();
    const ok = !!ui.webAge;
    return h('main', { class: 'web-main', style: { 'grid-column': '1 / -1', display: 'grid', 'place-items': 'center' } },
      h('div', { class: 'panel glass', style: { width: '420px', padding: '28px' } },
        h('h1', { style: { 'font-size': '1.5rem' } }, 'Let’s alarm 웹 관리'),
        h('p', { class: 'muted', style: { margin: '8px 0 16px' } }, '계정은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 묻지 않아요.'),
        h('label', { class: 'checkrow' }, h('input', { type: 'checkbox', checked: ok, 'data-k': 'wl-age', onchange: (e) => { ui.webAge = e.target.checked; rerender(); } }), h('span', null, '만 16세 이상이에요')),
        h('button', { class: 'btn btn-primary btn-lg btn-block', style: { 'margin-top': '12px' }, disabled: !ok, 'data-k': 'wl-google',
          onclick: () => { const st = S(); st.loggedIn = true; st.onboarded = true; st.user = { name: '지윤', email: 'ji•••@gmail.com', initial: '지' }; save(); LA.mobile.toast('로그인했어요'); } }, 'Google로 계속 (시안)'),
        h('p', { class: 'muted small', style: { margin: '14px 0 0' } }, '실제 서비스는 공식 Google 로그인 버튼을 써요.')));
  }

  /* 일정 */
  function schedulesPage() {
    const st = S(), ui = U();
    const frag = h('div');
    frag.append(h('div', { class: 'web-head' },
      h('div', null, h('h1', { id: 'web-title', tabindex: '-1' }, '일정'), h('p', null, '다음 울림은 서버가 계산한 값이에요 · 표시 시간대 서울 (Asia/Seoul) · 24시간')),
      h('button', { class: 'btn btn-primary', 'data-k': 'w-new', onclick: () => { ui.webDrawer = { id: null, hour: 7, minute: 0, name: '', days: [1, 2, 3, 4, 5] }; rerender(); } }, icon('plus', 20), '새 개인 일정')));
    const rows = st.alarms.filter((a) => a.owner !== 'local');
    const locals = st.alarms.length - rows.length;
    const tbl = h('table', { class: 'tbl' }, h('thead', null, h('tr', null, ['시각', '이름', '다음 울림', 'Android 적용', '켜기 · 내 참여', ''].map((t) => h('th', { scope: 'col' }, t)))));
    const tb = h('tbody');
    rows.forEach((a) => {
      const g = a.kind === 'group' ? LA.group(a.groupId) : null;
      const o = LA.armed(a) ? LA.nextOcc(a) : null;
      const canDef = LA.canEditDef(a);
      tb.append(h('tr', null,
        h('td', null, h('span', { class: 'tm thin' }, LA.hm(a.hour, a.minute)), a.tz !== LA.TZ ? h('div', { class: 'sub' }, LA.ZONE_NAME[a.tz] || a.tz) : null),
        h('td', null, h('div', { class: 'nm' }, alarmName(a)), h('div', { class: 'sub' }, (g ? '그룹 · ' + g.name + ' · ' + ROLE[g.role] : '개인') + ' · ' + LA.daysLabel(a.days))),
        h('td', null, o ? h('span', { class: 'num' }, LA.dateLabel(o.ms) + ' ' + LA.localHM(o.ms)) : h('span', { class: 'muted' }, a.enabled ? '참여 안 함' : '꺼짐')),
        h('td', null, a.sync === 'pending' ? badge('적용 대기 · rev ' + a.revision, 'warn') : badge('적용됨 · rev ' + a.revision, 'ok')),
        h('td', null, sw(g ? a.participating : a.enabled, alarmName(a) + (g ? ' 내 참여' : ' 켜기'), (v) => {
          if (g) a.participating = v; else a.enabled = v;
          pend(a); LA.mobile.toast(g ? (v ? '참여를 켰어요 · Android 기기에 적용 대기' : '참여를 껐어요 · Android 기기에 적용 대기') : (v ? '켰어요 · Android 기기에 적용 대기' : '껐어요 · Android 기기에 적용 대기'));
        }, 'wsw-' + a.id, g && !a.enabled)),
        h('td', { style: { 'text-align': 'end' } }, canDef ? h('button', { class: 'icon-btn', 'aria-label': alarmName(a) + ' 편집', 'data-k': 'wed-' + a.id,
          onclick: () => { ui.webDrawer = { id: a.id, hour: a.hour, minute: a.minute, name: a.name, days: a.days.slice() }; rerender(); } }, icon('edit', 20)) : h('span', { class: 'muted small' }, '관리자만 수정'))));
    });
    tbl.append(tb);
    frag.append(h('section', { class: 'panel glass', 'aria-labelledby': 'web-title' }, tbl,
      locals ? h('p', { class: 'muted small', style: { margin: '10px 4px 0' } }, '이 기기에만 저장된 로컬 알람 ' + locals + '개는 서버에 없어 웹에 보이지 않아요.') : null));
    const dev = st.devices.filter((d) => !d.web);
    frag.append(h('div', { style: { display: 'grid', 'grid-template-columns': '1fr 1fr', gap: '16px', 'margin-top': '16px' } },
      h('section', { class: 'panel glass' }, h('h2', null, '웹에서 할 수 있는 것'),
        h('ul', { class: 'rules' }, h('li', null, '일정 만들기·수정, 켜기와 그룹 알람 참여'), h('li', null, '그룹 응답 현황 보기(공개한 멤버만)'), h('li', null, '기기 수신 설정, 계정·데이터 관리')),
        h('h2', { style: { 'margin-top': '14px' } }, '웹에서 할 수 없는 것'),
        h('ul', { class: 'rules' }, h('li', null, '알람 울림 — 이 브라우저는 알람 기기가 아니에요'), h('li', null, '해제·스누즈 보내기 — Android 앱에서만'))),
      h('section', { class: 'panel glass' }, h('h2', null, 'Android 기기 적용 상태'),
        dev.map((d) => h('div', { class: 'resp' }, icon(d.kind, 22), h('div', { class: 'grow' }, h('div', { class: 't1' }, d.name), h('div', { class: 't2' }, d.os + ' · ' + d.seen)),
          h('div', { class: 'st' }, d.applied ? badge('최신 rev ' + d.rev, 'ok') : badge('적용 대기 · rev ' + d.rev, 'warn')))))));
    return frag;
  }
  function pend(a) {
    a.sync = 'pending'; a.revision += 1; save(); rerender();
    setTimeout(() => { a.sync = 'synced'; save(); rerender(); }, 2200);
  }
  function drawer() {
    const ui = U(), d = ui.webDrawer;
    const opt = (n, step) => { const out = []; for (let i = 0; i < n; i += step) out.push(h('option', { value: String(i) }, LA.pad(i))); return out; };
    const hourSel = h('select', { class: 'field', id: 'wd-h', 'data-k': 'wd-h', onchange: (e) => { d.hour = +e.target.value; } }, opt(24, 1));
    const minSel = h('select', { class: 'field', id: 'wd-m', 'data-k': 'wd-m', onchange: (e) => { d.minute = +e.target.value; } }, opt(60, 5));
    hourSel.value = String(d.hour); minSel.value = String(d.minute - (d.minute % 5));
    const days = h('div', { class: 'days', role: 'group', 'aria-label': '반복 요일' });
    [1, 2, 3, 4, 5, 6, 0].forEach((i) => { const on = d.days.indexOf(i) >= 0;
      days.append(h('button', { class: 'day', 'aria-pressed': on ? 'true' : 'false', 'aria-label': LA.DOW_FULL[i], 'data-k': 'wd-d' + i, onclick: () => { d.days = on ? d.days.filter((x) => x !== i) : d.days.concat(i); rerender(); } }, LA.DOW[i])); });
    return h('aside', { class: 'drawer', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'wd-title' },
      h('h2', { id: 'wd-title' }, d.id ? '일정 편집' : '새 개인 일정'),
      h('div', { style: { display: 'grid', 'grid-template-columns': '1fr 1fr', gap: '12px' } },
        h('div', null, h('label', { class: 'lbl', for: 'wd-h' }, '시'), hourSel), h('div', null, h('label', { class: 'lbl', for: 'wd-m' }, '분'), minSel)),
      h('div', { style: { 'margin-top': '16px' } }, h('label', { class: 'lbl', for: 'wd-n' }, '이름'),
        h('input', { class: 'field', id: 'wd-n', 'data-k': 'wd-n', maxlength: '40', value: d.name, placeholder: '예: 출근 준비', autocomplete: 'off', oninput: (e) => { d.name = e.target.value; } })),
      h('div', { style: { 'margin-top': '16px' } }, h('span', { class: 'lbl' }, '반복'), days),
      h('p', { class: 'muted small', style: { margin: '16px 2px' } }, '저장하면 서버에 반영되고, Android 기기는 다음 동기화 때 적용해요. 적용 전까지는 ‘적용 대기’로 보여요.'),
      h('div', { style: { display: 'flex', gap: '10px' } },
        h('button', { class: 'btn btn-primary', style: { flex: '1' }, 'data-k': 'wd-save', onclick: saveDrawer }, '저장'),
        h('button', { class: 'btn btn-glass', style: { flex: '1' }, 'data-k': 'wd-cancel', onclick: () => { ui.webDrawer = null; rerender(); } }, '취소')));
  }
  function saveDrawer() {
    const st = S(), ui = U(), d = ui.webDrawer;
    let a;
    if (d.id) { a = LA.alarm(d.id); Object.assign(a, { hour: d.hour, minute: d.minute, name: d.name, days: d.days.slice() }); }
    else { a = LA.newAlarm({ hour: d.hour, minute: d.minute, name: d.name, days: d.days.slice(), owner: 'account', sync: 'pending' }); st.alarms.push(a); }
    ui.webDrawer = null;
    pend(a);
    LA.mobile.toast('저장했어요 · Android 기기에 적용 대기');
  }

  /* 그룹(조회 전용 현황) */
  function groupsPage() {
    const st = S(), ui = U();
    const g = LA.group(ui.webGroup) || st.groups[0];
    const frag = h('div');
    frag.append(h('div', { class: 'web-head' }, h('div', null, h('h1', { id: 'web-title', tabindex: '-1' }, '그룹'), h('p', null, '응답 현황은 조회 전용이에요. 공개를 켠 멤버만 보여요.'))));
    if (!g) { frag.append(h('p', { class: 'muted' }, '가입한 그룹이 없어요. 초대 링크는 Android 앱에서 열 수 있어요.')); return frag; }
    const pick = h('div', { class: 'gpick' });
    st.groups.forEach((x) => pick.append(h('button', { class: 'gcard glass', 'aria-current': x.id === g.id ? 'true' : null, 'data-k': 'wg-' + x.id, onclick: () => { ui.webGroup = x.id; rerender(); } },
      h('span', { class: 'top' }, orb(x.orb, 44), h('span', null, h('span', { class: 'nm', style: { display: 'block', 'font-size': '1rem' } }, x.name), h('span', { class: 'sub', style: { display: 'block' } }, '멤버 ' + x.members.length + '명 · ' + ROLE[x.role]))))));
    const occ = st.groupOcc[g.id];
    const resp = h('section', { class: 'panel glass' });
    if (occ) {
      const a = LA.alarm(occ.alarmId);
      resp.append(h('h2', null, (a ? alarmName(a) : '알람') + ' · ' + occ.label), h('p', { class: 'muted small', style: { margin: '-4px 0 6px' } }, occ.updated + ' 업데이트 · 조회 전용'));
      const shown = g.members.filter((m) => (m.id === 'me' ? g.shareResponse : m.share));
      shown.forEach((m) => {
        const r = occ.responses[m.id];
        const [t1, t2] = !r || r.kind === 'none' ? ['아직 응답 없음', ''] : r.kind === 'dismiss' ? ['해제', r.at + ' · 본인'] : r.kind === 'snooze' ? ['스누즈 ' + r.n + '회', r.at + ' · 본인'] : r.kind === 'ringing' ? ['울리는 중', r.at + '부터'] : ['그룹 명령 적용', r.by + '님의 해제 · ' + r.at];
        resp.append(h('div', { class: 'resp' }, orb(g.orb, 36, m.ini), h('div', { class: 'grow' }, h('div', { class: 't1' }, m.name), h('div', { class: 't2' }, ROLE[m.role])), h('div', { class: 'st' }, t1, t2 ? h('small', null, t2) : null)));
      });
      const hidden = g.members.length - shown.length;
      if (hidden) resp.append(h('div', { class: 'resp private' }, h('span', { class: 'lockcircle', 'aria-hidden': 'true' }, icon('lock', 18)), h('div', { class: 'grow' }, h('div', { class: 't1' }, hidden + '명은 현황을 공개하지 않아요'))));
      resp.append(h('p', { class: 'muted small', style: { margin: '12px 0 0' } }, '웹에서는 해제·스누즈를 보낼 수 없어요.'));
    } else resp.append(h('p', { class: 'muted' }, '아직 회차 기록이 없어요.'));
    const al = h('section', { class: 'panel glass', style: { 'margin-top': '16px' } }, h('h2', null, '알람과 내 참여'));
    st.alarms.filter((a) => a.groupId === g.id).forEach((a) => al.append(h('div', { class: 'resp' },
      h('span', { class: 'thin', style: { 'font-size': '1.75rem', width: '78px' } }, LA.hm(a.hour, a.minute)),
      h('div', { class: 'grow' }, h('div', { class: 't1' }, alarmName(a)), h('div', { class: 't2' }, LA.daysLabel(a.days) + ' · ' + (a.sync === 'pending' ? 'Android 적용 대기' : 'Android 적용됨'))),
      sw(a.participating, alarmName(a) + ' 내 참여', (v) => { a.participating = v; pend(a); LA.mobile.toast(v ? '참여를 켰어요 · Android 기기에 적용 대기' : '참여를 껐어요'); }, 'wgs-' + a.id))));
    al.append(h('div', { class: 'opt', style: { 'margin-top': '6px' } }, h('div', { class: 'grow' }, h('div', { class: 't1' }, '내 해제·스누즈를 이 그룹에 공개'), h('div', { class: 't2' }, '기본 꺼짐 · 끄면 지난 기록도 그룹에서 숨겨요')),
      sw(g.shareResponse, '내 해제·스누즈를 그룹에 공개', (v) => { g.shareResponse = v; const me = g.members.find((m) => m.id === 'me'); if (me) me.share = v; save(); LA.mobile.toast(v ? '공개를 켰어요' : '공개를 껐어요 · 지난 기록도 숨겼어요'); }, 'wg-share')));
    frag.append(h('div', { style: { display: 'grid', 'grid-template-columns': '280px minmax(0, 1fr)', gap: '20px', 'align-items': 'start' } }, pick, h('div', null, resp, al)));
    return frag;
  }

  /* 기기 */
  function devicesPage() {
    const st = S();
    const frag = h('div');
    frag.append(h('div', { class: 'web-head' }, h('div', null, h('h1', { id: 'web-title', tabindex: '-1' }, '기기'), h('p', null, '알람 받는 기기는 계정당 최대 5대 · 웹 브라우저는 알람 기기가 아니에요'))));
    const tbl = h('table', { class: 'tbl' }, h('thead', null, h('tr', null, ['기기', '알람 받기', '일정 적용', '마지막 접속'].map((t) => h('th', { scope: 'col' }, t)))));
    const tb = h('tbody');
    st.devices.forEach((d) => tb.append(h('tr', null,
      h('td', null, h('div', { style: { display: 'flex', gap: '12px', 'align-items': 'center' } }, icon(d.kind === 'web' ? 'globe' : d.kind, 22), h('div', null, h('div', { class: 'nm' }, d.name), h('div', { class: 'sub' }, d.web ? '이 브라우저 · 관리 전용' : d.os)))),
      h('td', null, d.web ? h('span', { class: 'muted' }, '알람 기기 아님') : sw(d.receive, d.name + ' 알람 받기', (v) => { d.receive = v; save(); LA.mobile.toast(v ? d.name + '에서 알람을 받아요' : d.name + '에서 알람을 받지 않아요'); }, 'wdv-' + d.id)),
      h('td', null, d.web ? '—' : d.applied ? badge('rev ' + d.rev + ' 적용됨', 'ok') : badge('rev ' + d.rev + ' · 적용 대기', 'warn')),
      h('td', null, d.seen))));
    tbl.append(tb);
    frag.append(h('section', { class: 'panel glass' }, tbl));
    return frag;
  }
})();
