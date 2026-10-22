/* 웹 관리(데스크톱). 알람을 울리지 않는 관리·조회 전용 — 해제·스누즈 버튼 없음(FR-029). */
(function () {
  'use strict';
  const { h, icon } = window.Dom;
  const U = window.UI;
  const St = window.Store;
  const Art = window.Art;
  const A = () => window.App;

  const STATUS = {
    applied: ['휴대폰에 적용됨', 'ok'],
    saving: ['저장하는 중…', 'plain'],
    pending: ['휴대폰 적용 대기', 'warn'],
  };

  function web() {
    const S = A().S, ui = A().ui;
    const ws = ui.webStatus || (ui.webStatus = {});
    const now = new Date();
    const act = S.alarms.filter(St.active);
    let best = null;
    act.forEach((a) => { const t = St.nextRing(a, now); if (t && (!best || t < best.t)) best = { a, t }; });
    const bg = best && best.a.kind === 'group' ? S.groups.find((g) => g.id === best.a.groupId) : null;

    const rows = [...S.alarms].sort((x, y) => x.h * 60 + x.m - (y.h * 60 + y.m)).map((a) => {
      const g = a.kind === 'group' ? S.groups.find((x) => x.id === a.groupId) : null;
      const st = ws[a.id] || (a.pendingSync ? 'pending' : 'applied');
      const nx = St.nextRing(a, now);
      const on = St.active(a);
      return h('li', { class: 'w-row' },
        Art.emblem(a.emblem, 52),
        h('div', { class: 'w-row-main' },
          h('p', { class: 'w-row-top' }, h('span', { class: 'w-time', text: St.fmt(a.h, a.m) }), h('span', { class: 'w-name', text: a.name })),
          h('p', { class: 'w-row-meta' }, h('span', { text: St.daysLabel(a.days) + ' · ' + (g ? g.name : '개인') }),
            h('span', { text: on && nx ? ' · 다음 ' + St.dayWord(nx) + ' ' + St.fmt(nx.getHours(), nx.getMinutes()) + '(서버 계산)' : ' · ' + (a.kind === 'group' ? '참여 안 함' : '꺼짐') }))),
        h('span', { class: 'badge tone-' + STATUS[st][1], role: 'status', text: STATUS[st][0] }),
        h('label', { class: 'w-tog' }, h('span', { class: 'w-tog-l', text: a.kind === 'group' ? '내 참여' : '켜기' }),
          U.toggle(on, a.name + (a.kind === 'group' ? ' 내 참여' : ' 켜기'), (v) => A().act.webToggle(a.id, v))),
        U.btn('편집', { kind: 'pill', aria: a.name + ' 편집', onclick: () => A().toast('편집 서랍(저장 → 적용 대기 → 적용됨)은 기존 시안 design/ 참고') }));
    });

    const g1 = S.groups[0];
    const groupCard = g1 ? h('section', { class: 'w-card', 'aria-labelledby': 'w-g' },
      h('div', { class: 'w-card-head' }, h('h2', { id: 'w-g', class: 'w-h2', text: g1.name + ' · 지금 회차' }), U.badge('조회 전용', 'plain')),
      h('ul', { class: 'mlist' }, g1.members.filter((m) => m.share).map((m) => {
        const T = { dismissed: ['해제했어요', 'ok'], applied: ['그룹 해제가 적용됐어요', 'lilac'], snoozed: ['스누즈 중', 'accent'], waiting: ['기다리는 중', 'plain'] }[m.status] || ['기다리는 중', 'plain'];
        return h('li', { class: 'mrow' }, U.avatar(m.name, m.color, 36), h('span', { class: 'mrow-n', text: m.name }), h('span', { class: 'mrow-s tone-' + T[1] }, h('span', { text: T[0] }), m.at ? h('span', { class: 'mrow-at', text: m.at }) : null));
      })),
      h('p', { class: 'mrow hidden-row' }, h('span', { class: 'hid-ic', 'aria-hidden': 'true' }, icon('lock', 18)), h('span', { text: g1.members.filter((m) => !m.share).length + '명은 현황 비공개예요' })),
      U.note('해제는 기상 증명이 아니에요. 웹에서는 해제·스누즈를 할 수 없어요.', 'plain')) : null;

    return h('div', { class: 'web' },
      h('header', { class: 'w-top' },
        h('p', { class: 'brand' }, window.Screens.brandMark(30), h('span', { text: 'let’s alarm' })),
        h('nav', { class: 'w-nav', 'aria-label': '웹 관리' }, [['일정', true], ['그룹'], ['기기'], ['계정·데이터']].map(([l, on]) =>
          h('button', { type: 'button', class: 'w-nav-b' + (on ? ' on' : ''), 'aria-current': on ? 'page' : null, onclick: on ? null : () => A().toast(l + ' 화면은 기존 시안(design/) 참고'), text: l }))),
        h('span', { class: 'w-me' }, U.avatar(S.me.name, S.me.color, 36), h('span', { text: S.me.name }))),
      h('div', { class: 'w-banner', role: 'note' },
        h('span', { class: 'w-banner-ic', 'aria-hidden': 'true' }, icon('moon', 22)),
        h('p', null, h('b', { text: '이 브라우저는 알람을 울리지 않아요.' }), h('span', { text: ' 해제·스누즈는 휴대폰에서만 할 수 있어요. 여기서는 일정과 참여를 관리해요.' }))),
      h('main', { class: 'w-main' },
        h('section', { class: 'w-hero' },
          h('div', { class: 'w-hero-txt' },
            h('h1', { class: 'w-h1', tabindex: '-1', text: St.greeting(now) + ', ' + S.me.name + ' 님' }),
            h('p', { class: 'w-lede', text: best ? '다음 알람은 ' + St.dayWord(best.t) + ' ' + St.fmt(best.a.h, best.a.m) + (bg ? ' · ' + bg.name : '') + '이에요.' : '켜진 알람이 없어요.' }),
            h('dl', { class: 'w-stats' },
              h('div', null, h('dt', { text: '켜진 알람' }), h('dd', { text: act.length + '개' })),
              h('div', null, h('dt', { text: '알람 받는 기기' }), h('dd', { text: S.devices.filter((d) => d.on && !d.web).length + '대' })),
              h('div', null, h('dt', { text: '그룹' }), h('dd', { text: S.groups.length + '개' })))),
          h('div', { class: 'w-hero-art' }, Art.sunrise({ rise: true, ground: false }))),
        h('section', { class: 'w-card', 'aria-labelledby': 'w-s' },
          h('div', { class: 'w-card-head' }, h('h2', { id: 'w-s', class: 'w-h2', text: '일정' }), h('p', { class: 'muted', text: '다음 울림은 서버가 계산해 보여 줘요' })),
          h('ul', { class: 'w-list' }, rows)),
        groupCard),
      h('div', { class: 'w-corner', 'aria-hidden': 'true' }, Art.cornerSun()));
  }

  window.Web = { web };
})();
