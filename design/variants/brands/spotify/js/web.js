/* web.js — 웹 관리(조회·관리 전용, 울림·해제·스누즈 UI 없음) */
'use strict';
(function () {
  const { h, icon } = LA;
  const V = LA.V;

  function applyText(a, w) {
    const st = w.apply[a.id];
    if (a.kind === 'group' && !a.joined) return [null, '참여 안 함 · 예약 없음'];
    if (!LA.isOn(a)) return [null, '꺼짐 · 예약 없음'];
    if (st === 'pending' || a.syncPending) return ['warn', '적용 대기 · Pixel 8'];
    if (st === 'applied') return ['acc', '적용됨 · Pixel 8 rev 14'];
    return ['acc', '적용됨 · Pixel 8 rev 13'];
  }
  function scheduleTable(list, w) {
    return h('table', { class: 'w-table' },
      h('thead', null, h('tr', null, ['#', '알람', '다음 울림(서버 계산) · Android 적용', '켜기·참여'].map((t) => h('th', { scope: 'col' }, t)))),
      h('tbody', null, list.map((a, i) => {
        const n = LA.isOn(a) ? LA.nextOccurrence(a) : null;
        const g = a.kind === 'group' ? LA.groupOf(LA.S, a) : null;
        const [cls, at] = applyText(a, w);
        return h('tr', { class: 'r' + (w.sel === a.id ? ' sel' : '') },
          h('td', { class: 'tnum' }, String(i + 1)),
          h('td', null, h('button', { class: 'rowbtn', id: 'w-row-' + a.id, onclick: () => select(a.id), 'aria-label': a.name + ' ' + LA.fmtTime(a.h, a.m) + ' 편집 패널 열기' },
            h('span', { class: 'thumb' }, LA.alarmCover(a)),
            h('span', { class: 'tt' }, h('span', null, h('b', null, h('span', { class: 'tm' }, LA.fmtTime(a.h, a.m)), ' ' + a.name), h('span', null, (g ? '그룹 · ' + g.name : '개인') + ' · ' + LA.fmtDays(a.days)))))),
          h('td', { class: 'nx' }, h('span', { class: 'tnum' }, n ? LA.fmtDate(n) + ' ' + LA.fmtTime(a.h, a.m) : '—'),
            h('span', { class: 'bdg ' + (cls || 'off') }, at)),
          h('td', null, V.sw(LA.isOn(a), a.name + (a.kind === 'group' ? ' 내 참여' : ' 켜기'), (v) => {
            if (a.kind === 'group') a.joined = v; else a.enabled = v;
            pend(a.id); LA.commit(); LA.later(LA.render, 260);
          }, { id: 'w-sw-' + a.id })));
      })));
  }
  function pend(id) {
    const w = LA.ui.web;
    w.apply[id] = 'pending';
    setTimeout(() => { if (w.apply[id] === 'pending') { w.apply[id] = 'applied'; if (LA.ui.route.screen === 'web') LA.render(); } }, 2200);
  }
  function select(id) {
    const w = LA.ui.web, a = LA.S.alarms.find((x) => x.id === id);
    w.sel = id; w.draft = JSON.parse(JSON.stringify(a));
    LA.render();
    const f = document.getElementById('w-d-close'); if (f) f.focus();
  }

  V.web = function () {
    const s = LA.S, u = LA.ui, w = u.web;
    const lf = w.filter;
    const libItems = s.alarms.filter((a) => lf === 'all' || a.kind === lf);
    const lib = h('div', { class: 'w-panel w-lib', role: 'navigation', 'aria-label': '내 일정' },
      h('h2', null, icon('list', 20), '내 일정'),
      V.chips('일정 필터', [['all', '전체'], ['personal', '개인'], ['group', '그룹']], lf, (v) => { w.filter = v; LA.render(); }, 'wf-'),
      h('ul', { class: 'rows' },
        h('li', { class: 'row' + (w.view === 'schedules' && !w.sel ? ' sel' : '') }, h('button', { class: 'main', id: 'w-all', onclick: () => { w.view = 'schedules'; w.sel = null; LA.render(); } },
          h('span', { class: 'thumb sq-ic', vars: { '--ic-bg': '#C3B1FF', '--ic-fg': '#1A1233' } }, icon('today', 24)), h('span', { class: 'txt' }, h('div', { class: 't1' }, '모든 일정'), h('div', { class: 't2' }, '알람 ' + s.alarms.length + '개')))),
        libItems.map((a) => h('li', { class: 'row' + (w.sel === a.id ? ' sel' : '') }, h('button', { class: 'main', id: 'w-lib-' + a.id, onclick: () => { w.view = 'schedules'; select(a.id); } },
          h('span', { class: 'thumb' }, LA.alarmCover(a)), h('span', { class: 'txt' }, h('div', { class: 't1' }, LA.fmtTime(a.h, a.m) + ' ' + a.name), h('div', { class: 't2' }, (a.kind === 'group' ? '그룹' : '개인') + ' · ' + LA.fmtDays(a.days)))))),
        s.groups.map((g) => h('li', { class: 'row' + (w.view === g.id ? ' sel' : '') }, h('button', { class: 'main', id: 'w-g-' + g.id, onclick: () => { w.view = g.id; w.sel = null; LA.render(); } },
          h('span', { class: 'thumb round' }, LA.groupCover(g)), h('span', { class: 'txt' }, h('div', { class: 't1' }, g.name), h('div', { class: 't2' }, '그룹 · 멤버 ' + g.members.length + '명')))))));

    let main;
    const g = s.groups.find((x) => x.id === w.view);
    if (g) {
      const mine = u.mine[(s.alarms.find((a) => a.groupId === g.id && (a.id === 'g-run' || a.id === 'g-study')) || {}).id];
      main = h('div', { class: 'w-panel w-main' },
        h('div', { class: 'w-hero', vars: { '--tone': LA.groupTone(g) } }, h('span', { class: 'thumb' }, LA.groupCover(g)),
          h('div', null, h('div', { class: 'k' }, '그룹'), h('h1', { tabindex: '-1', class: 'scr-title' }, g.name), h('div', { class: 'm' }, '멤버 ' + g.members.length + '명 · 업데이트 ' + g.updated))),
        h('h2', { class: 'w-sec' }, '지금 회차 응답 (조회 전용)'),
        h('ul', { class: 'rows' }, g.members.map((m) => h('li', { class: 'w-gmember' }, V.avatar(m.name, 'lg', m.id === 'me'),
          h('div', { class: 'txt' }, h('b', null, m.id === 'me' ? '나 (' + m.name + ')' : m.name), h('span', null, m.role)), V.memberState(m, mine)))),
        h('p', { class: 'w-fine' }, '공개를 켠 멤버의 응답만 보여요. 해제는 기상 증명이 아니에요. 웹에서는 해제·스누즈를 할 수 없어요(서버도 거부: WEB_ACTION_NOT_SUPPORTED).'),
        h('h2', { class: 'w-sec' }, '알람'),
        scheduleTable(s.alarms.filter((a) => a.groupId === g.id), w));
    } else {
      const first = s.alarms[0];
      main = h('div', { class: 'w-panel w-main' },
        h('div', { class: 'w-hero', vars: { '--tone': first ? LA.alarmTone(first) : LA.tone('sun', 1, 7) } }, h('span', { class: 'thumb' }, first ? LA.alarmCover(first) : LA.cover('sun', 1, 7)),
          h('div', null, h('div', { class: 'k' }, '일정'), h('h1', { tabindex: '-1', class: 'scr-title' }, '알람 일정'),
            h('div', { class: 'm' }, '알람 ' + s.alarms.length + '개 · 다음 울림은 서버가 계산해요 · 표시 시간대 서울(Asia/Seoul)'))),
        s.alarms.length ? scheduleTable(lf === 'all' ? s.alarms : libItems, w)
          : h('div', { class: 'empty' }, h('h2', null, '아직 일정이 없어요'), h('p', null, 'Android 앱에서 만든 알람이 여기에 보여요.')));
    }

    if (!s.signedIn) {
      main = h('div', { class: 'w-panel w-main' }, h('div', { class: 'empty', style: { paddingTop: '120px' } }, icon('lock', 44),
        h('h2', { tabindex: '-1', class: 'scr-title' }, '웹 관리는 로그인이 필요해요'),
        h('p', null, '만 16세 이상 확인 후 Google로 로그인해요. 로그인 없이 쓰는 로컬 알람은 그 기기 앱에서만 보여요.')));
    }
    let drawer = null;
    const a = s.signedIn && w.sel && s.alarms.find((x) => x.id === w.sel);
    if (a) {
      const d = w.draft, grp = a.kind === 'group' ? LA.groupOf(s, a) : null, canDef = !grp || grp.role !== 'member';
      const [cls, at] = applyText(a, w);
      drawer = h('div', { class: 'w-panel w-drawer', role: 'region', 'aria-label': a.name + ' 편집' },
        h('div', { style: { display: 'flex', alignItems: 'center', gap: '8px' } }, h('h2', { style: { flex: 1 } }, a.name + ' 편집'),
          h('button', { class: 'iconbtn', id: 'w-d-close', 'aria-label': '편집 패널 닫기', onclick: () => { w.sel = null; LA.render(); } }, icon('close'))),
        h('div', { class: 'w-status' }, h('span', { class: 'bdg ' + (cls || 'off') }, at)),
        h('div', { class: 'field' }, h('span', { class: 'lbl' }, '시간'),
          h('div', { class: 'timein' },
            h('input', { type: 'number', min: '0', max: '23', value: LA.pad(d.h), id: 'w-h', 'aria-label': '시', disabled: !canDef, oninput: (e) => { const v = parseInt(e.target.value, 10); if (v >= 0 && v <= 23) d.h = v; } }),
            h('span', { class: 'colon', 'aria-hidden': 'true' }, ':'),
            h('input', { type: 'number', min: '0', max: '59', value: LA.pad(d.m), id: 'w-m', 'aria-label': '분', disabled: !canDef, oninput: (e) => { const v = parseInt(e.target.value, 10); if (v >= 0 && v <= 59) d.m = v; } }))),
        h('div', { class: 'field' }, h('span', { class: 'lbl', id: 'w-lbl-days' }, '반복'),
          h('div', { class: 'days', role: 'group', 'aria-labelledby': 'w-lbl-days' }, [1, 2, 3, 4, 5, 6, 0].map((dd) => h('button', { class: 'day', 'aria-pressed': String(d.days.includes(dd)), 'aria-label': LA.DAYS_FULL[dd], id: 'w-day-' + dd, disabled: !canDef,
            onclick: (e) => { d.days = d.days.includes(dd) ? d.days.filter((x) => x !== dd) : [...d.days, dd]; e.currentTarget.setAttribute('aria-pressed', String(d.days.includes(dd))); } }, h('i', null, LA.DAYS[dd]))))),
        h('div', { class: 'field' }, h('label', { for: 'w-name' }, '이름'), h('input', { class: 'input', id: 'w-name', maxlength: '30', value: d.name, disabled: !canDef, oninput: (e) => { d.name = e.target.value; } })),
        !canDef ? h('div', { class: 'note' }, icon('lock'), h('span', null, '일정은 Owner/Admin만 바꿀 수 있어요.')) : null,
        a.kind === 'group' ? h('div', { class: 'setrow', style: { paddingLeft: 0 } }, h('div', { class: 'txt' }, h('b', null, '이 알람에 참여'), h('span', null, '내 Android 기기에 예약돼요')),
          V.sw(d.joined, '이 알람에 참여', (v) => { d.joined = v; }, { id: 'w-d-join' })) : null,
        a.kind === 'group' ? h('div', { class: 'note' }, icon('info'), h('span', null, '다른 멤버의 해제·스누즈 수신 허용은 늦잠 위험 설명을 확인해야 해서 Android 앱에서만 바꿔요.')) : null,
        h('button', { class: 'pill accent block', id: 'w-save', style: { marginTop: '12px' }, onclick: () => {
          if (!(d.h >= 0 && d.h <= 23 && d.m >= 0 && d.m <= 59)) return;
          Object.assign(a, { h: d.h, m: d.m, days: d.days, name: (d.name || '').trim() || a.name, joined: d.joined });
          pend(a.id); LA.commit(); LA.render();
        } }, '저장'),
        h('p', { class: 'fine', style: { margin: '10px 0 0' } }, '저장하면 서버가 새 revision을 확정하고 Android 기기에 배포해요. 기기가 적용을 보고하면 ‘적용됨’으로 바뀌어요.'));
    }

    const ring = u.ring && !u.ring.test && s.alarms.find((x) => x.id === u.ring.id);
    const nx = LA.nextRing(s);
    const fa = ring || (nx && nx.alarm);
    const foot = h('div', { class: 'w-foot', role: 'region', 'aria-label': '현재 회차 (조회 전용)' },
      fa ? h('span', { class: 'thumb' }, LA.alarmCover(fa)) : null,
      h('div', { class: 'txt' }, h('b', null, ring ? '지금 울리는 회차 · ' + ring.name : nx ? '다음 울림 · ' + nx.alarm.name : '예정된 울림 없음'),
        h('span', null, ring ? LA.fmtTime(ring.h, ring.m) + ' · Android 기기에서 울리는 중' : nx ? LA.fmtDate(nx.at) + ' ' + LA.fmtTime(nx.alarm.h, nx.alarm.m) : '')),
      h('div', { class: 'mid' }, h('span', { class: 'trk', 'aria-hidden': 'true' }, h('i')), '현재 회차는 조회만 가능 — 해제·스누즈는 Android 앱에서'),
      h('div', { class: 'ro' }, '이 브라우저는 알람 기기가 아니에요'));

    return h('div', { class: 'webframe', role: 'region', 'aria-label': '웹 관리 화면(데스크톱)' },
      h('div', { class: 'w-top' }, h('span', { class: 'lg' }, LA.logo(24), 'let’s alarm'), h('span', { class: 'url' }, 'letsalarm.app/manage · 시안'),
        h('button', { class: 'pill ghost sm', id: 'w-back', onclick: () => { u.route = { screen: 'today', params: {} }; u.stack = []; LA.render(); } }, 'Android 시안으로'),
        V.avatar(s.me.name, '', true)),
      h('div', { class: 'w-banner', role: 'note' }, icon('info', 20), h('span', null, h('b', null, '이 브라우저는 알람을 울리지 않아요. '), '울림·해제·스누즈는 Android 앱에서만 해요. 여기서는 일정·참여·그룹·계정을 관리하고 허용된 현황만 봐요.')),
      h('div', { class: 'w-body' + (drawer ? '' : ' nodrawer') }, lib, main, drawer),
      foot);
  };
})();
