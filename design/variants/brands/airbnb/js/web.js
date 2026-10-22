/* 웹 관리(데스크톱). Airbnb 웹 Trips의 가로 카드 + 날짜 타임라인 + 경고 카드 패턴.
   정책: 이 브라우저는 알람을 울리지 않음 배너 고정, 해제·스누즈 UI 없음, 현황은 조회 전용. */
(function () {
  'use strict';
  const { h, icon, logo, sw, avatar, dot, badge } = UI;
  const St = Store;
  const status = {};   // alarmId → saving | pending | applied
  let tab = 'schedule';

  function render(root) {
    const A = window.App;
    const S = A.S;
    const rr = () => render(root);
    const alarms = S.alarms.map((a) => ({ a, t: St.active(a) ? St.nextRing(a) : null }))
      .sort((x, y) => (x.t ? x.t.getTime() : Infinity) - (y.t ? y.t.getTime() : Infinity));
    const tabletOff = S.devices.find((d) => d.kind === 'tablet' && !d.on);

    const nav = [['schedule', '일정'], ['groups', '그룹'], ['devices', '기기'], ['account', '계정·데이터']];
    const chrome = h('div', { class: 'b-chrome', 'aria-hidden': 'true' },
      h('span', { class: 'b-dots' }, h('i'), h('i'), h('i')), h('span', { class: 'b-url' }, 'letsalarm.app/schedule'));

    const top = h('header', { class: 'w-top' },
      h('div', { class: 'w-brand' }, logo(30), h('span', { class: 'w-word' }, 'let’s alarm')),
      h('nav', { class: 'w-nav', 'aria-label': '웹 관리 메뉴' }, nav.map(([k, l]) => h('button', {
        type: 'button', class: 'w-navbtn', 'aria-current': tab === k ? 'page' : null,
        onclick: () => { if (k === 'schedule' || k === 'groups') { tab = k; rr(); } else A.toast(`웹 ${l} 화면은 원 시안(design/) 참고 — 이 편에서는 생략`, 'info'); },
      }, l))),
      h('span', { class: 'w-user' }, S.loggedIn ? avatar(S.me, 36) : icon('user', 22)));

    const banner = h('div', { class: 'w-banner', role: 'note' }, icon('bell', 22),
      h('p', null, h('b', null, '이 브라우저는 알람을 울리지 않아요. '), '울림·해제·스누즈는 알람 기기(Android 앱)에서만 할 수 있어요. 웹은 일정·참여·그룹·계정 관리와 현황 조회만 해요.'));

    if (!S.loggedIn) {
      root.replaceChildren(chrome, h('div', { class: 'web' }, top, banner, h('main', { class: 'w-main' },
        h('section', { class: 'w-empty' }, h('div', { class: 'tiles', 'aria-hidden': 'true' }, ['globe', 'shield', 'users'].map((ic, i) => h('span', { class: 'tile tile-' + i }, icon(ic, 34)))),
          h('h1', { class: 'w-h1' }, '웹 관리는 로그인이 필요해요'),
          h('p', { class: 'meta' }, '만 16세 이상 확인 후 Google로 로그인하세요. 로그인하지 않은 알람은 그 기기에만 있어요.'),
          h('button', { type: 'button', class: 'btn btn-dark', onclick: () => A.toast('웹 로그인은 앱과 같은 16+ 확인 → Google(시안 생략)', 'info') }, '로그인')))));
      return;
    }

    const alerts = [];
    if (tabletOff) alerts.push(h('div', { class: 'alert-card' }, h('span', { class: 'alert-ic is-warn' }, icon('alert', 20)),
      h('div', { class: 'alert-txt' }, h('p', { class: 'alert-title' }, '태블릿은 알람 수신이 꺼져 있어요'), h('p', { class: 'meta' }, '켜려면 태블릿 앱에서 ‘알람 받을 기기’를 확인하세요. 계정당 5대까지.'))));
    S.alarms.filter((a) => a.pendingSync).forEach((a) => alerts.push(h('div', { class: 'alert-card' }, h('span', { class: 'alert-ic' }, icon('sync', 20)),
      h('div', { class: 'alert-txt' }, h('p', { class: 'alert-title' }, `‘${a.name}’ 변경이 Android 기기에 적용 대기 중이에요`), h('p', { class: 'meta' }, '서버에는 저장됐어요. 기기가 연결되면 적용 상태가 바뀌어요.')))));

    const statusChip = (a) => {
      const st = status[a.id];
      if (st === 'saving') return h('span', { class: 'chip-status is-wait' }, icon('sync', 16), '저장 중…');
      if (st === 'pending' || a.pendingSync) return h('span', { class: 'chip-status is-wait' }, icon('sync', 16), 'Android 적용 대기');
      return h('span', { class: 'chip-status is-ok' }, icon('check', 16), 'Android 적용됨 · rev 12');
    };

    const timeline = h('ol', { class: 'w-timeline' }, alarms.map(({ a, t }) => {
      const g = a.kind === 'group' ? S.groups.find((x) => x.id === a.groupId) : null;
      const on = St.active(a);
      return h('li', { class: 'w-tl-item' },
        h('div', { class: 'w-day', 'aria-hidden': 'true' }, t ? [h('span', null, St.DAY[t.getDay()]), h('b', null, String(t.getDate()))] : h('span', null, '—')),
        h('article', { class: 'w-card' + (on ? '' : ' is-off') },
          h('div', { class: 'w-card-photo' }, h('img', { src: St.PHOTOS[a.photo], alt: '', decoding: 'async' }),
            h('span', { class: 'photo-pill' }, g ? '그룹 · ' + g.name : '개인')),
          h('div', { class: 'w-card-body' },
            h('h2', { class: 'w-card-title' }, h('span', { class: 'w-time' }, St.fmt(a.h, a.m)), ' ', a.name),
            h('p', { class: 'meta' }, `${St.daysLabel(a.days)} · ${t ? `다음 울림 ${St.dayWord(t)} ${St.fmt(t.getHours(), t.getMinutes())} (Asia/Seoul)` : (a.kind === 'group' ? '참여하지 않음' : '꺼짐')}`,
              t ? h('span', { class: 'nowrap' }, ' · 서버 계산') : null),
            h('div', { class: 'w-card-foot' },
              statusChip(a),
              h('span', { class: 'w-toggle' }, h('span', { class: 'meta' }, a.kind === 'group' ? '내 참여' : '켜기'),
                sw({ checked: on, label: `${a.name} ${a.kind === 'group' ? '내 참여' : '켜기'}`, onChange: (v) => {
                  if (a.kind === 'group') a.joined = v; else a.enabled = v;
                  status[a.id] = 'saving'; St.save(S); rr();
                  setTimeout(() => { status[a.id] = 'pending'; rr(); }, 700);
                  setTimeout(() => { status[a.id] = 'applied'; rr(); A.toast(`‘${a.name}’ 변경이 Android에 적용됐어요`, 'check'); }, 2600);
                } }))))));
    }));

    const groupPanel = S.groups.map((g) => {
      const al = S.alarms.find((a) => a.groupId === g.id);
      return h('section', { class: 'w-panel', 'aria-label': `${g.name} 응답 현황` },
        h('div', { class: 'w-panel-head' }, h('h2', { class: 'w-h2' }, g.name), badge('조회 전용', 'muted')),
        h('p', { class: 'meta' }, al ? `오늘 ${St.fmt(al.h, al.m)} 회차 · 업데이트 ${g.updated}` : '현재 회차 없음'),
        h('ul', { class: 'w-resp' },
          h('li', null, avatar(S.me, 32), h('span', { class: 'w-resp-name' }, `${S.me.name} (나)`), g.myShare ? dot('muted', '공개 중') : h('span', { class: 'dotline is-private' }, '현황 비공개')),
          g.members.map((m) => h('li', null, avatar(m, 32), h('span', { class: 'w-resp-name' }, m.name),
            m.share ? (m.status === 'dismissed' ? dot('ok', `해제 · ${m.at}`) : m.status === 'applied' ? dot('info', `그룹 명령 적용 · ${m.at}`) : m.status === 'snoozed' ? dot('accent', `스누즈 · ${m.at}`) : m.status === 'pending' ? dot('warn', '적용 미확인') : dot('muted', '응답 없음'))
              : h('span', { class: 'dotline is-private' }, '현황 비공개')))),
        h('p', { class: 'w-panel-note' }, '해제는 기상 증명이 아니에요. 웹에서는 해제·스누즈를 보낼 수 없어요.'));
    });

    const main = h('main', { class: 'w-main' },
      h('div', { class: 'w-col' },
        h('h1', { class: 'w-h1' }, tab === 'schedule' ? '일정' : '그룹'),
        alerts,
        tab === 'schedule' ? timeline : h('div', { class: 'w-groups' }, groupPanel)),
      tab === 'schedule' ? h('aside', { class: 'w-side' }, groupPanel) : null);

    root.replaceChildren(chrome, h('div', { class: 'web' }, top, banner, main));
  }

  window.Web = { render };
})();
