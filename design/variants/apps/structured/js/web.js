/* web.js — 웹 관리(데스크톱). 일정·참여 관리와 허용된 현황 조회만. 해제·스누즈 UI 없음(FR-029). */
(function () {
  'use strict';
  const LA = window.LA;
  const { h, icon, sw, avatar } = LA;
  const W = (LA.W = { sel: 'g-run', apply: {}, nav: 'plan' });

  LA.V.web = function () {
    const S = LA.S, now = LA.now();
    const nav = (k, ic, l) => h('button', { type: 'button', class: 'w-nav', 'aria-current': W.nav === k ? 'page' : null, onclick: () => { W.nav = k; LA.render(); } }, h('span', { class: 'w-nav-ic' }, icon(ic, 20)), l);
    const side = h('aside', { class: 'w-side' },
      h('div', { class: 'w-brand', title: 'let’s alarm 관리' }, LA.logo(34), h('span', { class: 'sr' }, 'let’s alarm 관리')),
      h('nav', { 'aria-label': '웹 관리 메뉴' }, nav('plan', 'calendar', '일정'), nav('groups', 'users', '그룹'), nav('devices', 'phone', '기기'), nav('account', 'user', '계정')),
      h('div', { class: 'w-me', title: S.signedIn ? S.me.name + ' · Google · 16+ 확인' : '로그인 안 함' }, avatar({ name: S.me.name, c: 0 }, 36), h('span', { class: 'sr' }, S.signedIn ? S.me.name + ' · Google 계정' : '로그인 안 함')));
    let main;
    if (!S.signedIn) {
      main = h('main', { class: 'w-main w-empty' }, h('h1', { class: 'w-h1' }, '웹 관리는 계정으로 써요'), h('p', null, '만 16세 이상 확인 후 Google로 로그인하면 일정·참여·그룹을 관리할 수 있어요. 알람은 Android 앱에서 울려요.'),
        h('button', { type: 'button', class: 'btn primary', onclick: () => { LA.S.signedIn = true; LA.commit(); LA.render(); } }, '로그인(모사)'));
    } else if (W.nav === 'plan') main = plan(now);
    else main = h('main', { class: 'w-main w-empty' }, h('h1', { class: 'w-h1' }, W.nav === 'groups' ? '그룹' : W.nav === 'devices' ? '기기' : '계정·데이터'), h('p', null, '이 시안은 웹 화면 1개(주간 일정)만 자세히 그렸어요. 메뉴 구조만 보여 줘요.'));
    return h('div', { class: 'web', role: 'region', 'aria-label': '웹 관리 화면' },
      h('div', { class: 'w-banner', role: 'note' }, icon('bellOff', 20), h('b', null, '이 브라우저는 알람을 울리지 않아요.'), h('span', null, ' 알람은 ‘알람 받을 기기’로 켠 Android 휴대폰에서 울려요. 여기서는 일정·참여만 관리해요.')),
      h('div', { class: 'w-shell' }, side, main, S.signedIn && W.nav === 'plan' ? panel() : null),
      h('div', { class: 'toast-host w-toast', 'aria-live': 'polite', 'aria-atomic': 'true' }));
  };

  function plan(now) {
    const S = LA.S;
    const cols = LA.WEEK.map((d) => {
      const list = LA.alarmsOn(d.wd);
      const isT = d.wd === LA.TODAY.wd;
      const items = [];
      let nowPlaced = !isT;
      list.forEach((a) => {
        if (!nowPlaced && LA.hm2m(a.hm) > now) { items.push(h('span', { class: 'w-now', 'aria-hidden': 'true' }, h('b', null, LA.m2hm(now)))); nowPlaced = true; }
        const o = isT ? LA.occ(a.id) : null;
        items.push(h('button', { type: 'button', class: 'w-item k-' + LA.KC(a) + (LA.active(a) ? '' : ' off') + (W.sel === a.id ? ' sel' : ''), 'aria-pressed': W.sel === a.id ? 'true' : 'false',
          onclick: () => { W.sel = a.id; LA.render(); } },
        h('span', { class: 'w-pill', 'aria-hidden': 'true' }, icon(a.icon || 'bell', 16)),
        h('b', { class: 'w-hm' }, a.hm),
        h('span', { class: 'w-it' }, h('span', { class: 'w-nm' }, a.name), h('small', null, o && o.res === 'dismiss' ? '응답 보고 ' + o.at : a.kind === 'group' ? (a.joined ? (LA.group(a.gid) || {}).name : '참여 안 함') : a.on ? '개인' : '꺼짐'))));
      });
      if (!nowPlaced) items.push(h('span', { class: 'w-now', 'aria-hidden': 'true' }, h('b', null, LA.m2hm(now))));
      return h('section', { class: 'w-col' + (isT ? ' today' : ''), 'aria-label': '10월 ' + d.d + '일 ' + LA.WDF[d.wd] },
        h('header', { class: 'w-colh' }, h('span', null, LA.WD[d.wd]), h('b', null, String(d.d))),
        h('div', { class: 'w-lane' }, items));
    });
    return h('main', { class: 'w-main' },
      h('div', { class: 'w-top' }, h('h1', { class: 'w-h1' }, '10월 ', h('em', null, '18–24일')),
        h('div', { class: 'w-legend', 'aria-label': '범례' }, h('span', { class: 'lg k-ember' }, '개인'), h('span', { class: 'lg k-iris' }, '그룹'), h('span', { class: 'lg off' }, '꺼짐·참여 안 함'))),
      h('p', { class: 'w-sub' }, '다음 울림은 서버가 계산한 값이에요 · 웹은 계획을 계산하지 않아요'),
      h('div', { class: 'w-week' }, cols));
  }

  function panel() {
    const S = LA.S, a = LA.alarm(W.sel) || S.alarms[0];
    if (!a) return null;
    const g = a.kind === 'group' ? LA.group(a.gid) : null;
    const locked = !!(g && g.role === 'Member');
    const st = W.apply[a.id];
    const draft = (W.draft && W.draft.id === a.id) ? W.draft : (W.draft = JSON.parse(JSON.stringify(a)));
    const nx = LA.nextThree(a)[0];
    const L = S.lanes[a.id + '@' + LA.todayKey] || {};
    return h('aside', { class: 'w-panel k-' + LA.KC(a), 'aria-label': '선택한 알람 편집' },
      h('div', { class: 'wp-head' }, h('span', { class: 'wp-pill', 'aria-hidden': 'true' }, icon(a.icon || 'bell', 26)),
        h('div', null, h('p', { class: 'wp-k' }, g ? g.name + ' · 그룹 알람' : '개인 알람'), h('h2', { class: 'wp-t' }, a.name))),
      h('dl', { class: 'wp-dl' }, h('dt', null, '다음 울림(서버 계산)'), h('dd', null, nx ? nx.label + '(' + nx.wd + ') ' + nx.hm : '없음'),
        h('dt', null, 'Android 적용'), h('dd', { class: 'wp-apply' + (st ? ' s-' + st : '') }, st === 'pending' ? '서버 저장됨 · 기기 적용 대기' : st === 'done' ? '적용됨 · Galaxy S24+ r43' : '적용됨 · Galaxy S24+ r42')),
      h('label', { class: 'wp-l', for: 'wp-name' }, '이름'),
      h('input', { class: 'field', id: 'wp-name', value: draft.name, disabled: locked, oninput: (e) => { draft.name = e.target.value; } }),
      h('label', { class: 'wp-l', for: 'wp-time' }, '시각'),
      h('input', { class: 'field', id: 'wp-time', type: 'time', value: draft.hm, disabled: locked, oninput: (e) => { draft.hm = e.target.value || draft.hm; } }),
      h('p', { class: 'wp-l' }, '반복'),
      LA.dayPicker(draft.days, (v) => { draft.days = v; LA.render(); }, locked),
      locked ? h('p', { class: 'hint' }, icon('lock', 16), '일정은 그룹 관리자만 바꿀 수 있어요.') : null,
      a.kind === 'group' ? h('div', { class: 'row sw-row' }, icon('bell', 20), h('span', { class: 'row-l' }, '내 참여', h('small', null, '저장하면 내 Android 기기에 적용돼요')), sw({ checked: !!draft.joined, id: 'wp-join', label: '내 참여', onChange: (v) => { draft.joined = v; } }))
        : h('div', { class: 'row sw-row' }, icon('bell', 20), h('span', { class: 'row-l' }, '켜기'), sw({ checked: !!draft.on, id: 'wp-on', label: '알람 켜기', onChange: (v) => { draft.on = v; } })),
      a.kind === 'group' ? h('p', { class: 'hint' }, icon('info', 16), '해제·스누즈 범위와 원격 허용은 위험 설명이 필요해서 앱에서만 바꿔요.') : null,
      h('button', { type: 'button', class: 'btn primary', id: 'wp-save', onclick: () => save(a, draft) }, '저장'),
      g ? h('div', { class: 'wp-resp' }, h('p', { class: 'wp-l' }, '오늘 회차 응답 · 조회 전용'),
        h('ul', null, g.members.map((m) => {
          const s = m.me ? LA.occ(a.id) : m.share ? L[m.id] : null;
          const txt = m.me && !a.joined ? '참여 안 함' : !m.me && !m.share ? '비공개' : !s ? '보고 없음' : s.res === 'dismiss' ? '해제 ' + s.at : s.res === 'groupApplied' ? '그룹 명령 적용 ' + s.at : s.res === 'snoozed' ? '스누즈 중' : s.res === 'ringing' ? '울리는 중' : s.res === 'timeout' ? '자동 종료' : '';
          return h('li', null, avatar(m, 26), h('span', null, m.me ? '나' : m.name), h('span', { class: 'wr-s' + (!m.me && !m.share ? ' priv' : '') }, !m.me && !m.share ? icon('lock', 14) : null, txt));
        })),
        h('p', { class: 'hint' }, '가입 순 · 공개 멤버만 · 웹에는 해제·스누즈 버튼이 없어요')) : null);
  }
  function save(a, d) {
    Object.assign(a, { name: d.name.trim() || a.name, hm: d.hm, days: d.days.length ? d.days : a.days, joined: d.joined, on: d.on });
    LA.commit();
    W.apply[a.id] = 'pending'; W.draft = null;
    LA.render();
    LA.toast && LA.toast('서버에 저장했어요 · Android 적용 대기');
    setTimeout(() => { W.apply[a.id] = 'done'; if (LA.U.route.screen === 'web') LA.render(); }, LA.reduced() ? 400 : 1800);
  }
})();
