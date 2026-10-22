/* 웹 관리(데스크톱) 렌더러. 웹은 조회·관리 전용 — 해제·스누즈 UI 없음. */
(function () {
  const { h, icon, sw, seg } = window.D;
  const store = window.store;
  const App = window.App;
  const ui = App.ui;
  const ROLE = { owner: 'Owner', admin: 'Admin', member: 'Member' };
  const PAGES = [['schedules', '일정'], ['groups', '그룹'], ['devices', '기기'], ['account', '계정·데이터']];

  const aname = (a) => a.name || '알람';
  const timeEl = window.M.timeEl;

  function head(kicker, t, sub, right) {
    return h('div', { class: 'wh' },
      h('div', null, h('p', { class: 'lbl' }, kicker), h('h1', { class: 'wtitle', tabindex: '-1', 'data-focus-start': '' }, t), sub ? h('p', { class: 'wsub' }, sub) : null),
      right || null);
  }
  /* 적용 상태 글이 바뀌면(적용 대기 → 적용됨) 글만 조용히 바뀐다(motion.js data-tx) */
  function applyCell(a) {
    const k = { 'data-tx': 'wap-' + a.id };
    if (ui.web.applying && ui.web.applying[a.id]) return h('span', Object.assign({ class: 'wst warn' }, k), h('span', { class: 'dot', 'aria-hidden': 'true' }), '저장됨 · Android 적용 대기');
    if (a.sync === 'pending') return h('span', Object.assign({ class: 'wst warn' }, k), h('span', { class: 'dot', 'aria-hidden': 'true' }), '서버 확정 대기');
    if (!store.armed(a)) return h('span', Object.assign({ class: 'wst muted' }, k), '예약 없음');
    const devs = store.s.devices.filter((d) => d.receive && !d.web);
    const lag = devs.filter((d) => !d.applied && a.revision > d.rev);
    if (!lag.length) return h('span', Object.assign({ class: 'wst' }, k), '적용됨 · ' + devs.length + '대');
    return h('span', Object.assign({ class: 'wst' }, k), '적용됨 ' + (devs.length - lag.length) + '/' + devs.length, h('span', { class: 'wst-s' }, lag.map((d) => d.name).join(', ') + ' 대기'));
  }

  function schedules() {
    const s = store.s;
    const f = ui.filter.web;
    const list = s.alarms.filter((a) => f === 'all' || a.kind === f).slice().sort((x, y) => (x.hour * 60 + x.minute) - (y.hour * 60 + y.minute));
    return h('div', null,
      head('관리', '일정', '다음 울림은 서버가 계산해 보여줘요. 실제 울림은 Android 기기에서만 일어나요.',
        seg([{ value: 'all', label: '전체' }, { value: 'personal', label: '개인' }, { value: 'group', label: '그룹' }], f, (v) => { ui.filter.web = v; App.render(false); }, '일정 필터', { key: 'wf' })),
      h('div', { class: 'wcard' },
        h('table', { class: 'wt' },
          h('thead', null, h('tr', null, ['시각', '이름', '반복', '다음 울림(서버)', 'Android 적용', '켜짐·참여', ''].map((c, i) => h('th', { scope: 'col', class: i === 6 ? 'sr-col' : null }, c || h('span', { class: 'sr' }, '편집'))))),
          h('tbody', null, list.map((a) => {
            const g = a.kind === 'group' ? store.group(a.groupId) : null;
            const canDefine = !g || g.role !== 'member';
            const o = store.nextOcc(a);
            return h('tr', { class: store.armed(a) ? '' : 'off' },
              h('td', null, timeEl(a.hour, a.minute, 't-web')),
              h('td', null, h('span', { class: 'wt-name' }, aname(a)), h('span', { class: 'wt-sub' }, g ? '그룹 · ' + g.name : '개인' + (a.tz !== 'Asia/Seoul' ? ' · ' + store.zoneName(a.tz) + ' 시간' : ''))),
              h('td', null, store.days(a.days)),
              h('td', null, store.armed(a) && o ? store.when(o) + ' ' + store.timeStr(o.hour, o.minute) : '—', store.armed(a) && o ? h('span', { class: 'wt-sub' }, store.left(o.minutes)) : null),
              h('td', null, applyCell(a)),
              h('td', null, sw(a.kind === 'group' ? a.participating : a.enabled, aname(a) + (a.kind === 'group' ? ' 내 참여' : ' 켜기'), (v) => App.toggleAlarm(a, v), { key: 'wsw-' + a.id })),
              h('td', { class: 'wt-act' }, canDefine
                ? h('button', { type: 'button', class: 'btn-chip', 'data-k': 'wedit-' + a.id, 'aria-label': aname(a) + ' 편집',
                  onclick: () => { ui.web.drawer = { id: a.id, name: a.name, hour: a.hour, minute: a.minute, days: a.days.slice(), tz: a.tz }; App.render(false); requestAnimationFrame(() => { const i = document.querySelector('.wdrawer input'); if (i) i.focus(); }); } }, '편집')
                : h('span', { class: 'wt-sub' }, '보기만')));
          })))),
      h('p', { class: 'wnote' }, '해제 범위·수신 허용은 위험 설명 확인이 필요해 Android 앱에서만 바꿔요. 웹은 일정·참여·응답 공개만 관리해요.'));
  }

  function drawer() {
    const d = ui.web.drawer;
    const close = () => { ui.web.drawer = null; App.render(false); };
    const field = (lbl, el) => h('label', { class: 'wf' }, h('span', { class: 'lbl' }, lbl), el);
    return h('div', { class: 'wdrawer-layer' },
      h('div', { class: 'scrim', onclick: close, 'aria-hidden': 'true' }),
      h('aside', { class: 'wdrawer', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'wd-t' },
        h('div', { class: 'wd-head' }, h('h2', { id: 'wd-t', class: 'wd-t' }, '일정 편집'),
          h('button', { type: 'button', class: 'icon-btn', 'aria-label': '닫기', 'data-k': 'wd-close', onclick: close }, icon('close'))),
        h('div', { class: 'wd-time' },
          h('input', { class: 'tnum', type: 'number', min: '0', max: '23', value: store.pad(d.hour), 'aria-label': '시', 'data-k': 'wd-h', onchange: (e) => { const v = parseInt(e.target.value, 10); if (!isNaN(v)) d.hour = ((v % 24) + 24) % 24; App.render(false); } }),
          h('span', { class: 'tnum', 'aria-hidden': 'true' }, ':'),
          h('input', { class: 'tnum', type: 'number', min: '0', max: '59', value: store.pad(d.minute), 'aria-label': '분', 'data-k': 'wd-m', onchange: (e) => { const v = parseInt(e.target.value, 10); if (!isNaN(v)) d.minute = ((v % 60) + 60) % 60; App.render(false); } })),
        field('이름', h('input', { type: 'text', value: d.name, maxlength: '40', placeholder: '알람', 'data-k': 'wd-name', oninput: (e) => { d.name = e.target.value; } })),
        h('div', { class: 'wf' }, h('span', { class: 'lbl', id: 'wd-days' }, '반복'),
          h('div', { class: 'days days-web', role: 'group', 'aria-labelledby': 'wd-days' }, [1, 2, 3, 4, 5, 6, 0].map((x) => {
            const on = d.days.indexOf(x) >= 0;
            return h('button', { type: 'button', class: 'day' + (on ? ' on' : ''), 'aria-pressed': on ? 'true' : 'false', 'aria-label': store.DOW_FULL[x], 'data-k': 'wd-day-' + x,
              onclick: () => { d.days = on ? d.days.filter((y) => y !== x) : d.days.concat([x]); App.render(false); } }, store.DOW[x]);
          }))),
        field('시간대', h('select', { 'data-k': 'wd-tz', onchange: (e) => { d.tz = e.target.value; } }, store.ZONES.map((z) => h('option', { value: z[0], selected: z[0] === d.tz }, z[1] + ' · ' + z[0])))),
        h('p', { class: 'wnote' }, '저장하면 서버가 다음 회차를 다시 계산해요. Android 기기에 적용되면 상태가 바뀌어요.'),
        h('div', { class: 'wd-act' },
          h('button', { type: 'button', class: 'btn btn-primary', 'data-k': 'wd-save', onclick: () => {
            const a = store.alarmById(d.id); if (!a) return close();
            Object.assign(a, { name: d.name, hour: d.hour, minute: d.minute, days: d.days, tz: d.tz });
            a.revision = (a.revision || 1) + 1;
            ui.web.applying = ui.web.applying || {}; ui.web.applying[a.id] = true;
            ui.web.drawer = null; App.update();
            App.toast('저장했어요 · Android 적용 대기');
            setTimeout(() => {
              delete ui.web.applying[a.id];
              store.s.devices.forEach((dv) => { if (dv.receive && !dv.web) { dv.rev = Math.max(dv.rev || 0, a.revision); dv.applied = true; } });
              App.update(); App.toast('Android 기기에 적용됐어요');
            }, 2600);
          } }, '저장'),
          h('button', { type: 'button', class: 'btn btn-text', 'data-k': 'wd-cancel', onclick: close }, '취소'))));
  }

  function groups() {
    const s = store.s;
    const g = store.group(ui.web.groupId) || s.groups[0];
    if (!g) return h('div', null, head('관리', '그룹', '가입한 그룹이 없어요.'));
    const occ = s.groupOcc[g.id];
    const oa = occ ? store.alarmById(occ.alarmId) : null;
    const others = g.members.filter((m) => !m.me);
    const shown = others.filter((m) => m.share);
    const rt = (r) => !r ? '기록 없음' : r.kind === 'dismiss' ? '해제 · ' + r.at : r.kind === 'snooze' ? '스누즈 ' + r.n + '회 · ' + r.at : r.kind === 'applied' ? '그룹 명령 적용 · ' + r.by : r.kind === 'ringing' ? '울리는 중' : '기록 없음';
    const ga = s.alarms.filter((a) => a.groupId === g.id);
    return h('div', null,
      head('관리', '그룹', '응답은 공개한 멤버만 조회돼요. 웹에서는 해제·스누즈를 할 수 없어요.'),
      h('div', { class: 'wgrid' },
        h('div', { class: 'wcard wlist' }, s.groups.map((x) => h('button', { type: 'button', class: 'wli' + (x.id === g.id ? ' cur' : ''), 'aria-current': x.id === g.id ? 'true' : null, 'data-k': 'wg-' + x.id,
          onclick: () => { ui.web.groupId = x.id; App.render(false); } }, h('span', { class: 'mono', 'aria-hidden': 'true' }, x.name.slice(0, 1)), h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, x.name), h('span', { class: 'row-s' }, '멤버 ' + x.members.length + ' · ' + ROLE[x.role]))))),
        h('div', { class: 'wstack' },
          h('section', { class: 'wcard wpad', 'aria-labelledby': 'wocc' },
            h('div', { class: 'occ-head' },
              h('div', null, h('p', { class: 'lbl', id: 'wocc' }, '현재 회차' + (oa ? ' · ' + aname(oa) : '')), oa ? timeEl(oa.hour, oa.minute, 't-mid') : h('p', { class: 'tnum t-mid muted' }, '--:--')),
              h('p', { class: 'occ-up' }, occ && occ.updated ? '업데이트 ' + store.clock(occ.updated) : '')),
            h('table', { class: 'wt wt-plain' },
              h('thead', null, h('tr', null, h('th', { scope: 'col' }, '멤버'), h('th', { scope: 'col' }, '역할'), h('th', { scope: 'col' }, '응답'))),
              h('tbody', null,
                h('tr', null, h('td', null, (g.members.find((m) => m.me) || {}).name + ' (나)'), h('td', null, ROLE[g.role]), h('td', null, g.share ? rt(occ && occ.responses.me) : '비공개')),
                shown.map((m) => h('tr', null, h('td', null, m.name), h('td', null, ROLE[m.role]), h('td', null, rt(occ && occ.responses[m.id])))),
                others.length - shown.length > 0 ? h('tr', null, h('td', { colspan: '3', class: 'muted' }, (others.length - shown.length) + '명 현황 비공개')) : null))),
          h('section', { class: 'wcard', 'aria-labelledby': 'wga' },
            h('h2', { class: 'lbl wcard-h', id: 'wga' }, '일정 · 내 참여'),
            ga.map((a) => h('div', { class: 'row' }, h('span', { class: 'tnum h-time' }, store.timeStr(a.hour, a.minute)),
              h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, aname(a)), h('span', { class: 'row-s' }, store.days(a.days))),
              sw(a.participating, aname(a) + ' 내 참여', (v) => App.toggleAlarm(a, v), { key: 'wgp-' + a.id })))),
          h('section', { class: 'wcard' },
            h('div', { class: 'row' }, h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, '내 해제·스누즈를 그룹에 공개'), h('span', { class: 'row-s' }, '기본 꺼짐 · 수면 상태나 순위는 보여주지 않아요 · 끄면 과거 현황도 숨겨요')),
              sw(g.share, '내 해제·스누즈를 그룹에 공개', (v) => { g.share = v; const me = g.members.find((m) => m.me); if (me) me.share = v; App.update(); App.toast(v ? '응답 공개를 켰어요' : '응답 공개를 껐어요 · 과거 현황도 숨겨요'); }, { key: 'wshare' }))))));
  }

  function devices() {
    const s = store.s;
    return h('div', null,
      head('관리', '기기', '알람 받을 기기는 계정당 5대까지예요. 이 브라우저는 목록에 있어도 알람 기기가 아니에요.'),
      h('div', { class: 'wcard' },
        h('table', { class: 'wt' },
          h('thead', null, h('tr', null, ['기기', '종류', '알람 받기', '적용 revision', '마지막 접속'].map((c) => h('th', { scope: 'col' }, c)))),
          h('tbody', null, s.devices.map((d) => h('tr', null,
            h('td', null, h('span', { class: 'wt-name' }, d.name), h('span', { class: 'wt-sub' }, d.os)),
            h('td', null, d.web ? '웹 · 조회·관리 전용' : 'Android'),
            h('td', null, d.web ? h('span', { class: 'muted' }, '알람 기기 아님') : sw(d.receive, d.name + ' 알람 받기', (v) => { d.receive = v; App.update(); }, { key: 'wd-' + d.id })),
            h('td', null, d.web ? '—' : 'rev ' + d.rev + (d.applied ? ' · 최신' : ' · 대기')),
            h('td', null, d.seen)))))),
      h('p', { class: 'wnote' }, s.devices.filter((d) => !d.web && d.receive).length + ' / 5대 사용 중'));
  }

  function account() {
    const s = store.s;
    const r = (t, sub, right) => h('div', { class: 'row' }, h('span', { class: 'row-main' }, h('span', { class: 'row-t' }, t), sub ? h('span', { class: 'row-s' }, sub) : null), right || null);
    return h('div', null,
      head('관리', '계정·데이터', '본인 데이터만 열람·내보내기·삭제할 수 있어요.'),
      h('div', { class: 'wcard' },
        r(s.user ? s.user.name : '', s.user ? s.user.email + ' · Google' : ''),
        r('내 정보 내보내기(JSON)', '본인 알람·설정·기록 · 다른 멤버 데이터와 토큰 제외', h('button', { type: 'button', class: 'btn-chip', 'data-k': 'w-exp', onclick: () => App.toast('시안: 내보내기 파일 생성은 앱 설정 화면에서 시연') }, '내보내기')),
        r('운영자·문의', '출시 전 입력'),
        r('계정 삭제', '재인증 후 요청 · 단계별 진행 상태 표시', h('button', { type: 'button', class: 'btn-chip danger', 'data-k': 'w-del', onclick: () => App.toast('시안: 재인증 → 삭제 요청 접수') }, '삭제 요청'))));
  }

  function login() {
    const st = ui.web.login || (ui.web.login = { ok: false });
    return h('div', { class: 'wlogin' },
      h('p', { class: 'lbl' }, "LET'S ALARM · 웹 관리"),
      h('h1', { class: 'wtitle', tabindex: '-1', 'data-focus-start': '' }, '로그인'),
      h('p', { class: 'wsub' }, '웹에서는 일정·참여·그룹·계정을 관리해요. 알람은 울리지 않아요.'),
      h('button', { type: 'button', class: 'check' + (st.ok ? ' on' : ''), role: 'checkbox', 'aria-checked': st.ok ? 'true' : 'false', 'data-k': 'w-age', onclick: () => { st.ok = !st.ok; App.render(false); } },
        h('span', { class: 'check-box', 'aria-hidden': 'true' }, st.ok ? icon('check') : null), '만 16세 이상입니다'),
      h('button', { type: 'button', class: 'btn btn-primary', disabled: !st.ok, 'data-k': 'w-login', onclick: () => { App.completeLogin(); } }, 'Google로 로그인(모사)'),
      h('p', { class: 'wnote' }, '생년월일·신분증은 받지 않아요.'));
  }

  function render() {
    const s = store.s;
    const page = ui.web.page;
    const map = { schedules, groups, devices, account };
    const content = s.loggedIn ? (map[page] || schedules)() : login();
    return h('div', { class: 'browser' },
      h('div', { class: 'br-bar', 'aria-hidden': 'true' }, h('span', { class: 'br-dots' }, h('i'), h('i'), h('i')), h('span', { class: 'br-url' }, 'letsalarm.app/manage/' + page)),
      h('div', { class: 'wapp' },
        h('nav', { class: 'wside', 'aria-label': '웹 관리 메뉴' },
          h('p', { class: 'wbrand' }, 'let’s alarm'),
          h('p', { class: 'lbl' }, '관리'),
          PAGES.map((p) => h('button', { type: 'button', class: 'wnav' + (p[0] === page ? ' cur' : ''), 'aria-current': p[0] === page ? 'page' : null, disabled: !s.loggedIn, 'data-k': 'wn-' + p[0],
            onclick: () => App.go('web-' + p[0]) }, p[1])),
          s.user ? h('p', { class: 'wside-u' }, s.user.name, h('span', null, s.user.email)) : null),
        h('div', { class: 'wcol' },
          h('div', { class: 'wbanner', role: 'note' }, h('span', { class: 'dot', 'aria-hidden': 'true' }),
            h('strong', null, '이 브라우저는 기상용 알람 기기가 아닙니다.'), h('span', null, ' 웹에서는 알람이 울리지 않아요. 해제·스누즈는 휴대폰에서 해요.')),
          h('div', { class: 'wmain' }, content)),
        ui.web.drawer ? drawer() : null,
        h('div', { class: 'toasts web', id: 'web-toasts', role: 'status', 'aria-live': 'polite' })));
  }

  window.W = { render };
})();
