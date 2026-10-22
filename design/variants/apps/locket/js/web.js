/* web.js — 웹 관리(데스크톱): 그룹 일정 + 이번 회차 응답(조회 전용). 해제·스누즈 UI 없음, 상단 고정 배너. */
'use strict';
(function () {
  const { h, icon, avatar } = LA;
  const C = LA.c;
  const store = () => LA.store;
  const st = () => LA.store.state;
  const W = (LA.web = { gid: 'g-study', edit: null });

  W.render = function render(host) {
    host.replaceChildren();
    const gs = st().groups;
    if (!st().signedIn || !gs.length) {
      host.append(h('div', { class: 'web' }, banner(), h('div', { class: 'web-empty' }, LA.logo(48), h('h1', null, '웹 관리는 로그인 후 쓸 수 있어요'), h('p', null, '만 16세 이상 확인 후 Google 로그인 · 일정·참여·그룹·계정 관리 전용'))));
      return;
    }
    if (!gs.find((g) => g.id === W.gid)) W.gid = gs[0].id;
    const g = store().group(W.gid);
    const alarms = st().alarms.filter((a) => a.groupId === g.id);
    const members = store().members(g);
    const focus = alarms.find((a) => st().occ[a.id]) || alarms[0];
    const root = h('div', { class: 'web', 'data-sky': g.sky },
      banner(),
      h('div', { class: 'web-body' },
        h('nav', { class: 'web-rail', 'aria-label': '웹 관리 메뉴' },
          h('div', { class: 'web-brand' }, LA.logo(30), h('span', null, 'let’s alarm')),
          h('ul', { class: 'web-nav', role: 'list' },
            navItem('calendar', '그룹 일정', true), navItem('bell', '내 알람'), navItem('device', '기기'), navItem('user', '계정과 데이터')),
          h('p', { class: 'web-rail-h' }, '내 그룹'),
          h('ul', { class: 'web-groups', role: 'list' }, gs.map((x) => h('li', null, h('button', { type: 'button', class: 'web-g', 'aria-current': x.id === g.id ? 'page' : null, onclick: () => { W.gid = x.id; W.edit = null; render(host); } },
            LA.cluster(store().members(x), { size: 26, max: 3, label: x.name }), h('span', null, x.name))))),
          h('button', { type: 'button', class: 'web-back', onclick: () => LA.app.setView('app') }, icon('phone', 18), '앱 시안으로')),
        h('main', { class: 'web-main' },
          h('header', { class: 'web-head' },
            h('div', { class: 'web-head-faces' }, LA.cluster(members, { size: 48, max: 5, label: g.name + ' 멤버' })),
            h('div', null, h('h1', { class: 'web-title' }, g.name), h('p', { class: 'web-meta' }, '멤버 ' + members.length + '명 · 내 역할 ' + (g.role === 'admin' ? '관리자' : '멤버'))),
            h('button', { type: 'button', class: 'btn btn--soft', onclick: () => webToast(host, '초대 링크를 만들었어요(모사)') }, icon('userPlus', 18), h('span', null, '초대 링크'))),
          h('ul', { class: 'web-cards', role: 'list' }, alarms.map((a) => wcard(a, g, host))),
          h('section', { class: 'web-up', 'aria-labelledby': 'web-up-t' },
            h('h2', { class: 'web-up-title', id: 'web-up-t' }, '다음 울림 · 서버 계산'),
            h('ul', { class: 'web-up-list', role: 'list' }, upcoming(alarms).map((x) => h('li', { class: 'web-up-row', 'data-sky': x.a.sky },
              h('span', { class: 'web-up-dot', 'aria-hidden': 'true' }),
              h('span', { class: 'web-up-day' }, LA.dayLabel(x.d)),
              h('span', { class: 'web-up-time' }, LA.fmtDate(x.d)),
              h('span', { class: 'web-up-name' }, x.a.name),
              h('span', { class: 'web-up-st' + (x.a.joined ? '' : ' is-off') }, x.a.joined ? '내 기기 2대에 예약' : '참여 안 함 · 울리지 않음'))))),
          h('p', { class: 'web-foot' }, icon('info', 14), '시각·회차는 서버가 계산해 보여 줘요. 웹은 계획을 계산하지 않고, 알람을 울리지 않아요.')),
        h('aside', { class: 'web-aside', 'aria-label': W.edit ? '알람 편집' : '이번 회차 응답' }, W.edit ? editor(store().alarm(W.edit), g, host) : responses(focus, g))));
    host.append(root);
  };
  function upcoming(alarms) {
    const out = [];
    alarms.forEach((a) => { let from = new Date(); for (let i = 0; i < 4; i++) { const d = LA.nextOcc(a, from); if (!d) break; out.push({ a, d }); from = new Date(d.getTime() + 60000); } });
    return out.sort((x, y) => x.d - y.d).slice(0, 5);
  }
  function banner() {
    return h('div', { class: 'web-banner', role: 'note' }, icon('bellOff', 20),
      h('strong', null, '이 브라우저는 알람을 울리지 않아요.'), h('span', null, '해제와 스누즈는 휴대폰 앱에서만 할 수 있어요. 여기서는 일정·참여·그룹·계정만 관리해요.'));
  }
  function navItem(ic, label, on) {
    return h('li', null, h('button', { type: 'button', class: 'web-nav-i', 'aria-current': on ? 'page' : null, onclick: on ? null : () => webToast(document.querySelector('.web-host'), '이 시안은 그룹 일정 화면만 그렸어요') }, icon(ic, 20), h('span', null, label)));
  }
  function wcard(a, g, host) {
    const now = new Date();
    const n = LA.nextOcc(a, now);
    const apply = a.apply || 'applied';
    return h('li', { class: 'wcard2' + (W.edit === a.id ? ' is-sel' : ''), 'data-sky': a.sky },
      h('button', { type: 'button', class: 'wcard2-main', 'aria-label': LA.fmt(a.h, a.m) + ' ' + a.name + ' 편집', onclick: () => { W.edit = a.id; W.render(host); } },
        C.art(),
        h('span', { class: 'wcard2-time' }, LA.fmt(a.h, a.m)),
        h('span', { class: 'wcard2-name' }, a.name),
        h('span', { class: 'wcard2-days' }, LA.daysText(a.days) + (n ? ' · 다음 ' + LA.dayLabel(n, now) : ''))),
      h('div', { class: 'wcard2-foot' },
        h('span', { class: 'wstat wstat--' + apply }, apply === 'pending' ? h('span', { class: 'spinner', 'aria-hidden': 'true' }) : icon('check', 14), apply === 'pending' ? 'Android 적용 대기' : 'Android 적용됨 2/2'),
        h('span', { class: 'wcard2-join' }, h('span', { id: 'wj-' + a.id }, '참여'),
          C.switch(a.joined, () => { store().toggleActive(a.id); return true; }, { labelledby: 'wj-' + a.id }))));
  }
  function responses(a, g) {
    if (!a) return h('div', { class: 'web-panel' }, h('h2', null, '이번 회차 응답'), C.note('알람이 없어요'));
    const o = st().occ[a.id];
    const sum = store().summary(a);
    const rs = store().responses(a);
    return h('div', { class: 'web-panel' },
      h('p', { class: 'web-kicker' }, '조회 전용'),
      h('h2', { class: 'web-panel-title' }, '이번 회차 응답'),
      h('p', { class: 'web-panel-sub' }, LA.fmt(a.h, a.m) + ' ' + a.name + (o ? ' · 업데이트 ' + LA.fmtDate(new Date(o.updated || o.at)) : '')),
      h('p', { class: 'resp-sum' }, h('strong', null, '공개 멤버 ' + sum.pubResponded + '명 응답'), sum.privateCount ? h('span', { class: 'sum-lock' }, icon('lock', 13), '비공개 ' + sum.privateCount + '명') : null),
      h('ul', { class: 'resp-list', role: 'list' }, rs.map((r) => h('li', { class: 'resp' },
        avatar(r.p, { size: 44, state: o || r.st === 'private' ? r.st : null }),
        h('span', { class: 'resp-text' }, h('span', { class: 'resp-name' }, r.me ? '나 (' + r.p.name + ')' : r.p.name), h('span', { class: 'resp-sub' }, r.me ? (g.share ? '그룹에 공개 중' : '다른 멤버에게는 ‘비공개’') : (r.st === 'private' ? '응답 공개 꺼짐' : '응답 공개 켬'))),
        h('span', { class: 'resp-st', 'data-st': r.st }, r.st === 'private' ? icon('lock', 14) : null, r.st === 'private' ? '비공개' : (o ? LA.STATE_TEXT[r.st] : '—'),
          r.at && ['dismiss', 'snooze', 'group'].includes(r.st) ? h('span', { class: 'resp-at' }, ' ' + LA.fmtDate(new Date(r.at))) : null)))),
      C.note('해제는 기상 증명이 아니에요. 웹에서는 응답을 볼 수만 있고 해제·스누즈를 보낼 수 없어요.'));
  }
  function editor(a, g, host) {
    if (!a) { W.edit = null; return responses(null, g); }
    const locked = g.role !== 'admin';
    const d = { h: a.h, m: a.m, days: a.days.slice(), name: a.name };
    const num = (part, max, label) => {
      const inp = h('input', { class: 'web-num', type: 'number', min: '0', max: String(max), value: LA.pad(d[part]), 'aria-label': label, disabled: locked });
      inp.addEventListener('change', () => { const v = Math.max(0, Math.min(max, parseInt(inp.value, 10) || 0)); d[part] = v; inp.value = LA.pad(v); });
      return inp;
    };
    const nameIn = h('input', { class: 'field', type: 'text', value: d.name, 'aria-label': '알람 이름', maxlength: '24', disabled: locked });
    nameIn.addEventListener('input', () => { d.name = nameIn.value; });
    return h('div', { class: 'web-panel web-panel--edit' },
      h('div', { class: 'web-edit-head' }, h('h2', { class: 'web-panel-title' }, '알람 편집'), h('button', { type: 'button', class: 'cbtn', 'aria-label': '편집 닫기', onclick: () => { W.edit = null; W.render(host); } }, icon('close', 20))),
      locked ? C.note('이 그룹은 관리자만 일정을 바꿀 수 있어요. 내 참여만 바꿀 수 있어요.', { icon: 'lock' }) : null,
      h('div', { class: 'web-time', role: 'group', 'aria-label': '시각' }, num('h', 23, '시'), h('span', { 'aria-hidden': 'true' }, ':'), num('m', 59, '분')),
      h('label', { class: 'field-wrap' }, h('span', { class: 'field-label' }, '이름'), nameIn),
      h('div', { class: 'daychips daychips--web', role: 'group', 'aria-label': '반복 요일' }, [1, 2, 3, 4, 5, 6, 0].map((dd) => {
        const b = h('button', { type: 'button', class: 'daychip', 'aria-pressed': d.days.includes(dd) ? 'true' : 'false', 'aria-label': LA.DAYS_FULL[dd], disabled: locked }, LA.DAYS[dd]);
        b.addEventListener('click', () => { d.days = d.days.includes(dd) ? d.days.filter((x) => x !== dd) : d.days.concat(dd); b.setAttribute('aria-pressed', d.days.includes(dd) ? 'true' : 'false'); });
        return b;
      })),
      h('p', { class: 'web-hint' }, '수신 허용(원격 해제·스누즈)은 위험 설명이 필요해서 앱에서만 바꿔요.'),
      h('div', { class: 'web-actions' },
        C.btn('저장', () => {
          store().patch(() => { Object.assign(a, { h: d.h, m: d.m, days: d.days, name: d.name || a.name, apply: 'pending' }); }, 'web-save');
          webToast(host, '저장했어요 · Android 기기에 적용 대기');
          setTimeout(() => { store().patch(() => { a.apply = 'applied'; }, 'web-apply'); webToast(host, 'Android 기기 2대에 적용됐어요'); }, 1800);
        }, { kind: 'primary', disabled: locked }),
        C.btn('취소', () => { W.edit = null; W.render(host); }, { kind: 'ghost' })));
  }
  function webToast(host, text) {
    const old = document.querySelector('.web-toast'); if (old) old.remove();
    const t = h('div', { class: 'web-toast', role: 'status' }, text);
    (host || document.querySelector('.web-host')).append(t);
    if (!LA.motion.reduced()) LA.motion.anim(t, [{ opacity: 0, transform: 'translate(-50%, 16px)' }, { opacity: 1, transform: 'translate(-50%, 0)' }], { spring: 'pop' });
    setTimeout(() => t.remove(), 2600);
  }
})();
