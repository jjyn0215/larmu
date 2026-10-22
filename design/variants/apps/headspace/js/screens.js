/* Android 앱 화면(울림·해제 후 제외). 각 함수는 화면 DOM을 돌려준다. */
(function () {
  'use strict';
  const { h, icon, s } = window.Dom;
  const U = window.UI;
  const St = window.Store;
  const Art = window.Art;
  const A = () => window.App;

  const groupOf = (id) => A().S.groups.find((g) => g.id === id);
  const SCOPE = { self: '내 기기만', group: '그룹 전체(동의한 멤버)', device: '이 기기만' };

  function page(cls, scrollChildren, fixed = [], opts = {}) {
    const scroll = h('div', { class: 'scroll' + (opts.scrollCls ? ' ' + opts.scrollCls : '') }, scrollChildren);
    const pg = h('div', { class: 'page ' + cls }, scroll, fixed);
    // 스크롤하면 상태 바 뒤에 바탕색 띠를 깐다(맨 위에서는 일러스트가 상태 바까지 닿음)
    scroll.addEventListener('scroll', () => pg.classList.toggle('scrolled', scroll.scrollTop > 12), { passive: true });
    return pg;
  }
  function brandMark(size = 28) {
    const el = s('svg', { viewBox: '0 0 32 32', width: size, height: size, 'aria-hidden': 'true', class: 'brand-mark' });
    el.appendChild(s('circle', { cx: 12.5, cy: 17, r: 9, class: 'bm-a' }));
    el.appendChild(s('circle', { cx: 19.5, cy: 15, r: 9, class: 'bm-b' }));
    el.appendChild(s('path', { d: 'M3 25.5h26', class: 'bm-line' }));
    return el;
  }

  /* ───────── 01 첫 시작 ───────── */
  function onboard() {
    return page('pg-onboard', [
      h('div', { class: 'ob-art' }, Art.sunrise({ rise: true, sunX: 200, sunY: 188, sunR: 50, ground: false, cls: 'ob-scene' })),
      h('div', { class: 'ob-panel arched' },
        h('p', { class: 'brand', 'data-rise': '' }, brandMark(28), h('span', { text: 'let’s alarm' })),
        h('h1', { class: 'hello', tabindex: '-1', 'data-rise': '' }, '하루를 다정하게', h('br'), '깨워 드릴게요'),
        h('p', { class: 'lede', 'data-rise': '' }, '알람은 로그인 없이 이 기기에서 바로 울려요. 그룹은 함께 일어나고 싶을 때만 시작하면 돼요.'),
        h('div', { class: 'ob-actions', 'data-rise': '' },
          U.btn('바로 알람 만들기', { cls: 'big', onclick: () => A().go('permission') }),
          U.btn('그룹과 함께 시작하기', { kind: 'soft', cls: 'big', sub: '만 16세 이상 · Google 계정', onclick: (e) => A().sheet('age', { then: 'groups' }, e.currentTarget) }),
          U.linkBtn('초대 링크를 받았어요', () => A().go('invite', { id: 'inv1' })))),
    ]);
  }

  /* ───────── 02 권한 안내 ───────── */
  function permission() {
    const S = A().S;
    const items = [
      { key: 'notif', ic: 'bell', t: '알림 허용', d: '울릴 때 화면과 소리를 보여 드려요.', act: (e) => A().sheet('sysNotif', {}, e.currentTarget) },
      { key: 'exact', ic: 'history', t: '제시간에 울리기', d: '배터리를 아끼는 중에도 정확한 시각에 울려요.', act: () => A().act.fixReady('exact') },
      { key: 'fsi', ic: 'phone', t: '잠금 화면 위에 크게', d: '잠겨 있어도 큰 해제 버튼이 바로 떠요.', act: () => A().act.fixReady('fsi') },
    ];
    const done = items.filter((i) => S.ready[i.key]).length;
    return page('pg-perm', [
      U.topbar(null, { right: U.steps(2, 1, '시작 단계') }),
      h('div', { class: 'perm-art' }, Art.windowScene({ rise: true })),
      h('div', { class: 'pad' },
        h('h1', { class: 'title', tabindex: '-1', 'data-rise': '' }, '알람이 꼭 울리도록', h('br'), '세 가지만 확인할게요'),
        h('p', { class: 'lede', 'data-rise': '' }, '거절해도 알람은 만들고 고칠 수 있어요. 나중에 ‘울림 준비’에서 다시 켤 수 있어요.'),
        h('ol', { class: 'tl-steps', 'data-rise': '' }, items.map((it) => {
          const ok = S.ready[it.key];
          return h('li', { class: 'tls' + (ok ? ' ok' : '') },
            h('span', { class: 'tls-node', 'aria-hidden': 'true' }, icon(ok ? 'check' : it.ic, 20)),
            h('div', { class: 'tls-body' },
              h('p', { class: 'tls-t', text: it.t }),
              h('p', { class: 'tls-d', text: it.d })),
            ok ? h('span', { class: 'tls-ok', text: '켜짐' })
              : U.btn('켜기', { kind: 'pill', onclick: it.act, aria: it.t + ' 켜기' }));
        }))),
    ], [
      h('div', { class: 'footer' },
        U.btn(done === 3 ? '좋아요, 다음' : '다음', { cls: 'big', onclick: () => A().go('firstAlarm') }),
        done < 3 ? U.linkBtn('나중에 할게요', () => A().go('firstAlarm')) : null),
    ]);
  }

  /* ───────── 03 첫 알람 ───────── */
  function firstAlarm() {
    const d = A().ui.first || (A().ui.first = { h: 6, m: 30, days: [1, 2, 3, 4, 5], name: '' });
    const nxt = St.nextRing(d);
    const input = h('input', { class: 'field', id: 'fa-name', type: 'text', maxlength: '30', placeholder: '예: 평일 기상', value: d.name, autocomplete: 'off' });
    input.addEventListener('input', () => { d.name = input.value; });
    return page('pg-first', [
      U.topbar(null, { right: U.steps(2, 2, '시작 단계') }),
      h('div', { class: 'first-art' }, Art.stretch({ rise: true })),
      h('div', { class: 'pad center' },
        h('h1', { class: 'title', tabindex: '-1', 'data-rise': '' }, '언제 깨워 드릴까요?'),
        h('div', { class: 'time-card', 'data-rise': '' },
          U.timeStepper(d.h, d.m, (u, v) => { d[u] = v; A().render(); }),
          h('p', { class: 'time-hint', text: nxt ? St.dayWord(nxt) + ' · ' + St.rel(nxt) + ' 뒤에 울려요' : '요일을 골라 주세요' })),
        h('div', { 'data-rise': '' }, U.weekdays(d.days, (days) => { d.days = days; A().render(); })),
        h('label', { class: 'field-wrap', for: 'fa-name', 'data-rise': '' }, h('span', { class: 'field-l', text: '이름(선택)' }), input)),
    ], [
      h('div', { class: 'footer' }, U.btn('이 기기에 알람 만들기', { cls: 'big', onclick: () => A().act.createFirst() })),
    ]);
  }

  /* ───────── 04 오늘 ───────── */
  function badgesFor(a) {
    const S = A().S, out = [];
    if (a.kind === 'personal' && !a.enabled) out.push(U.badge('꺼짐', 'plain'));
    if (a.kind === 'group' && !a.joined) out.push(U.badge('참여 안 함', 'plain'));
    if (a.pendingSync) out.push(U.badge('동기화 대기', 'warn'));
    if (a.kind === 'group' && a.joined && A().ui.offline) out.push(U.badge('원격 미확인', 'warn'));
    const sz = S.snooze[a.id];
    if (sz && sz.until > Date.now()) out.push(U.badge('스누즈 중', 'accent'));
    return out;
  }

  function nextUp() {
    const S = A().S, now = new Date();
    let best = null;
    S.alarms.filter(St.active).forEach((a) => {
      const sz = S.snooze[a.id];
      const t = sz && sz.until > Date.now() ? new Date(sz.until) : St.nextRing(a, now);
      if (t && (!best || t < best.t)) best = { a, t };
    });
    return best;
  }

  function alarmCard(a) {
    const g = a.kind === 'group' ? groupOf(a.groupId) : null;
    const on = St.active(a);
    const meta = St.daysLabel(a.days) + ' · ' + (g ? g.name : '나만');
    const sw = U.toggle(on, (a.name || '알람') + (a.kind === 'group' ? ' 내 참여' : ' 켜기'), (v, el) => A().act.toggleAlarm(a.id, v, el));
    return h('li', { class: 'tl-item' + (on ? ' on' : ''), dataset: { id: a.id } },
      h('span', { class: 'tl-node', 'aria-hidden': 'true' }, icon(on ? 'sun' : 'moon', 18)),
      h('div', { class: 'acard' },
        h('button', { type: 'button', class: 'acard-main', onclick: () => A().go('edit', { id: a.id }), 'aria-label': St.fmt(a.h, a.m) + ' ' + (a.name || '알람') + ' 편집' },
          h('span', { class: 'acard-time', text: St.fmt(a.h, a.m) }),
          h('span', { class: 'acard-name', text: a.name || '알람' }),
          h('span', { class: 'acard-meta' }, a.kind === 'group' ? icon('users', 16) : null, h('span', { text: meta })),
          (() => { const b = badgesFor(a); return b.length ? h('span', { class: 'badges' }, b) : null; })()),
        h('div', { class: 'acard-side' }, Art.emblem(a.emblem, 44), sw)));
  }

  function today() {
    const S = A().S, ui = A().ui, now = new Date();
    const nu = nextUp();
    const issues = Object.values(S.ready).filter((v) => !v).length;
    const g = nu && nu.a.kind === 'group' ? groupOf(nu.a.groupId) : null;
    const hero = h('div', { class: 'hero' },
      Art.sunrise({ rise: !ui.heroShown, cls: 'hero-art', clouds: [[258, 84, 0.56], [340, 146, 0.34]] }),
      h('div', { class: 'hero-top' },
        h('p', { class: 'hero-hello' }, h('span', { text: St.greeting(now) + (S.loggedIn ? ',' : '') }), S.loggedIn ? h('span', { text: ' ' + S.me.name + ' 님' }) : null),
        h('button', { type: 'button', class: 'me-btn', 'aria-label': '프로필·울림 준비' + (issues ? ', 확인 ' + issues + '개' : ''), onclick: () => A().go('profile') },
          S.loggedIn ? U.avatar(S.me.name, S.me.color, 44) : h('span', { class: 'me-ic' }, icon('user', 22)),
          issues ? h('span', { class: 'me-dot', 'aria-hidden': 'true' }) : null)),
      nu ? h('div', { class: 'hero-next' },
        h('h1', { class: 'hero-kicker', tabindex: '-1', text: '다음 알람 · ' + St.dayWord(nu.t) }),
        h('p', { class: 'hero-time', text: St.fmt(nu.t.getHours(), nu.t.getMinutes()) }),
        h('p', { class: 'hero-rel', text: St.rel(nu.t) + ' 뒤에 깨워 드릴게요' }),
        h('div', { class: 'hero-chips' },
          U.chip(g ? '그룹 · ' + g.name : '나만', { icon: g ? 'users' : 'user', tone: 'glass' }),
          U.chip('이 기기에서 울려요', { icon: 'phone', tone: 'glass' })))
        : h('div', { class: 'hero-next empty' },
          h('h1', { class: 'hero-kicker', tabindex: '-1', text: '아직 알람이 없어요' }),
          h('p', { class: 'hero-rel', text: '내일 아침을 미리 준비해 둘까요?' }),
          U.btn('알람 만들기', { onclick: () => A().go('edit', { id: null }) })));
    ui.heroShown = true;

    const cards = [];
    if (issues) cards.push(h('button', { type: 'button', class: 'soft-card tone-warn', onclick: () => A().go('profile') },
      Art.emblem('window', 48),
      h('span', { class: 'sc-txt' }, h('span', { class: 'sc-t', text: '울림 준비 · ' + issues + '가지만 확인해 주세요' }), h('span', { class: 'sc-d', text: !S.ready.fsi ? '잠금 화면 위 전체 화면 알림이 꺼져 있어요' : '꺼진 항목이 있으면 알람이 조용할 수 있어요' })),
      icon('chevR', 20)));
    if (!S.tested && S.alarms.length) cards.push(h('div', { class: 'soft-card tone-honey' },
      Art.bell({ cls: 'sc-bell' }),
      h('span', { class: 'sc-txt' }, h('span', { class: 'sc-t', text: '소리가 잘 들리는지 볼까요?' }), h('span', { class: 'sc-d', text: '1분 시험 울림(시안에서는 5초)' })),
      U.btn('들어 보기', { kind: 'pill', onclick: () => A().act.startTest() })));

    const groups = { morning: [], day: [], night: [] };
    [...S.alarms].sort((x, y) => x.h * 60 + x.m - (y.h * 60 + y.m)).forEach((a) => groups[St.period(a.h)].push(a));
    const PIC = { morning: 'sunrise', day: 'sun', night: 'moon' };
    const lists = Object.entries(groups).filter(([, v]) => v.length).map(([k, v]) =>
      h('section', { class: 'tl-sec', 'aria-label': St.PERIOD_LABEL[k] },
        h('h2', { class: 'tl-h' }, icon(PIC[k], 20), h('span', { text: St.PERIOD_LABEL[k] })),
        h('ul', { class: 'tl' }, v.map(alarmCard))));

    const fixed = [];
    const sn = Object.entries(S.snooze).find(([, v]) => v.until > Date.now());
    if (sn) {
      const a = S.alarms.find((x) => x.id === sn[0]);
      const t = new Date(sn[1].until);
      fixed.push(h('div', { class: 'mini', role: 'status' },
        h('span', { class: 'mini-ic', 'aria-hidden': 'true' }, icon('zz', 22)),
        h('span', { class: 'mini-txt' }, h('span', { class: 'mini-t', text: St.fmt(t.getHours(), t.getMinutes()) + '에 다시 울려요' }),
          h('span', { class: 'mini-d', text: (a ? a.name : '알람') + ' · ' + (3 - sn[1].used) + '회 남음' })),
        U.btn('지금 울리기', { kind: 'pill', cls: 'on-mini', onclick: () => A().act.ring(sn[0]), aria: '시연: 스누즈 끝내고 지금 다시 울리기' })));
    }
    fixed.push(h('button', { type: 'button', class: 'fab', 'aria-label': '알람 추가', onclick: () => A().go('edit', { id: null }) }, icon('plus', 30)));
    fixed.push(U.tabbar('today'));
    return page('pg-today', [hero, cards.length ? h('div', { class: 'cards' }, cards) : null, h('div', { class: 'lists' }, lists), h('div', { class: 'tab-space' })], fixed);
  }

  /* ───────── 05 알람 편집 ───────── */
  function edit() {
    const S = A().S, ui = A().ui;
    const d = ui.draft;
    const isNew = !d.id;
    const g = d.kind === 'group' ? groupOf(d.groupId) : null;
    const locked = d.kind === 'group' && g && g.role === 'member';
    const nxt = St.nextRings(d, 3);
    const set = (k, v) => { d[k] = v; A().render(); };

    const nameIn = h('input', { class: 'field', id: 'ed-name', type: 'text', maxlength: '30', value: d.name, placeholder: '알람 이름', disabled: locked, autocomplete: 'off' });
    nameIn.addEventListener('input', () => { d.name = nameIn.value; });

    const kindCards = U.choiceCards('누구와', [
      { value: 'personal', label: '나만', desc: '이 기기(내 기기)에서만 울려요', art: Art.emblem('sunhill', 40) },
      { value: 'group', label: '그룹과 함께', desc: S.loggedIn ? '같은 시각, 각자의 기기에서' : '계정이 필요해요(만 16세 이상)', art: Art.emblem('book', 40) },
    ], d.kind, (v) => {
      if (v === 'group' && !S.loggedIn) { A().sheet('age', { then: 'edit' }); return; }
      if (v === 'group') { Object.assign(d, { kind: 'group', groupId: d.groupId || 'g1', joined: false, dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false }); }
      else d.kind = 'personal';
      A().render();
    });

    const groupBlock = d.kind === 'group' ? [
      isNew ? U.section('어느 그룹인가요?', U.segmented('그룹 선택', S.groups.filter((x) => x.role !== 'member').map((x) => ({ value: x.id, label: x.name })), d.groupId, (v) => set('groupId', v)),
        { sub: '그룹 알람은 관리자만 만들 수 있어요. 만들어도 내 참여는 꺼진 채로 시작해요.' }) : null,
      U.section('나의 참여', h('div', { class: 'card-list' },
        U.row('이 알람 받기', '켜면 이 기기에서 울려요. 다른 멤버의 참여는 각자 정해요.', U.toggle(d.joined, '이 알람 받기(내 참여)', (v) => { d.joined = v; setTimeout(() => A().render(), 420); })))),
      U.section('해제·스누즈는 어디까지', h('div', { class: 'card-list scope-card' },
        scopeRow('해제', 'dismissScope', d.allowRemoteDismiss),
        scopeRow('스누즈', 'snoozeScope', d.allowRemoteSnooze),
        U.note('그룹 전체는 같은 동의를 켠 참여 멤버에게만 가요. 늦게 닿거나 닿지 않을 수 있어요.', 'plain')), { id: 'sec-scope' }),
      U.section('다른 멤버가 내 알람을', h('div', { class: 'card-list' },
        U.row('해제하도록 허용', '기본 꺼짐 · 끄면 바로 철회돼요', U.toggle(d.allowRemoteDismiss, '다른 멤버가 내 알람을 해제하도록 허용', (v, el) => A().act.consent('dismiss', v, el), { confirm: true })),
        U.row('스누즈하도록 허용', '지금 울리는 알람만 · 최대 2회 · 60초 간격', U.toggle(d.allowRemoteSnooze, '다른 멤버가 내 알람을 스누즈하도록 허용', (v, el) => A().act.consent('snooze', v, el), { confirm: true })))),
    ] : [];

    function scopeRow(label, key, consent) {
      return h('div', { class: 'scope-row' },
        h('p', { class: 'scope-l', id: 'lbl-' + key, text: label + ' 범위' }),
        U.segmented(label + ' 범위', [
          { value: 'self', label: '내 기기만' },
          { value: 'group', label: '그룹 전체', locked: !consent, onLocked: () => A().toast('먼저 아래에서 “' + label + '하도록 허용”을 켜야 그룹 전체를 고를 수 있어요') },
        ], d[key], (v) => set(key, v)));
    }

    return page('pg-edit', [
      U.topbar(isNew ? '새 알람' : '알람 편집', {
        right: !isNew && !locked ? U.roundBtn('trash', '알람 삭제', (e) => A().sheet('deleteAlarm', { id: d.id }, e.currentTarget)) : null,
      }),
      h('div', { class: 'ed-hero' },
        Art.sunrise({ cls: 'ed-sky', ground: false, sunX: 330, sunY: 210, sunR: 30 }),
        h('div', { class: 'ed-hero-in' },
          U.timeStepper(d.h, d.m, (u, v) => set(u, v), { locked }),
          h('p', { class: 'time-hint', text: nxt[0] ? St.dayWord(nxt[0]) + ' · ' + St.rel(nxt[0]) + ' 뒤에 울려요' : '요일을 골라 주세요' }))),
      locked ? h('div', { class: 'pad-x' }, U.note('일정은 그룹 관리자만 바꿀 수 있어요. 아래 내 설정은 바꿀 수 있어요.', 'honey', 'lock')) : null,
      U.section('반복', [
        U.weekdays(d.days, (days) => set('days', days), { locked }),
        h('div', { class: 'chip-row' }, [['평일', [1, 2, 3, 4, 5]], ['주말', [0, 6]], ['매일', [0, 1, 2, 3, 4, 5, 6]], ['한 번', []]].map(([l, v]) =>
          U.chip(l, { pressable: true, on: d.days.slice().sort().join() === v.slice().sort().join(), onclick: locked ? null : () => set('days', v) }))),
      ]),
      U.section('이름', h('label', { class: 'field-wrap', for: 'ed-name' }, h('span', { class: 'sr', text: '알람 이름' }), nameIn)),
      isNew ? U.section('누구와 일어날까요?', kindCards) : (g ? U.section('그룹', h('div', { class: 'card-list' }, U.row(g.name, '멤버 ' + g.members.length + '명 · ' + (g.role === 'owner' ? '내가 만든 그룹' : g.role === 'admin' ? '관리자' : '멤버'), null, { lead: Art.emblem(g.emblem, 40) }))) : null),
      groupBlock,
      U.section('이 기기에서', h('div', { class: 'card-list' },
        U.row('소리', null, U.toggle(d.sound, '소리', (v) => { d.sound = v; }), { lead: h('span', { class: 'row-ic' }, icon('sound', 20)) }),
        U.row('진동', null, U.toggle(d.vibrate, '진동', (v) => { d.vibrate = v; }), { lead: h('span', { class: 'row-ic' }, icon('vibrate', 20)) }),
        h('div', { class: 'row col' },
          h('span', { class: 'row-txt' }, h('span', { class: 'row-l', text: '스누즈 간격' }), h('span', { class: 'row-d', text: '한 번 울릴 때 최대 3회까지' })),
          U.segmented('스누즈 간격', [5, 10, 15].map((n) => ({ value: n, label: n + '분' })), d.snoozeMin, (v) => set('snoozeMin', v))))),
      U.section('다음 울림', h('div', { class: 'next-list' },
        h('ol', { class: 'next3' }, nxt.map((t, i) => h('li', { class: 'n3' + (i === 0 ? ' first' : '') },
          h('span', { class: 'n3-dot', 'aria-hidden': 'true' }),
          h('span', { class: 'n3-day', text: St.dayWord(t) }),
          h('span', { class: 'n3-time', text: St.fmt(t.getHours(), t.getMinutes()) })))),
        h('p', { class: 'next-dev' }, icon('phone', 18), h('span', { text: '울릴 기기: 이 기기 · ' + (d.kind === 'group' ? (d.joined ? '참여 중' : '참여를 켜면 울려요') : '로그인 없이도 울려요') })))),
      h('div', { class: 'foot-space' }),
    ], [
      h('div', { class: 'footer' }, U.btn(isNew ? '알람 만들기' : '저장', { cls: 'big', onclick: () => A().act.saveDraft() })),
    ]);
  }

  /* ───────── 08 함께 ───────── */
  function groups() {
    const S = A().S;
    const head = h('header', { class: 'tab-head' },
      h('div', null, h('h1', { class: 'display', tabindex: '-1', text: '함께' }), h('p', { class: 'tab-sub', text: '같은 아침을 맞는 사람들' })),
      h('button', { type: 'button', class: 'me-btn small', 'aria-label': '프로필', onclick: () => A().go('profile') }, S.loggedIn ? U.avatar(S.me.name, S.me.color, 44) : h('span', { class: 'me-ic' }, icon('user', 22))));
    if (!S.loggedIn) {
      return page('pg-groups', [head,
        h('div', { class: 'empty-art' }, Art.together({ rise: true })),
        h('div', { class: 'pad center' },
          h('h2', { class: 'title-s', text: '그룹은 계정이 있으면 시작할 수 있어요' }),
          h('p', { class: 'lede', text: '만 16세 이상이면 Google 계정으로 함께할 수 있어요. 로그인하지 않아도 이 기기 알람은 그대로 울려요.' }),
          U.btn('계정으로 시작하기', { cls: 'big', onclick: (e) => A().sheet('age', { then: 'groups' }, e.currentTarget) }),
          U.linkBtn('초대 링크를 받았어요', () => A().go('invite', { id: 'inv1' }))),
        h('div', { class: 'tab-space' })], [U.tabbar('groups')]);
    }
    const invites = S.invites.map((iv) => h('div', { class: 'invite-card' },
      h('div', { class: 'ic-top' }, U.avatar(iv.inviter, iv.inviterColor, 36), h('p', { class: 'ic-from', text: iv.inviter + ' 님이 초대했어요' })),
      h('p', { class: 'ic-name', text: iv.group }),
      h('p', { class: 'ic-meta', text: '멤버 ' + iv.members + '명 · ' + iv.expires }),
      U.btn('살펴보기', { kind: 'dark', onclick: () => A().go('invite', { id: iv.id }) }),
      h('div', { class: 'ic-art', 'aria-hidden': 'true' }, Art.together())));
    const cards = S.groups.map((g) => {
      const alarms = S.alarms.filter((a) => a.groupId === g.id);
      const joined = alarms.filter((a) => a.joined);
      const nx = alarms.map((a) => St.nextRing(a)).filter(Boolean).sort((x, y) => x - y)[0];
      return h('button', { type: 'button', class: 'gcard tint-' + g.emblem, dataset: { gid: g.id }, onclick: (e) => A().go('group', { id: g.id }, 'hero', e.currentTarget.querySelector('.gcard-art')) },
        h('span', { class: 'gcard-txt' },
          h('span', { class: 'gcard-name', text: g.name }),
          h('span', { class: 'gcard-meta', text: nx ? '다음 · ' + St.dayWord(nx) + ' ' + St.fmt(nx.getHours(), nx.getMinutes()) : '예정된 알람 없음' }),
          h('span', { class: 'gcard-foot' }, U.avatarStack(g.members), h('span', { text: '멤버 ' + g.members.length + '명' })),
          h('span', { class: 'gcard-join' }, icon('sun', 16), h('span', { text: '내 참여 ' + joined.length + '/' + alarms.length }))),
        h('span', { class: 'gcard-art' }, Art.emblem(g.emblem, 132)));
    });
    return page('pg-groups', [head,
      invites.length ? h('div', { class: 'pad-x stack' }, invites) : null,
      h('div', { class: 'pad-x stack' }, cards),
      h('div', { class: 'pad-x' }, U.btn('새 그룹 만들기', { kind: 'soft', icon: 'plus', onclick: () => A().toast('제안: 그룹 만들기 흐름은 이 시안에서 생략했어요(PRD FR-005 범위)') })),
      h('div', { class: 'tab-space' })], [U.tabbar('groups')]);
  }

  /* ───────── 09 그룹 상세 ───────── */
  const STATUS = {
    dismissed: (m) => ['해제했어요', m.at, 'ok'],
    applied: (m) => ['그룹 해제가 적용됐어요', (m.by ? m.by + ' · ' : '') + m.at, 'lilac'],
    snoozed: (m) => ['스누즈 중', m.at, 'accent'],
    waiting: () => ['기다리는 중', '', 'plain'],
    pending: () => ['그룹 해제 전달 중', '', 'warn'],
  };
  function group() {
    const S = A().S, ui = A().ui;
    const g = groupOf(ui.params.id) || S.groups[0];
    if (!g) return groups();
    const alarms = S.alarms.filter((a) => a.groupId === g.id);
    const cur = alarms.find((a) => a.joined) || alarms[0];
    const pub = g.members.filter((m) => m.share);
    const hidden = g.members.length - pub.length;
    const meRow = g.myShare && S.myStatus && S.myStatus[g.id] ? [{ name: S.me.name + ' (나)', color: S.me.color, ...S.myStatus[g.id] }] : [];
    const memberRows = [...meRow, ...pub].map((m) => {
      const [t, sub, tone] = (STATUS[m.status] || STATUS.waiting)(m);
      return h('li', { class: 'mrow' }, U.avatar(m.name, m.color, 40),
        h('span', { class: 'mrow-n', text: m.name }),
        h('span', { class: 'mrow-s tone-' + tone }, h('span', { text: t }), sub ? h('span', { class: 'mrow-at', text: sub }) : null));
    });
    return page('pg-group', [
      h('div', { class: 'gd-hero tint-' + g.emblem },
        U.roundBtn('back', '뒤로', () => A().back(), 'on-art'),
        h('div', { class: 'gd-art vt-hero' }, Art.emblem(g.emblem, 168))),
      h('div', { class: 'gd-head center' },
        h('h1', { class: 'title', tabindex: '-1', text: g.name }),
        h('p', { class: 'muted', text: '멤버 ' + g.members.length + '명 · ' + (g.role === 'owner' ? '내가 만든 그룹' : g.role === 'admin' ? '관리자' : '멤버') + ' · ' + g.zone }),
        h('div', { class: 'chip-row center' },
          U.chip('멤버·초대', { icon: 'users', onclick: (e) => A().sheet('members', { id: g.id }, e.currentTarget) }),
          U.chip(g.myShare ? '내 응답 공개 중' : '내 응답 비공개', { icon: g.myShare ? 'sun' : 'lock', onclick: () => document.getElementById('gd-share')?.focus() }))),
      cur ? U.section('지금 회차', h('div', { class: 'card now-card' },
        h('div', { class: 'now-head' },
          h('p', { class: 'now-t' }, h('span', { text: cur.name }), h('span', { class: 'now-time', text: St.fmt(cur.h, cur.m) })),
          h('p', { class: 'now-up', text: g.updated + ' 업데이트' })),
        h('ul', { class: 'mlist' }, memberRows),
        hidden ? h('p', { class: 'mrow hidden-row' }, h('span', { class: 'hid-ic', 'aria-hidden': 'true' }, icon('lock', 18)), h('span', { text: hidden + '명은 현황 비공개예요' })) : null,
        U.note('해제는 기상 증명이 아니에요. 공개를 켠 멤버의 해제·스누즈만 보여요.', 'plain')), { sub: '정확한 수면 상태나 순위는 보여 주지 않아요.' }) : null,
      U.section('알람', h('ul', { class: 'card-list' }, alarms.map((a) => h('li', { class: 'row arow' },
        h('button', { type: 'button', class: 'arow-main', onclick: () => A().go('edit', { id: a.id }), 'aria-label': St.fmt(a.h, a.m) + ' ' + a.name + ' 편집' },
          Art.emblem(a.emblem, 44),
          h('span', { class: 'row-txt' }, h('span', { class: 'arow-time', text: St.fmt(a.h, a.m) }), h('span', { class: 'row-d', text: a.name + ' · ' + St.daysLabel(a.days) }))),
        U.toggle(a.joined, a.name + ' 내 참여', (v, el) => A().act.toggleAlarm(a.id, v, el)))))),
      U.section('나의 설정', h('div', { class: 'card-list' },
        U.row('내 해제·스누즈를 그룹에 공개', '기본 꺼짐 · 끄면 지난 기록도 그룹에서 숨겨요', U.toggle(g.myShare, '내 해제·스누즈를 그룹에 공개', (v, el) => A().act.share(g.id, v, el), { confirm: true, id: 'gd-share' })),
        U.row('그룹 나가기', null, null, { cls: 'danger', onclick: (e) => A().sheet('leave', { id: g.id }, e.currentTarget) }))),
      h('div', { class: 'foot-space' }),
    ]);
  }

  /* ───────── 10 초대 미리보기 ───────── */
  function invite() {
    const S = A().S, ui = A().ui;
    const iv = S.invites.find((x) => x.id === ui.params.id) || S.invites[0] || window.Store.demoSeed().invites[0];
    return page('pg-invite', [
      h('div', { class: 'iv-art tint-road' }, U.roundBtn('back', '뒤로', () => A().back(), 'on-art'), Art.together({ rise: true })),
      h('div', { class: 'ob-panel arched' },
        h('p', { class: 'kicker', 'data-rise': '' }, icon('sparkle', 16), h('span', { text: '초대장' })),
        h('h1', { class: 'title', tabindex: '-1', 'data-rise': '' }, iv.inviter + ' 님이 ‘' + iv.group + '’에 초대했어요'),
        h('div', { class: 'chip-row', 'data-rise': '' }, U.chip('멤버 ' + iv.members + '명', { icon: 'users' }), U.chip('알람 ' + iv.alarms.length + '개', { icon: 'bell' }), U.chip(iv.expires, { icon: 'history' })),
        h('ul', { class: 'promise', 'data-rise': '' },
          promise('user', '표시 이름이 멤버에게 보여요', '가입 단계에서 바꿀 수 있어요.'),
          promise('moon', '알람은 모두 꺼진 채로 시작해요', '받고 싶은 알람만 직접 켜요. 링크만으로는 가입되지 않아요.'),
          promise('lock', '내 해제·스누즈는 기본 비공개예요', '공개를 켤 때만 그룹에 보여요.')),
        h('div', { class: 'ob-actions', 'data-rise': '' },
          U.btn('가입하기', { cls: 'big', onclick: (e) => S.loggedIn ? A().go('join', { id: iv.id, step: 1 }) : A().sheet('age', { then: 'join', id: iv.id }, e.currentTarget) }),
          U.linkBtn('지금은 괜찮아요', () => A().back()))),
    ]);
  }
  function promise(ic, t, d) {
    return h('li', { class: 'pr' }, h('span', { class: 'pr-ic', 'aria-hidden': 'true' }, icon(ic, 20)), h('span', { class: 'pr-txt' }, h('span', { class: 'pr-t', text: t }), h('span', { class: 'pr-d', text: d })));
  }

  /* ───────── 11 가입 단계 ───────── */
  function join() {
    const S = A().S, ui = A().ui;
    const iv = S.invites.find((x) => x.id === ui.params.id) || S.invites[0];
    if (!iv) return groups();
    const j = ui.join || (ui.join = { name: S.me.name, picks: [], share: false });
    const step = ui.params.step || 1;
    let body;
    if (step === 1) {
      const inp = h('input', { class: 'field', id: 'jn-name', type: 'text', maxlength: '20', value: j.name, autocomplete: 'off' });
      inp.addEventListener('input', () => { j.name = inp.value; });
      body = [h('h1', { class: 'title', tabindex: '-1', text: '멤버에게 어떻게 보일까요?' }),
        h('p', { class: 'lede', text: '이름은 이 그룹 멤버에게만 보여요.' }),
        h('div', { class: 'jn-preview' }, U.avatar(j.name || '?', S.me.color, 72)),
        h('label', { class: 'field-wrap', for: 'jn-name' }, h('span', { class: 'field-l', text: '표시 이름' }), inp)];
    } else if (step === 2) {
      body = [h('h1', { class: 'title', tabindex: '-1', text: '어떤 알람을 받을까요?' }),
        h('p', { class: 'lede', text: '모두 꺼져 있어요. 받고 싶은 알람만 골라 주세요. 나중에 바꿀 수 있어요.' }),
        h('ul', { class: 'pick-list' }, iv.alarms.map((a) => {
          const on = j.picks.includes(a.id);
          return h('li', null, h('button', { type: 'button', class: 'pick' + (on ? ' on' : ''), role: 'checkbox', 'aria-checked': String(on),
            onclick: () => { j.picks = on ? j.picks.filter((x) => x !== a.id) : [...j.picks, a.id]; A().render(); } },
          Art.emblem(a.emblem, 48),
          h('span', { class: 'row-txt' }, h('span', { class: 'pick-time', text: St.fmt(a.h, a.m) }), h('span', { class: 'row-d', text: a.name + ' · ' + St.daysLabel(a.days) })),
          h('span', { class: 'pick-check', 'aria-hidden': 'true' }, icon('check', 18))));
        }))];
    } else {
      body = [h('h1', { class: 'title', tabindex: '-1', text: '내 해제·스누즈를 보여 줄까요?' }),
        h('p', { class: 'lede', text: '공개해도 정확한 수면 상태나 순위는 보이지 않아요. 언제든 바꿀 수 있어요.' }),
        U.choiceCards('응답 공개', [
          { value: false, label: '공개하지 않을래요', desc: '기본값 · 그룹에는 ‘현황 비공개’로만 보여요', art: Art.emblem('moon', 40) },
          { value: true, label: '공개할게요', desc: '해제·스누즈 시각이 멤버에게 보여요', art: Art.emblem('sunhill', 40) },
        ], j.share, (v) => { j.share = v; A().render(); })];
    }
    return page('pg-join', [
      U.topbar(null, { onBack: () => (step > 1 ? A().go('join', { id: iv.id, step: step - 1 }, 'back') : A().back()), right: U.steps(3, step, '가입 단계') }),
      h('div', { class: 'join-art tint-' + iv.emblem }, step === 3 ? Art.windowScene() : step === 2 ? Art.emblem(iv.emblem, 136) : Art.together()),
      h('div', { class: 'pad' }, h('p', { class: 'kicker' }, icon('users', 16), h('span', { text: iv.group })), body),
      h('div', { class: 'foot-space' }),
    ], [
      h('div', { class: 'footer' }, step < 3
        ? U.btn('다음', { cls: 'big', onclick: () => A().go('join', { id: iv.id, step: step + 1 }, 'step') })
        : U.btn('가입 마치기', { cls: 'big', onclick: () => A().act.finishJoin(iv.id) })),
    ]);
  }

  /* ───────── 12 기록 ───────── */
  const KIND = {
    dismiss: (e) => ['해제', SCOPE[e.scope] || '내 기기만', 'sun', 'ok'],
    snooze: () => ['스누즈', '내 기기만', 'zz', 'accent'],
    timeout: () => ['자동 종료', '응답 없음', 'moon', 'plain'],
    unknown: () => ['결과 미확인', '기기 보고가 아직 없어요', 'info', 'warn'],
    groupCmd: () => ['그룹 해제가 적용됨', '내 응답 아님', 'users', 'lilac'],
    test: (e) => ['시험 울림', e.heard === false ? '안 들렸어요' : e.heard ? '잘 들렸어요' : '확인 전', 'bell', 'honey'],
  };
  const FILTERS = [['all', '전체'], ['dismiss', '해제'], ['snooze', '스누즈'], ['timeout', '미응답'], ['groupCmd', '그룹 해제'], ['test', '시험']];
  function history() {
    const S = A().S, ui = A().ui;
    const f = ui.histFilter || 'all';
    const list = S.history.filter((e) => f === 'all' || e.kind === f || (f === 'timeout' && e.kind === 'unknown')).sort((a, b) => b.at - a.at);
    // 이번 주(월~일) 요약
    const now = new Date(); const start = new Date(now); start.setHours(0, 0, 0, 0); start.setDate(now.getDate() - 6);
    const week = [...Array(7)].map((_, i) => {
      const d0 = new Date(start); d0.setDate(start.getDate() + i); const d1 = new Date(d0); d1.setDate(d0.getDate() + 1);
      const evs = S.history.filter((e) => e.at >= d0 && e.at < d1 && e.kind !== 'test');
      const k = evs.some((e) => e.kind === 'dismiss') ? 'dismiss' : evs.some((e) => e.kind === 'groupCmd') ? 'groupCmd' : evs.some((e) => e.kind === 'snooze') ? 'snooze' : evs.some((e) => e.kind === 'timeout' || e.kind === 'unknown') ? 'timeout' : null;
      return { d0, k, today: d0.toDateString() === now.toDateString(), future: d0 > now };
    });
    const WK = { dismiss: ['sun', '해제'], snooze: ['zz', '스누즈'], groupCmd: ['users', '그룹 해제'], timeout: ['moon', '응답 없음'] };
    const byDay = new Map();
    list.forEach((e) => { const k = new Date(e.at).toDateString(); if (!byDay.has(k)) byDay.set(k, []); byDay.get(k).push(e); });
    return page('pg-history', [
      h('header', { class: 'tab-head' }, h('div', null, h('h1', { class: 'display', tabindex: '-1', text: '기록' }), h('p', { class: 'tab-sub', text: '내 기록은 나만 봐요' }))),
      h('div', { class: 'pad-x' }, h('div', { class: 'week card' },
        h('p', { class: 'week-t', text: '최근 7일의 아침' }),
        h('ol', { class: 'week-row' }, week.map((w) => h('li', { class: 'wk' + (w.today ? ' today' : '') + (w.k ? ' k-' + w.k : '') + (w.future ? ' future' : '') },
          h('span', { class: 'wk-c', 'aria-hidden': 'true' }, w.k ? icon(WK[w.k][0], 18) : null),
          h('span', { class: 'wk-l', text: w.today ? '오늘' : St.DAY[w.d0.getDay()] }),
          h('span', { class: 'sr', text: St.DAY_FULL[w.d0.getDay()] + ': ' + (w.k ? WK[w.k][1] : '기록 없음') })))),
        h('p', { class: 'week-note', text: '해제는 기상 증명이 아니에요. 연속 기록이나 점수는 매기지 않아요.' }))),
      h('div', { class: 'chip-scroll', role: 'radiogroup', 'aria-label': '기록 거르기' }, FILTERS.map(([k, l]) =>
        h('button', { type: 'button', role: 'radio', 'aria-checked': String(f === k), class: 'chip' + (f === k ? ' on' : ''), onclick: () => { ui.histFilter = k; A().render(); } }, h('span', { text: l })))),
      list.length ? h('div', { class: 'pad-x' }, [...byDay.entries()].map(([k, evs]) => h('section', { class: 'hday' },
        h('h2', { class: 'hday-t', text: St.dayWord(new Date(k)) }),
        h('ul', { class: 'hlist' }, evs.map((e) => {
          const [t, sub, ic, tone] = KIND[e.kind](e);
          const at = new Date(e.at);
          return h('li', { class: 'hrow' },
            h('span', { class: 'hrow-art' }, Art.emblem(e.emblem, 52), h('span', { class: 'hrow-k tone-' + tone, 'aria-hidden': 'true' }, icon(ic, 14))),
            h('span', { class: 'row-txt' }, h('span', { class: 'row-l', text: e.name }), h('span', { class: 'row-d', text: t + ' · ' + sub + ' · ' + e.src })),
            h('span', { class: 'hrow-time', text: St.fmt(at.getHours(), at.getMinutes()) }));
        })))))
        : h('div', { class: 'pad center empty' }, h('div', { class: 'empty-art small' }, Art.windowScene()), h('p', { class: 'title-s', text: '아직 기록이 없어요' }), h('p', { class: 'muted', text: '알람이 울리고 해제하거나 스누즈하면 여기에 남아요.' })),
      h('div', { class: 'tab-space' }),
    ], [U.tabbar('history')]);
  }

  /* ───────── 13 프로필·울림 준비 ───────── */
  const READY = [
    ['notif', '알림', '울릴 때 화면과 소리를 보여 줘요'],
    ['exact', '정확한 알람', '제시각에 울리도록 예약해요'],
    ['fsi', '전체 화면 알림', '잠금 화면 위에 해제 버튼을 띄워요'],
    ['battery', '배터리 최적화 예외', '제조사 절전이 알람을 막지 않게'],
    ['dnd', '방해 금지 중에도 울리기', '알람은 방해 금지보다 우선해요'],
  ];
  function profile() {
    const S = A().S, ui = A().ui;
    return page('pg-profile', [
      h('div', { class: 'pf-head' }, Art.arcs(), U.roundBtn('back', '뒤로', () => A().back(), 'on-art'),
        h('div', { class: 'pf-av' }, S.loggedIn ? U.avatar(S.me.name, S.me.color, 88) : h('span', { class: 'avatar av-honey', style: { '--av': '88px' } }, icon('user', 36)))),
      h('div', { class: 'center pad-x' },
        h('h1', { class: 'title', tabindex: '-1', text: S.loggedIn ? S.me.name : '로그인 없이 쓰는 중' }),
        h('p', { class: 'muted', text: S.loggedIn ? 'Google 계정 · 만 16세 이상 확인' : '알람은 이 기기에만 있어요' }),
        !S.loggedIn ? U.btn('계정으로 시작하기', { kind: 'soft', sub: '만 16세 이상 · Google', onclick: (e) => A().sheet('age', { then: 'profile' }, e.currentTarget) }) : null),
      U.section('울림 준비', h('ul', { class: 'card-list ready' }, READY.map(([k, t, d]) => {
        const ok = S.ready[k];
        return h('li', { class: 'row' },
          h('span', { class: 'rd-dot ' + (ok ? 'ok' : 'warn'), 'aria-hidden': 'true' }, icon(ok ? 'check' : 'alert', 16)),
          h('span', { class: 'row-txt' }, h('span', { class: 'row-l', text: t }), h('span', { class: 'row-d', text: ok ? d : '꺼져 있어요 · ' + d })),
          ok ? h('span', { class: 'rd-ok', text: '좋아요' }) : U.btn('켜기', { kind: 'pill', aria: t + ' 켜기', onclick: (e) => (k === 'notif' ? A().sheet('sysNotif', {}, e.currentTarget) : A().sheet('fix', { key: k, t, d }, e.currentTarget)) }));
      })), { id: 'sec-ready' }),
      h('div', { class: 'pad-x' }, h('div', { class: 'test-card' },
        Art.bell(),
        h('div', { class: 'tc-txt' },
          h('p', { class: 'tc-t', text: '1분 시험 울림' }),
          h('p', { class: 'tc-d', text: ui.testCount ? ui.testCount + '초 뒤 울려요…' : '실제로 들리는지 확인해요. 시안에서는 5초 뒤에 울려요.' })),
        U.btn(ui.testCount ? '기다리는 중' : '시작', { kind: 'pill', disabled: !!ui.testCount, onclick: () => A().act.startTest() }))),
      U.section('알람 받을 기기', h('ul', { class: 'card-list' }, S.devices.map((d) => h('li', { class: 'row' },
        h('span', { class: 'row-ic' }, icon(d.kind === 'web' ? 'globe' : d.kind, 20)),
        h('span', { class: 'row-txt' }, h('span', { class: 'row-l', text: d.name }), h('span', { class: 'row-d', text: d.web ? '알람을 울리지 않는 관리 전용 · ' + d.seen : d.rev + ' · ' + d.seen })),
        d.web ? null : U.toggle(d.on, d.name + ' 알람 받기', (v) => { d.on = v; A().save(); })))), { sub: '알람을 받는 기기는 계정당 최대 5대예요.' }),
      U.section('설정', h('div', { class: 'card-list' },
        U.row('언어', '한국어', null, { onclick: () => A().toast('ko/en 전환은 기존 시안(design/)에서 볼 수 있어요') }),
        U.row('시간 표시', '24시간 · 지역 형식 대한민국', null, { onclick: () => A().toast('12/24시간·지역 형식 분리는 기존 시안 참고') }),
        U.row('기본 시간대', 'Asia/Seoul', null, { onclick: () => A().toast('시간대 시트는 기존 시안 참고') }))),
      U.section('내 데이터', h('div', { class: 'card-list' },
        U.row('내 데이터 내보내기', 'JSON · 내 정의·설정·응답만', null, { onclick: () => A().act.exportJson() }),
        U.row('운영자·문의', '발행 전 입력 예정', null, { onclick: () => A().toast('운영자·문의 이메일은 발행 전에 채워요') }),
        S.loggedIn ? U.row('계정 삭제', '다시 인증한 뒤 단계별로 진행돼요', null, { cls: 'danger', onclick: () => A().toast('계정 삭제 단계 화면은 기존 시안 참고(재인증 → 진행 상태)') }) : null)),
      h('div', { class: 'foot-space' }),
    ]);
  }

  window.Screens = { onboard, permission, firstAlarm, today, edit, groups, group, invite, join, history, profile, page, brandMark, SCOPE };
})();
