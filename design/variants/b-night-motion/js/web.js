/* 시안 B 웹 관리(데스크톱 브라우저). 서버 projection 조회·일정/참여 관리만, 울림·해제·스누즈 UI 없음. */
(function () {
  'use strict';
  const B = window.B;
  const h = B.h, icon = B.icon;

  B.webPage = 'schedules';
  B.webFilter = 'all';
  B.webEdit = null;
  B.webGroup = null;

  function syncBadge(al) {
    const devs = B.state.devices.filter(d => d.kind === 'android' && d.receive);
    if (al.sync === 'pending') return h('span', { class: 'badge b-warn' }, al.kind === 'group' ? '저장됨 · Android 적용 대기' : 'Android 적용 대기');
    if (al.sync === 'local') return h('span', { class: 'badge b-muted' }, '이 기기 전용 · 웹에 없음');
    if (!B.isActive(al)) return h('span', { class: 'badge b-muted' }, al.kind === 'group' ? '참여 안 함' : '꺼짐');
    return h('span', { class: 'badge b-ok' }, icon('check', 14), '적용됨 · r' + al.revision + ' · ' + devs.length + '대');
  }

  function schedules() {
    const st = B.state;
    const rows = st.alarms
      .filter(a => a.sync !== 'local')
      .filter(a => B.webFilter === 'all' || a.kind === B.webFilter)
      .sort((a, b) => (a.hour * 60 + a.minute) - (b.hour * 60 + b.minute));
    const next = B.upcoming().filter(x => x.a.sync !== 'local')[0];
    return h('div', { class: 'w-page' },
      h('div', { class: 'w-head' },
        h('div', null,
          h('h1', { class: 'w-title', tabindex: '-1' }, '일정'),
          h('p', { class: 'w-sub' }, '다음 울림은 서버가 계산해 내 시간대(서울)로 보여줘요. 이 브라우저에서는 울리지 않아요.')),
        B.S.seg({ label: '일정 필터', value: B.webFilter, k: 'wf', options: [
          { v: 'all', label: '전체' }, { v: 'personal', label: '개인' }, { v: 'group', label: '그룹' }],
        onChange: (v) => { B.webFilter = v; B.render(); } })),
      next ? h('div', { class: 'w-next sky-' + next.a.sky },
        h('span', { class: 'al-time' }, B.fmtTime(next.a.hour, next.a.minute)),
        h('div', null,
          h('p', { class: 'wn-k' }, '다음 알람 · ' + B.relDay(next.at)),
          h('p', { class: 'wn-t' }, B.countdown(next.at - new Date()) + ' 후 · ' + (next.a.name || '알람'))),
        h('p', { class: 'wn-dev' }, icon('phone', 18), 'Android 기기에서 울려요')) : null,
      h('div', { class: 'w-table-wrap' },
        h('table', { class: 'w-table' },
          h('caption', { class: 'sr-only' }, '알람 일정 목록'),
          h('thead', null, h('tr', null, ['시각', '이름 · 반복', '종류', '다음 울림 (서버 계산)', '켜기 / 내 참여', 'Android 적용', ''].map(t => h('th', { scope: 'col' }, t)))),
          h('tbody', null, rows.map(a => {
            const g = B.groupOf(a);
            const nx = B.isActive(a) && B.nextOccurrence(a);
            return h('tr', null,
              h('td', null, h('span', { class: 'w-skin sky-' + a.sky + (B.isActive(a) ? '' : ' off') }, B.fmtTime(a.hour, a.minute))),
              h('td', null, h('span', { class: 'w-name' }, a.name || '알람'), h('span', { class: 'w-meta' }, B.daysLabel(a.days))),
              h('td', null, g ? h('span', { class: 'w-kind' }, icon('users', 16), g.name) : h('span', { class: 'w-kind' }, icon('phone', 16), '개인')),
              h('td', null, nx ? B.relDay(nx) + ' ' + B.fmtClock(nx) : '—'),
              h('td', null, B.S.sw({ on: B.isActive(a), label: (a.name || '알람') + (a.kind === 'group' ? ' — 내 참여' : ' — 켜기'), k: 'wsw-' + a.id, onToggle: () => B.toggleAlarm(a.id) })),
              h('td', null, syncBadge(a)),
              h('td', null, h('button', { type: 'button', class: 'btn-chip', 'data-k': 'wed-' + a.id, on: { click: () => openEdit(a.id) } },
                icon(B.canEditDef(a) ? 'pencil' : 'info', 16), B.canEditDef(a) ? '편집' : '보기')));
          })))),
      B.S.note('info', 'shield', '해제·스누즈 범위와 받기 동의는 위험 설명을 확인해야 해서 Android 앱에서만 바꿔요. 웹에서는 일정·참여·그룹만 관리해요.'));
  }

  function groups() {
    const st = B.state;
    const g = st.groups.find(x => x.id === B.webGroup) || st.groups[0];
    if (!g) return h('div', { class: 'w-page' }, h('h1', { class: 'w-title', tabindex: '-1' }, '그룹'), h('p', { class: 'w-sub' }, '가입한 그룹이 없어요.'));
    const als = st.alarms.filter(a => a.groupId === g.id);
    const rd = g.round && B.alarmById(g.round.alarmId);
    const visible = g.members.filter(m => !m.me && m.share);
    const hidden = g.members.filter(m => !m.me && !m.share).length;
    return h('div', { class: 'w-page' },
      h('div', { class: 'w-head' },
        h('div', null,
          h('h1', { class: 'w-title', tabindex: '-1' }, '그룹'),
          h('p', { class: 'w-sub' }, '현황은 조회만 할 수 있어요. 공개를 켠 멤버만 보여요.'))),
      h('div', { class: 'w-cols' },
        h('div', { class: 'w-glist', role: 'list' }, st.groups.map(x => h('button', { type: 'button', role: 'listitem', class: 'w-gitem' + (x.id === g.id ? ' on' : ''), 'aria-current': x.id === g.id ? 'true' : null,
          'data-k': 'wg-' + x.id, on: { click: () => { B.webGroup = x.id; B.render(); } } },
        B.constellation(x.id, x.members.length, 40), h('span', null, h('span', { class: 'w-name' }, x.name), h('span', { class: 'w-meta' }, '멤버 ' + x.members.length + '명 · 나: ' + B.S.roleName(x.role)))))),
        h('div', { class: 'w-gdetail' },
          rd ? h('section', { class: 'sec-card', 'aria-label': '현재 회차' },
            h('div', { class: 'sec-head' }, h('h2', { class: 'sec-title' }, '현재 회차 · ' + (rd.name || '') + ' ' + B.fmtTime(rd.hour, rd.minute)), h('span', { class: 'sec-meta' }, '서버 기준 · 조회 전용')),
            h('ul', { class: 'm-list' },
              visible.map(m => h('li', { class: 'm-row' }, h('span', { class: 'avatar', 'aria-hidden': 'true' }, m.ini), h('span', { class: 'm-name' }, m.name), B.S.respChip((g.round.resp[m.id]) || {}))),
              hidden ? h('li', { class: 'm-row hidden-row' }, h('span', { class: 'avatar ghost', 'aria-hidden': 'true' }, icon('eyeOff', 18)), h('span', { class: 'm-name' }, hidden + '명 · 현황 비공개')) : null)) : null,
          h('section', { class: 'sec-card', 'aria-label': '그룹 알람' },
            h('div', { class: 'sec-head' }, h('h2', { class: 'sec-title' }, '그룹 알람 · 내 참여')),
            h('div', { class: 'card-stack' }, als.map(a => B.S.alarmCard(a, { inGroup: true, web: true })))))));
  }

  function openEdit(id) {
    const al = B.alarmById(id);
    if (!al) return;
    B.webEdit = JSON.parse(JSON.stringify(al));
    B.render({ focusKey: 'wd-close' });
  }
  B.webOpenEdit = openEdit;
  function drawer() {
    const d = B.webEdit;
    const ro = !B.canEditDef(d);
    const g = B.groupOf(d);
    const upd = (fn) => { fn(d); B.render(); };
    return h('div', { class: 'w-drawer-layer' },
      h('div', { class: 'scrim', 'aria-hidden': 'true', on: { click: () => { B.webEdit = null; B.render({ focusKey: 'wed-' + d.id }); } } }),
      h('div', { class: 'msheet wdrawer sheet-scope', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'wd-title' },
        h('div', { class: 'wd-head' },
          h('h2', { class: 'ms-title', id: 'wd-title' }, ro ? '그룹 일정 보기' : '일정 편집'),
          B.S.iconBtn('x', '닫기', () => { B.webEdit = null; B.render({ focusKey: 'wed-' + d.id }); }, 'wd-close')),
        ro ? B.S.note('lock', 'lock', '그룹 일정은 관리자(' + (g ? g.admin : '') + ')만 바꿀 수 있어요.') : null,
        h('label', { class: 'e-label', for: 'wd-name' }, '이름'),
        h('input', { id: 'wd-name', class: 'e-input', type: 'text', maxlength: '40', value: d.name, disabled: ro, 'data-k': 'wd-name', on: { input: (e) => { d.name = e.target.value; } } }),
        h('div', { class: 'wd-time' },
          h('label', { class: 'e-label', for: 'wd-h' }, '시'),
          h('input', { id: 'wd-h', class: 'e-input num', type: 'number', min: '0', max: '23', value: d.hour, disabled: ro, 'data-k': 'wd-h',
            on: { change: (e) => upd(x => { x.hour = Math.max(0, Math.min(23, parseInt(e.target.value, 10) || 0)); }) } }),
          h('label', { class: 'e-label', for: 'wd-m' }, '분'),
          h('input', { id: 'wd-m', class: 'e-input num', type: 'number', min: '0', max: '59', value: d.minute, disabled: ro, 'data-k': 'wd-m',
            on: { change: (e) => upd(x => { x.minute = Math.max(0, Math.min(59, parseInt(e.target.value, 10) || 0)); }) } })),
        h('p', { class: 'e-label' }, '반복 · ' + B.daysLabel(d.days)),
        h('div', { class: 'days', role: 'group', 'aria-label': '반복 요일' }, [0, 1, 2, 3, 4, 5, 6].map(i => {
          const on = d.days.indexOf(i) >= 0;
          return h('button', { type: 'button', class: 'day' + (on ? ' on' : '') + (i === 0 ? ' sun' : ''), 'aria-pressed': String(on), 'aria-label': B.DAY_FULL[i], disabled: ro, 'data-k': 'wday-' + i,
            on: { click: () => upd(x => { x.days = on ? x.days.filter(v => v !== i) : x.days.concat(i); }) } }, B.DAY[i]);
        })),
        h('p', { class: 'e-help' }, '저장하면 서버가 다음 울림을 다시 계산하고, Android 기기가 받아 적용하면 ‘적용됨’으로 바뀌어요.'),
        h('div', { class: 'ms-actions row' },
          ro ? null : B.S.primary('저장', () => saveWeb(), 'wd-save'),
          B.S.secondary('닫기', () => { B.webEdit = null; B.render({ focusKey: 'wed-' + d.id }); }, 'wd-cancel'))));
  }
  function saveWeb() {
    const st = B.state;
    const d = B.webEdit;
    d.name = (d.name || '').trim().slice(0, 40);
    const i = st.alarms.findIndex(a => a.id === d.id);
    if (i < 0) return;
    d.sync = 'pending';
    st.alarms[i] = d;
    B.webEdit = null;
    B.toast('저장했어요 · Android 기기 적용을 기다리는 중');
    B.save();
    B.render({ focusKey: 'wed-' + d.id });
    setTimeout(() => {
      const al = B.alarmById(d.id);
      if (al && al.sync === 'pending') { al.sync = 'synced'; al.revision = (al.revision || 1) + 1; B.save(); B.render(); B.toast('Android 기기 2대에 적용됐어요'); }
    }, 1800);
  }

  B.webFrame = function () {
    const st = B.state;
    const page = B.webPage === 'groups' ? groups() : schedules();
    const nav = [['schedules', '일정', 'calendar'], ['groups', '그룹', 'users']];
    return h('div', { class: 'browser' },
      h('div', { class: 'br-chrome', 'aria-hidden': 'true' },
        h('span', { class: 'br-dots' }, h('i'), h('i'), h('i')),
        h('span', { class: 'br-url' }, 'letsalarm.example/app/' + B.webPage)),
      h('div', { class: 'web' },
        h('aside', { class: 'w-side' },
          h('div', { class: 'brand' }, B.logo(30), h('span', { class: 'wordmark sm' }, 'let’s alarm')),
          h('nav', { class: 'w-nav', 'aria-label': '웹 관리 메뉴' }, nav.map(([k, l, ic]) =>
            h('button', { type: 'button', class: 'w-navi' + (B.webPage === k ? ' on' : ''), 'aria-current': B.webPage === k ? 'page' : null, 'data-k': 'wn-' + k,
              on: { click: () => { B.webPage = k; B.webEdit = null; B.render({ focusTitle: true }); } } }, icon(ic, 22), l))),
          h('div', { class: 'w-user' },
            st.user ? [h('span', { class: 'avatar me', 'aria-hidden': 'true' }, st.user.name.slice(0, 1)), h('span', null, h('span', { class: 'w-name' }, st.user.name), h('span', { class: 'w-meta' }, '웹 · 관리 전용'))]
              : h('span', { class: 'w-meta' }, '로그인 필요'))),
        h('div', { class: 'w-main', inert: !!B.webEdit },
          h('div', { class: 'w-banner', role: 'note' }, icon('monitor', 22),
            h('p', null, h('strong', null, '이 브라우저는 기상용 알람 기기가 아니에요. '), '여기서는 알람이 울리지 않고 해제·스누즈도 할 수 없어요. 울림은 Android 앱에서만 받아요.')),
          st.loggedIn ? page : h('div', { class: 'w-page' }, h('h1', { class: 'w-title', tabindex: '-1' }, '로그인이 필요해요'),
            h('p', { class: 'w-sub' }, '웹 관리는 만 16세 이상 확인 후 Google 계정으로 로그인해 써요. Android 앱 시안의 ‘설정·기기’에서 로그인할 수 있어요.'))),
        B.webEdit ? drawer() : null,
        h('div', { class: 'toast-layer', role: 'status', 'aria-live': 'polite' })));
  };
})();
