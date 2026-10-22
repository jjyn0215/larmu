/* 울림 화면과 해제 후 아침 인사 화면.
   울림: 해돋이 띠 + 숨 쉬는 후광. 가운데 “해”가 곧 해제 버튼(168px)이다. 버튼은 등장 애니메이션 없이 처음부터 누를 수 있다. */
(function () {
  'use strict';
  const { h, icon } = window.Dom;
  const U = window.UI;
  const St = window.Store;
  const Art = window.Art;
  const A = () => window.App;
  const SCOPE = { self: '내 기기만', group: '그룹 전체(동의한 멤버)', device: '이 기기만' };

  function ringAlarm() {
    const S = A().S, r = A().ui.ringing;
    if (!r) return null;
    if (r.test) return { id: 'test', name: '1분 시험 울림', h: new Date().getHours(), m: new Date().getMinutes(), days: [], kind: 'personal', snoozeMin: 5, emblem: 'window' };
    return S.alarms.find((a) => a.id === r.alarmId) || null;
  }

  function countText() {
    const r = A().ui.ringing; if (!r) return '';
    const left = Math.max(0, 600 - Math.floor((Date.now() - r.startedAt) / 1000));
    return Math.floor(left / 60) + ':' + St.pad(left % 60) + ' 뒤 자동 종료';
  }

  function ring() {
    const S = A().S, ui = A().ui;
    const a = ringAlarm();
    if (!a) return h('div');
    const r = ui.ringing;
    const g = a.kind === 'group' ? S.groups.find((x) => x.id === a.groupId) : null;
    const sz = S.snooze[a.id] || { used: 0 };
    const left = 3 - sz.used;
    const dScope = a.kind === 'group' ? a.dismissScope : 'self';
    const sScope = a.kind === 'group' ? a.snoozeScope : 'self';
    const lock = ui.lock && !r.test;
    const name = lock ? '알람' : a.name || '알람';
    const t = r.test ? new Date(r.startedAt) : new Date(new Date().setHours(a.h, a.m));
    const dots = h('span', { class: 'sn-dots', 'aria-hidden': 'true' }, [0, 1, 2].map((i) => h('i', { class: i < left ? 'on' : '' })));

    const el = h('div', { class: 'ring', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'ring-name', 'aria-describedby': 'ring-desc' },
      h('div', { class: 'ring-bg', 'aria-hidden': 'true' },
        h('span', { class: 'sky-cloud a' }, Art.cloudShape()),
        h('span', { class: 'sky-cloud b' }, Art.cloudShape()),
        Art.bands('back'),
        h('div', { class: 'ring-glow' }),
        Art.bands('front')),
      h('div', { class: 'ring-top' },
        h('span', { class: 'rchip live' }, h('i', { class: 'live-dot' }), h('span', { text: r.test ? '시험 울림' : '울리는 중' })),
        g && !lock ? h('span', { class: 'rchip' }, icon('users', 16), h('span', { text: g.name })) : null,
        h('span', { class: 'grow' }),
        U.roundBtn('info', '울림 화면 안내', (e) => A().sheet('ringInfo', { dScope, sScope, group: !!g }, e.currentTarget), 'on-ring')),
      h('div', { class: 'ring-head' },
        h('p', { class: 'ring-time', text: St.fmt(t.getHours(), t.getMinutes()) }),
        h('h1', { class: 'ring-name', id: 'ring-name', text: name, tabindex: '-1' }),
        h('p', { class: 'ring-meta', id: 'ring-desc', text: (lock ? '잠금 해제 후 자세히 보여요' : (r.test ? '실제로 들리는지 확인해요' : St.daysLabel(a.days))) + ' · 스누즈 ' + sz.used + '/3회' })),
      h('div', { class: 'ring-stage' },
        h('span', { class: 'halo h1', 'aria-hidden': 'true' }),
        h('span', { class: 'halo h2', 'aria-hidden': 'true' }),
        h('span', { class: 'halo h3', 'aria-hidden': 'true' }),
        h('span', { class: 'rc-cloud l', 'aria-hidden': 'true' }, Art.cloudShape()),
        h('span', { class: 'rc-cloud r', 'aria-hidden': 'true' }, Art.cloudShape()),
        h('button', { type: 'button', class: 'sun-btn', id: 'btn-dismiss', 'aria-describedby': 'cap-dismiss', onclick: (e) => A().act.dismiss(dScope, e.currentTarget) },
          icon('check', 30), h('span', { class: 'sun-l', text: '해제' }))),
      h('p', { class: 'scope-cap', id: 'cap-dismiss' }, h('span', { text: '해제 범위 · ' }), h('b', { text: SCOPE[dScope] })),
      h('div', { class: 'ring-actions' },
        h('button', { type: 'button', class: 'snooze-btn', id: 'btn-snooze', disabled: left <= 0, onclick: (e) => A().act.snooze(sScope, e.currentTarget),
          'aria-label': left > 0 ? '스누즈 ' + a.snoozeMin + '분, 범위 ' + SCOPE[sScope] + ', 남은 ' + left + '회' : '스누즈를 모두 썼어요' },
        h('span', { class: 'sn-main' }, icon('zz', 24), h('span', { text: left > 0 ? '스누즈 ' + a.snoozeMin + '분' : '스누즈를 모두 썼어요' }), dots),
        h('span', { class: 'sn-sub', text: '스누즈 범위 · ' + SCOPE[sScope] + (left > 0 ? ' · ' + left + '회 남음' : '') })),
        h('button', { type: 'button', class: 'escape', onclick: (e) => A().act.dismiss('device', e.currentTarget) }, h('span', { text: '이 기기만 해제' })),
        ui.multi ? h('button', { type: 'button', class: 'escape', onclick: (e) => A().act.dismiss('device', e.currentTarget, true) }, h('span', { text: '내 현재 알람 모두 해제(이 기기만)' })) : null),
      h('p', { class: 'ring-foot' },
        h('span', { id: 'ring-count', text: countText() }),
        ui.offline && dScope === 'group' ? h('span', { text: ' · 오프라인이라 그룹 전달은 연결되면 보내요' }) : null));
    return el;
  }

  /* ───────── 해제 후: 아침 인사 ───────── */
  function after() {
    const S = A().S, ui = A().ui;
    const af = ui.after;
    if (!af) return h('div');
    const at = new Date(af.at);
    const nu = (() => {
      let best = null; const now = new Date();
      S.alarms.filter(St.active).forEach((a) => { const t = St.nextRing(a, now); if (t && (!best || t < best.t)) best = { a, t }; });
      return best;
    })();
    const g = af.groupId ? S.groups.find((x) => x.id === af.groupId) : null;
    const hello = St.greeting(at) === '좋은 아침이에요' ? '좋은 아침이에요' : St.greeting(at);
    const status = af.scope === 'group'
      ? (af.pending ? (ui.offline ? '그룹 전체로 보내려고 기다리는 중이에요(오프라인)' : '그룹 전체(동의한 멤버)에 보내는 중이에요…') : '동의한 멤버 ' + (af.applied || 0) + '명에게 적용됐어요')
      : af.scope === 'device' ? '이 기기만 해제했어요' : '내 기기만 해제했어요';
    return h('div', { class: 'after' },
      h('div', { class: 'af-sky' }, Art.sunrise({ rise: true, sunX: 200, sunY: 132, sunR: 46, ground: false, cls: 'af-scene', clouds: [[18, 76, 0.7], [292, 40, 0.5], [330, 150, 0.34]] })),
      h('div', { class: 'af-panel arched' },
        h('p', { class: 'kicker', 'data-rise': '' }, icon('sun', 16), h('span', { text: St.fmt(at.getHours(), at.getMinutes()) + ' · ' + (af.name || '알람') })),
        h('h1', { class: 'hello', tabindex: '-1', 'data-rise': '' }, hello + ',', h('br'), (S.loggedIn ? S.me.name + ' 님' : '오늘도 반가워요')),
        h('p', { class: 'lede', 'data-rise': '' }, '천천히 기지개부터 켜 볼까요? 서두르지 않아도 괜찮아요.'),
        h('p', { class: 'af-status tone-' + (af.scope === 'group' ? (af.pending ? 'warn' : 'lilac') : 'ok'), role: 'status', 'data-rise': '' },
          icon(af.scope === 'group' ? 'users' : 'check', 18), h('span', { text: status })),
        breathCard(),
        nu ? h('div', { class: 'af-next', 'data-rise': '' },
          Art.emblem(nu.a.emblem, 48),
          h('span', { class: 'row-txt' }, h('span', { class: 'row-d', text: '다음 알람 · ' + St.dayWord(nu.t) }), h('span', { class: 'row-l', text: St.fmt(nu.a.h, nu.a.m) + ' ' + nu.a.name }))) : null,
        g ? U.row(g.name + ' 현황 보기', '공개한 멤버의 응답만 보여요', null, { cls: 'af-link', onclick: () => A().go('group', { id: g.id }) }) : null,
        h('p', { class: 'af-proof', 'data-rise': '' }, '해제는 기상 증명이 아니에요. 그룹에는 내가 응답 공개를 켰을 때만 ‘해제했어요’로 보여요.')),
      h('div', { class: 'footer af-foot' },
        U.btn('오늘 화면으로', { cls: 'big', onclick: () => A().act.closeAfter() }),
        U.roundBtn('history', '기록 보기', () => A().act.closeAfter('history'), 'big-round')));
  }

  /** 숨 고르기(제안 · Calm의 호흡 원). 4초 들숨 · 4초 날숨 × 3회. */
  function breathCard() {
    const lbl = h('span', { class: 'br-say', 'aria-live': 'polite', text: '준비되면 시작해요' });
    const orb = h('span', { class: 'br-orb', 'aria-hidden': 'true' }, h('i'), h('i'), h('i'));
    let timer = null;
    const start = h('button', { type: 'button', class: 'btn btn-pill', onclick: () => {
      if (timer) { stop(); return; }
      const card = start.closest('.breath');
      card.classList.add('go');
      start.querySelector('.btn-label').textContent = '그만하기';
      let n = 0;
      const tick = () => {
        if (n >= 6) { stop(true); return; }
        lbl.textContent = n % 2 === 0 ? '들이쉬어요…' : '내쉬어요…';
        orb.dataset.phase = n % 2 === 0 ? 'in' : 'out';
        n++;
        timer = setTimeout(tick, 4000);
      };
      tick();
    } }, h('span', { class: 'btn-label', text: '시작' }));
    function stop(done) {
      clearTimeout(timer); timer = null;
      const card = start.closest('.breath'); if (card) card.classList.remove('go');
      orb.dataset.phase = '';
      lbl.textContent = done ? '잘했어요. 이제 천천히 일어나요' : '준비되면 시작해요';
      start.querySelector('.btn-label').textContent = '시작';
    }
    return h('div', { class: 'breath', 'data-rise': '' }, orb,
      h('span', { class: 'row-txt' }, h('span', { class: 'row-l' }, h('span', { text: '숨 한 번 고르기 ' }), U.badge('제안', 'lilac')), lbl),
      start);
  }

  window.Ring = { ring, after, countText, ringAlarm, SCOPE };
})();
