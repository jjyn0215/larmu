/* 시안 C · 웹 관리(React 관리 웹 시안). 울림·해제·스누즈 UI 없음 — 일정·참여·그룹·계정 관리와 공개 현황 조회만. */
(function () {
  'use strict';

  const { h, icon, em, sw, avatar } = window.LAUI;

  function render(api) {
    const L = api.L, ui = api.ui, s = L.s, w = ui.web;
    const url = !s.loggedIn ? 'login' : w.page === 'group' ? 'groups/' + w.groupId : w.page;
    const chrome = h('div', { class: 'bw-chrome', 'aria-hidden': 'true' },
      h('span', { class: 'bw-dots' }, h('i'), h('i'), h('i')),
      h('span', { class: 'bw-url' }, 'https://letsalarm.app/' + url));
    if (!s.loggedIn) return [chrome, loginView(api)];
    const ctx = { api, L, s, w, ui };
    const main = w.page === 'group' ? groupPage(ctx) : w.page === 'devices' ? devicesPage(ctx) : w.page === 'account' ? accountPage(ctx) : schedulesPage(ctx);
    return [chrome, h('div', { class: 'web' },
      banner(),
      h('div', { class: 'web-cols' }, nav(ctx), h('main', { class: 'web-main', 'data-scroll': 'web:' + url, inert: w.drawer ? '' : null }, main)),
      w.drawer ? drawer(ctx) : null,
      h('div', { class: 'toasts web-toasts', role: 'status', 'aria-live': 'polite' }, ui.toasts.map((t) => h('p', { class: 'toast' }, t.text))))];
  }

  function banner() {
    return h('div', { class: 'web-banner', role: 'note', 'aria-label': '웹 안내' },
      icon('bellOff'),
      h('p', null, h('strong', null, '이 브라우저에서는 알람이 울리지 않아요.'),
        ' 해제·스누즈는 알람을 받는 Android 기기에서만 해요. 여기서는 일정·참여·그룹을 관리하고, 공개된 현황만 봐요.'));
  }

  function nav(c) {
    const { s, w, api } = c;
    const item = (page, label, ic, gid, color) => {
      const on = w.page === page && (!gid || w.groupId === gid);
      return h('button', {
        class: 'wn-i' + (on ? ' on' : '') + (gid ? ' sub' : ''), 'aria-current': on ? 'page' : null, 'data-k': 'wn-' + page + (gid || ''),
        onclick: () => { w.page = page; if (gid) w.groupId = gid; w.drawer = null; api.ui.resetScroll = true; api.render(); }
      }, color ? h('span', { class: 'gdot', style: '--g:' + color }) : icon(ic), label);
    };
    return h('nav', { class: 'web-nav', 'aria-label': '관리 메뉴' },
      h('p', { class: 'wn-logo' }, 'let’s ', h('i', null, 'alarm')),
      item('schedules', '일정', 'clock'),
      h('p', { class: 'wn-k' }, '그룹'),
      s.groups.map((g) => item('group', g.name, null, g.id, g.color)),
      item('devices', '기기', 'phone'),
      item('account', '계정·데이터', 'user'),
      h('p', { class: 'wn-me' }, avatar({ ini: s.me.ini, hue: 18 }, { size: 's' }), s.me.name));
  }

  function nextCell(L, a) {
    const o = L.nextOcc(a);
    if (!L.armed(a)) return h('span', { class: 't-quiet' }, a.kind === 'group' && !a.participating ? '참여 안 함' : '꺼짐');
    return o ? [L.dayWord(o, a.tz) + ' ', em(L.fmtT(o.h, o.mi))] : '—';
  }

  function applyCell(a) {
    if (a.sync === 'pending') return h('span', { class: 'badge b-sun' }, '적용 대기');
    if (a.remoteUnconfirmed) return h('span', { class: 'badge b-ring' }, '원격 미확인');
    return h('span', { class: 'badge b-ok' }, icon('check'), '적용됨');
  }

  function schedulesPage(c) {
    const { L, s, api, w } = c;
    const list = s.alarms.slice().sort((a, b) => (a.hour * 60 + a.minute) - (b.hour * 60 + b.minute));
    const nx = L.nextOverall();
    return [
      h('header', { class: 'wh' },
        h('p', { class: 'kicker' }, '관리 · 서버 계산 값'),
        h('h1', { class: 'wh-t serif', tabindex: '-1', 'data-title': '' }, '일정'),
        nx ? h('p', { class: 'wh-lead serif' }, '다음 울림은 ', em(L.dayWord(nx.o, nx.a.tz) + ' ' + L.fmtT(nx.o.h, nx.o.mi)), ' — ' + api.nameOf(nx.a) + '.')
          : h('p', { class: 'wh-lead serif' }, '울릴 알람이 없어요.')),
      h('div', { class: 'wtable-wrap' }, h('table', { class: 'wtable' },
        h('caption', { class: 'sr' }, '알람 일정 — 다음 울림과 Android 적용 상태는 서버가 계산해요.'),
        h('thead', null, h('tr', null, ['시각', '알람', '다음 울림', 'Android 적용', '켜기·참여', h('span', { class: 'sr' }, '편집')].map((t) => h('th', { scope: 'col' }, t)))),
        h('tbody', null, list.map((a) => {
          const g = a.kind === 'group' ? L.group(a.groupId) : null;
          const canEdit = !g || g.role !== 'member';
          const on = g ? a.enabled && a.participating : a.enabled;
          return h('tr', { class: on ? '' : 'is-off' },
            h('td', { class: 'wt-time it' }, L.fmtT(a.hour, a.minute)),
            h('th', { scope: 'row', class: 'wt-name' }, api.nameOf(a),
              h('span', { class: 'wt-sub' }, g ? h('span', { class: 'gdot', style: '--g:' + g.color }) : null,
                (g ? g.name : '개인') + ' · ' + L.daysLabel(a.days) + (a.tz !== s.tz ? ' · ' + L.zoneName(a.tz) + ' 시간' : ''))),
            h('td', null, nextCell(L, a)),
            h('td', null, applyCell(a)),
            h('td', null, sw({ k: 'wsw-' + a.id, checked: on, label: api.nameOf(a) + (g ? ' — 내 참여' : ' — 켜기'), onchange: (v) => {
              if (g) a.participating = v; else a.enabled = v;
              a.sync = 'pending'; api.toast('저장했어요 — Android 기기에 적용 대기 중이에요.');
              api.later(1500, () => { a.sync = 'synced'; api.toast('Pixel 8에 적용됐어요.'); });
            } })),
            h('td', null, canEdit ? h('button', { class: 'btn btn-line btn-s', 'data-k': 'wedit-' + a.id, onclick: () => { w.drawer = { id: a.id, name: a.name, hour: a.hour, minute: a.minute, days: a.days.slice() }; api.ui.focusSheet = true; api.render(); } }, icon('edit'), '편집')
              : h('span', { class: 't-quiet small' }, '관리자만')));
        })))),
      h('p', { class: 'hint' }, '웹은 알람 계획이나 회차를 계산하지 않아요. 표의 다음 울림·적용 상태는 서버 projection이에요. 원격 수신 동의는 Android 앱에서 위험 설명을 읽고 바꿔요.')];
  }

  function drawer(c) {
    const { L, s, w, api } = c;
    const d = w.drawer, a = L.alarmById(d.id);
    if (!a) return null;
    const close = () => { w.drawer = null; api.render(); };
    return h('div', { class: 'drawer-layer' },
      h('div', { class: 'scrim', onclick: close }),
      h('div', { class: 'drawer', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'dw-t' },
        h('div', { class: 'dw-head' },
          h('h2', { class: 'serif', id: 'dw-t' }, '알람 편집'),
          h('button', { class: 'icon-btn', 'aria-label': '닫기', 'data-k': 'dw-close', onclick: close }, icon('close'))),
        h('label', { class: 'field-l', for: 'dw-name' }, '이름'),
        h('input', { class: 'tf', id: 'dw-name', type: 'text', maxlength: '40', value: d.name, 'data-k': 'dw-name', 'data-autofocus': '', oninput: (e) => { d.name = e.target.value; } }),
        h('p', { class: 'field-l', id: 'dw-time' }, '시각'),
        h('div', { class: 'dw-time', role: 'group', 'aria-labelledby': 'dw-time' },
          h('input', { class: 'tf tin-s it', type: 'number', min: '0', max: '23', 'aria-label': '시', value: String(d.hour), 'data-k': 'dw-h', onchange: (e) => { d.hour = Math.max(0, Math.min(23, parseInt(e.target.value, 10) || 0)); } }),
          h('span', { class: 'it', 'aria-hidden': 'true' }, ':'),
          h('input', { class: 'tf tin-s it', type: 'number', min: '0', max: '59', 'aria-label': '분', value: L.pad(d.minute), 'data-k': 'dw-m', onchange: (e) => { d.minute = Math.max(0, Math.min(59, parseInt(e.target.value, 10) || 0)); } })),
        h('p', { class: 'field-l', id: 'dw-days' }, '반복'),
        h('div', { class: 'days', role: 'group', 'aria-labelledby': 'dw-days' }, L.DOW.map((n, i) => h('button', {
          class: 'day' + (d.days.indexOf(i) >= 0 ? ' on' : ''), 'aria-pressed': d.days.indexOf(i) >= 0 ? 'true' : 'false', 'aria-label': L.DOW_FULL[i], 'data-k': 'dw-day-' + i,
          onclick: () => { d.days = d.days.indexOf(i) >= 0 ? d.days.filter((x) => x !== i) : d.days.concat(i); api.render(); }
        }, n))),
        a.kind === 'group' ? h('p', { class: 'hint' }, '그룹 정의를 바꾸면 참여한 멤버의 기기에 새 일정이 배포돼요. 참여는 유지되고 변경 알림이 가요.') : null,
        h('div', { class: 'dw-actions' },
          h('button', { class: 'btn btn-ink btn-l', 'data-k': 'dw-save', onclick: () => {
            a.name = (d.name || '').trim().slice(0, 40); a.hour = d.hour; a.minute = d.minute; a.days = d.days;
            a.sync = 'pending'; w.drawer = null;
            api.toast('저장했어요 — Android 기기에 적용 대기 중이에요.');
            api.later(1500, () => { a.sync = 'synced'; api.toast('Pixel 8에 적용됐어요.'); });
          } }, '저장'),
          h('button', { class: 'btn btn-line btn-l', 'data-k': 'dw-cancel', onclick: close }, '취소'))));
  }

  function groupPage(c) {
    const { L, s, w, api } = c;
    const g = L.group(w.groupId) || s.groups[0];
    if (!g) { w.page = 'schedules'; return schedulesPage(c); }
    const occ = s.groupOcc[g.id];
    const occA = occ ? L.alarmById(occ.alarmId) : null;
    const vis = (m) => (m.id === 'me' ? g.shareResponse : m.share);
    const word = (r) => {
      r = r || { kind: 'none' };
      if (r.kind === 'dismiss') return [em(r.at), ' ', h('span', { class: 't-dismiss' }, '해제했어요')];
      if (r.kind === 'snooze') return [em(r.at), ' ', h('span', { class: 't-snooze' }, '미뤘어요')];
      if (r.kind === 'applied') return [em(r.at), ' ', h('span', { class: 't-applied' }, r.by + '의 그룹 명령 적용')];
      if (r.kind === 'ringing') return h('span', { class: 't-ring' }, '울리는 중');
      return h('span', { class: 't-quiet' }, '아직 응답 없음');
    };
    return [
      h('header', { class: 'wg-band grain', style: '--c:' + g.color },
        h('p', { class: 'kicker on-color' }, '그룹 · 내 역할 ' + { owner: '소유자', admin: '관리자', member: '멤버' }[g.role]),
        h('h1', { class: 'wh-t serif', tabindex: '-1', 'data-title': '' }, g.name),
        occA ? h('p', { class: 'wh-lead serif' }, '오늘 회차 ', em(L.fmtT(occA.hour, occA.minute), 'sun'), ' ' + api.nameOf(occA) + ' · 업데이트 ' + occ.updated) : null),
      h('div', { class: 'note' }, icon('bellOff'), h('p', null, '웹에서는 해제·스누즈를 보낼 수 없어요. 아래는 ', h('strong', null, '응답을 공개한 멤버'), '의 현황 조회예요.')),
      h('ul', { class: 'wgrid', role: 'list' }, g.members.map((m) => h('li', { class: 'wcard' + (vis(m) ? '' : ' flat') },
        avatar(m, { size: 'l' }),
        h('div', null,
          h('p', { class: 'mcard-name serif' }, m.id === 'me' ? m.name + ' (나)' : m.name),
          h('p', { class: 'mcard-state serif' }, vis(m) ? word(occ ? occ.responses[m.id] : null) : em('현황 비공개', 'quiet')))))),
      h('h2', { class: 'wsec serif' }, '알람과 내 참여'),
      h('ul', { class: 'wlist', role: 'list' }, s.alarms.filter((a) => a.groupId === g.id).map((a) => h('li', { class: 'wl-row' },
        h('span', { class: 'wt-time it' }, L.fmtT(a.hour, a.minute)),
        h('span', { class: 'wl-name' }, api.nameOf(a), h('span', { class: 'wl-meta' }, L.daysLabel(a.days))),
        applyCell(a),
        sw({ k: 'wgp-' + a.id, checked: a.participating, label: api.nameOf(a) + ' — 내 참여', onchange: (v) => { a.participating = v; a.sync = 'pending'; api.toast(v ? '참여했어요 — Android 기기 적용 대기.' : '참여를 껐어요 — Android 기기 적용 대기.'); api.later(1500, () => { a.sync = 'synced'; api.render(); }); } })))),
      h('h2', { class: 'wsec serif' }, '나의 공개'),
      h('div', { class: 'row-sw card' },
        h('div', { class: 'row-sw-t' },
          h('p', { class: 'row-sw-l', id: 'wlb-share' }, '내 해제·스누즈를 그룹에 공개'),
          h('p', { class: 'row-sw-d', id: 'wds-share' }, '기본 꺼짐. 공개하면 이 그룹 알람의 해제·스누즈 시각이 멤버에게 보여요. 끄면 지난 응답도 숨겨요.')),
        sw({ k: 'wshare', checked: g.shareResponse, labelledby: 'wlb-share', describedby: 'wds-share', onchange: (v) => { g.shareResponse = v; api.toast(v ? g.name + '에 내 응답을 공개해요.' : '공개를 껐어요. 지난 응답도 그룹에서 숨겨요.'); } }))];
  }

  function devicesPage(c) {
    const { s } = c;
    return [
      h('header', { class: 'wh' }, h('p', { class: 'kicker' }, '알람 받을 기기 ' + s.devices.filter((d) => d.receive).length + '/5'),
        h('h1', { class: 'wh-t serif', tabindex: '-1', 'data-title': '' }, '기기')),
      h('ul', { class: 'wlist', role: 'list' }, s.devices.map((d) => h('li', { class: 'wl-row' },
        icon(d.web ? 'monitor' : 'phone'),
        h('span', { class: 'wl-name' }, d.name + (d.web ? ' · 이 브라우저' : ''), h('span', { class: 'wl-meta' }, d.web ? '웹 · 알람 기기 아님 — 울리지 않아요' : '접속 ' + d.seen)),
        d.web ? h('span', { class: 'badge b-quiet' }, '관리 전용') : d.applied ? h('span', { class: 'badge b-ok' }, icon('check'), '최신 일정 적용') : h('span', { class: 'badge b-sun' }, '적용 대기')))),
      h('p', { class: 'hint' }, '알람을 받는 기기는 계정당 최대 5대예요. 기기 추가·철회는 그 기기의 앱에서 해요.')];
  }

  function accountPage(c) {
    const { s, api, L } = c;
    return [
      h('header', { class: 'wh' }, h('p', { class: 'kicker' }, 'Google 계정 · 만 16세 이상 확인'), h('h1', { class: 'wh-t serif', tabindex: '-1', 'data-title': '' }, '계정·데이터')),
      h('dl', { class: 'xlist' },
        h('div', null, h('dt', null, '내 정보 내보내기'), h('dd', null, '내 알람 정의·설정·응답 기록만 JSON으로 받아요. 다른 멤버의 데이터와 토큰은 빠져요.',
          h('br'), h('button', { class: 'btn btn-line btn-s', 'data-k': 'w-export', onclick: () => {
            const mine = { exportedAt: new Date().toISOString(), alarms: s.alarms.map((a) => ({ name: a.name, time: L.fmtT(a.hour, a.minute), days: a.days, tz: a.tz, kind: a.kind })), history: s.history.map((e) => ({ at: new Date(e.at).toISOString(), kind: e.kind, alarm: e.name })) };
            const url = URL.createObjectURL(new Blob([JSON.stringify(mine, null, 2)], { type: 'application/json' }));
            const link = document.createElement('a'); link.href = url; link.download = 'letsalarm-export.json'; document.body.appendChild(link); link.click(); link.remove();
            setTimeout(() => URL.revokeObjectURL(url), 1000);
            api.toast('JSON 파일을 만들었어요 (시안 데이터).');
          } }, '내보내기'))),
        h('div', null, h('dt', null, '계정 삭제'), h('dd', null, '다시 로그인해 본인을 확인한 뒤 진행해요. 삭제 작업은 단계별로 추적돼요.',
          h('br'), h('button', { class: 'btn btn-line btn-s danger', 'data-k': 'w-delete', onclick: () => api.toast('시안: 재인증 → 삭제 요청 → 진행 상태 화면으로 이어져요.') }, '계정 삭제 요청')))),
      h('p', { class: 'hint' }, '운영자·문의 이메일은 출시 전에 입력해요.')];
  }

  function loginView(api) {
    const w = api.ui.web;
    return h('div', { class: 'web web-login' },
      banner(),
      h('div', { class: 'wl-card' },
        h('p', { class: 'wn-logo big' }, 'let’s ', h('i', null, 'alarm')),
        h('h1', { class: 'wh-t serif', tabindex: '-1', 'data-title': '' }, '관리 웹'),
        h('p', { class: 'wh-lead serif' }, '일정·참여·그룹을 ', em('넓은 화면'), '에서 관리해요.'),
        h('label', { class: 'check-row' },
          h('input', { type: 'checkbox', checked: w.age, 'data-k': 'w-age', onchange: (e) => { w.age = e.target.checked; api.render(); } }),
          h('span', null, '만 16세 이상이에요 (생년월일은 묻지 않아요)')),
        h('button', { class: 'btn btn-ink btn-l', 'data-k': 'w-login', disabled: !w.age, onclick: () => { api.login(); api.render(); } }, icon('globe'), 'Google 계정으로 계속'),
        h('p', { class: 'hint' }, '실제 화면은 Google 공식 로그인 버튼을 써요.')));
  }

  window.LAWeb = { render };
})();
