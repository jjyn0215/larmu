/* 웹 관리(데스크톱 브라우저). 일정·참여·그룹·기기·계정 관리와 허용된 현황 조회만.
   해제·스누즈 UI는 두지 않는다(PRD FR-029). 다음 울림은 “서버가 계산한 값”으로 표시한다. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h, icon, toggle, mark } = LA;
  const st = LA.store;
  const S = () => st.s;
  const W = { tab: 'schedule', edit: null, draft: null, apply: {}, group: null, age: false };
  let ctx = null, host = null, toastHost = null;

  function mount(c) {
    ctx = c;
    host = h('div.browser', { role: 'region', 'aria-label': '데스크톱 브라우저 — 웹 관리' });
    render();
    return host;
  }
  function refresh() { if (host && host.isConnected) render(); }

  function render() {
    const fk = document.activeElement && document.activeElement.dataset ? document.activeElement.dataset.fk : null;
    const s = S();
    if (!toastHost) toastHost = h('div.web-toasts', { role: 'status', 'aria-live': 'polite' });
    const tabs = [['schedule', '일정', 'calendar'], ['group', '그룹', 'people'], ['devices', '기기', 'phone'], ['account', '계정·데이터', 'user']];
    host.replaceChildren(
      h('div.browser-bar', { 'aria-hidden': 'true' }, h('span.dots', null, h('i'), h('i'), h('i')), h('span.url', null, 'letsalarm.example/app/' + W.tab)),
      h('div.web', null,
        h('header.web-top', null, h('div.wordmark', null, mark(), h('span', null, 'let’s alarm')), h('span.badge', null, '웹 관리'), h('div', { style: { flex: 1 } }),
          s.signedIn ? h('span.web-user', null, h('span.avatar', { style: { '--av': '#0B7D57', width: '32px', height: '32px', fontSize: '13px' }, 'aria-hidden': 'true' }, (s.displayName || '나').slice(0, 1)), s.displayName || '나') : null),
        h('div.web-banner', { role: 'note' }, icon('monitor', 20),
          h('p', null, h('strong', null, '이 브라우저는 알람을 울리지 않아요. '), '해제·스누즈는 Android 앱에서만 할 수 있어요. 여기서는 일정·참여·그룹·계정을 관리해요.')),
        s.signedIn
          ? h('div.web-body', null,
              h('nav.web-nav', { 'aria-label': '웹 관리 메뉴' }, tabs.map(([k, l, ic]) =>
                h('button.press', { type: 'button', 'aria-current': W.tab === k ? 'page' : null, 'data-fk': 'w-' + k, onclick: () => { W.tab = k; W.edit = null; render(); focusH1(); } }, icon(ic, 20), l))),
              h('main.web-main', null, ({ schedule, group, devices, account })[W.tab]()),
              W.edit ? drawer() : null)
          : loginView(),
        toastHost));
    if (fk) { const el = host.querySelector('[data-fk="' + CSS.escape(fk) + '"]'); if (el) el.focus({ preventScroll: true }); }
  }
  function focusH1() { const t = host.querySelector('.web-main h1, .web-login h1'); if (t) t.focus({ preventScroll: true }); }
  function toast(msg) { ctx.toast(msg); }

  function loginView() {
    return h('div.web-login', null,
      h('h1', { tabindex: '-1' }, '웹에서 일정을 관리하려면\n로그인이 필요해요'),
      h('p', null, '계정은 만 16세 이상만 쓸 수 있어요. 생년월일은 묻지 않아요.'),
      h('button.consent-row.press', { type: 'button', role: 'checkbox', 'aria-checked': String(W.age), 'data-fk': 'w-age', onclick: () => { W.age = !W.age; render(); } },
        LA.checkMark(), h('span.row-main', null, '만 16세 이상이에요')),
      h('button.cta.press', { type: 'button', disabled: !W.age, 'data-fk': 'w-google', style: { maxWidth: '360px', marginTop: '16px' },
        onclick: () => { S().signedIn = true; if (!S().displayName) S().displayName = '하늘'; st.save(); render(); focusH1(); } }, 'Google로 계속하기(모사)'));
  }

  function nextText(a) {
    if (!st.isActive(a)) return a.kind === 'group' ? '참여 안 함' : '꺼짐';
    const t = st.nextRing(a); if (!t) return '—';
    const d = new Date(t);
    return st.whenLabel(t) + ' ' + st.timeLabel(d.getHours(), d.getMinutes());
  }
  function applyBadge(a) {
    const p = W.apply[a.id];
    if (p === 'pending' || a.sync === 'pending') return h('span.badge.warn', null, '적용 대기');
    return h('span.badge.tint', null, '적용됨 r' + (a.rev || 1));
  }

  function schedule() {
    const s = S();
    const up = st.upcoming()[0];
    const list = [...s.alarms].sort((x, y) => (x.h * 60 + x.m) - (y.h * 60 + y.m));
    const head = up ? (() => { const d = new Date(up.t); return ['다음 알람은 ', h('span.em', null, st.whenLabel(up.t) + ' ' + st.spoken(d.getHours(), d.getMinutes())), '이에요']; })() : ['켜진 알람이 없어요'];
    return [
      h('h1', { tabindex: '-1' }, head),
      h('p.web-sub', null, '다음 울림은 서버가 계산한 값이에요 · 표시 시간대 Asia/Seoul · 실제 울림은 Android 기기가 해요'),
      h('div.web-card', null,
        h('table.web-table', null,
          h('caption.sr-only', null, '내 알람 일정'),
          h('thead', null, h('tr', null, ['시각', '반복', '이름', '종류', '켜기·참여', '다음 울림', 'Android 적용', ''].map(t => h('th', { scope: 'col' }, t)))),
          h('tbody', null, list.map(a => {
            const g = a.kind === 'group' ? st.group(a.groupId) : null;
            const on = st.isActive(a);
            return h('tr' + (on ? '' : '.off'), null,
              h('td.t', null, st.timeLabel(a.h, a.m)),
              h('td', null, st.daysLabel(a.days)),
              h('td', null, a.name || '—'),
              h('td', null, g ? h('span.badge.tint', null, g.name) : h('span.badge', null, '개인')),
              h('td', null, toggle(on, { label: (a.name || '알람') + (g ? ' 내 참여' : ' 켜기'), fk: 'wsw-' + a.id, onChange: next => {
                if (g) a.joined = next; else a.enabled = next;
                if (!next) { a.snoozedUntil = null; a.snoozeUsed = 0; }
                pend(a, next ? (g ? '참여했어요' : '켰어요') + ' · Android에 적용 중이에요' : (g ? '참여를 껐어요' : '껐어요') + ' · Android에 적용 중이에요', false);
              } })),
              h('td', null, nextText(a)),
              h('td', null, applyBadge(a)),
              h('td', null, LA.pill('편집', () => { W.edit = a.id; W.draft = { time: st.pad(a.h) + ':' + st.pad(a.m), days: a.days.slice(), name: a.name || '' }; render(); const t = host.querySelector('.web-drawer h2'); if (t) t.focus(); }, { fk: 'wed-' + a.id, aria: (a.name || '알람') + ' 편집' })));
          })))),
      h('p.web-foot', null, '웹에는 해제·스누즈 버튼이 없어요. 요청이 와도 서버가 거절해요(403 WEB_ACTION_NOT_SUPPORTED). 원격 해제·스누즈 받기 동의는 위험 설명이 있는 Android 앱에서만 바꿔요.')
    ];
  }

  function pend(a, msg, rev) {
    W.apply[a.id] = 'pending';
    if (rev && a.kind === 'group') a.rev = (a.rev || 1) + 1;
    st.save();
    toast(msg);
    setTimeout(render, 260);
    setTimeout(() => { W.apply[a.id] = 'applied'; render(); }, 1800);
  }

  function drawer() {
    const a = st.alarm(W.edit);
    if (!a) return null;
    const g = a.kind === 'group' ? st.group(a.groupId) : null;
    const can = !g || g.role === 'owner' || g.role === 'admin';
    const d = W.draft;
    return h('aside.web-drawer', { 'aria-label': '알람 편집' },
      h('div.wd-head', null, h('h2', { tabindex: '-1' }, '‘' + (a.name || st.timeLabel(a.h, a.m)) + '’\n바꿀까요?'),
        h('button.icon-btn.press', { type: 'button', 'aria-label': '닫기', 'data-fk': 'wd-close', onclick: () => { const id = W.edit; W.edit = null; render(); const b = host.querySelector('[data-fk="wed-' + id + '"]'); if (b) b.focus(); } }, icon('close'))),
      g && !can ? h('div.notice', null, icon('lock', 18), h('div', null, '그룹 알람의 시각·요일·이름은 관리자만 바꿀 수 있어요. 내 참여는 표에서 바꿔요.')) : null,
      h('label.field-label', { for: 'wd-time' }, '시각'),
      h('input.web-input', { id: 'wd-time', type: 'time', value: d.time, disabled: !can, 'data-fk': 'wd-time', oninput: e => { d.time = e.target.value; } }),
      h('span.field-label', { style: { marginTop: '18px' } }, '반복'),
      h('div.wd-days', { role: 'group', 'aria-label': '반복 요일' }, st.DAY_ORDER.map(x => h('button.day.press', { type: 'button', 'aria-pressed': String(d.days.includes(x)), 'aria-label': st.WD_FULL[x], disabled: !can, 'data-fk': 'wd-day-' + x,
        onclick: () => { d.days = d.days.includes(x) ? d.days.filter(y => y !== x) : [...d.days, x].sort(); render(); } }, st.WD[x]))),
      h('label.field-label', { for: 'wd-name', style: { marginTop: '18px' } }, '이름'),
      h('input.web-input', { id: 'wd-name', type: 'text', value: d.name, maxlength: '24', disabled: !can, 'data-fk': 'wd-name', oninput: e => { d.name = e.target.value; } }),
      g ? h('p.web-foot', null, '저장하면 그룹 멤버 모두의 일정이 바뀌어요. 참여는 그대로 두고 변경을 알려요.') : null,
      h('div', { style: { marginTop: 'auto', paddingTop: '20px' } },
        h('button.cta.press', { type: 'button', disabled: !can, 'data-fk': 'wd-save', onclick: () => {
          const [hh, mm] = (d.time || '').split(':').map(Number);
          if (isNaN(hh) || isNaN(mm)) { toast('시각을 입력해 주세요'); return; }
          Object.assign(a, { h: hh, m: mm, days: d.days.slice(), name: d.name.trim(), snoozedUntil: null, snoozeUsed: 0 });
          W.edit = null;
          pend(a, '저장했어요 · Android 기기에 적용 중이에요', true);
          render();
          const b = host.querySelector('[data-fk="wed-' + a.id + '"]'); if (b) b.focus();
        } }, '저장하기')));
  }

  function group() {
    const s = S();
    if (!s.groups.length) return [h('h1', { tabindex: '-1' }, '아직 그룹이 없어요'), h('p.web-sub', null, '초대 링크를 받으면 Android 앱이나 웹에서 들어갈 수 있어요.')];
    if (!W.group || !st.group(W.group)) W.group = s.groups[0].id;
    const g = st.group(W.group);
    const roleName = r => r === 'owner' ? '소유자' : r === 'admin' ? '관리자' : '멤버';
    const resp = g.responses || {};
    return [
      h('h1', { tabindex: '-1' }, '그룹'),
      h('div.web-cols', null,
        h('div.web-card.web-list', { role: 'list' }, s.groups.map(x => h('button.row.press', { type: 'button', role: 'listitem', 'aria-current': x.id === g.id ? 'true' : null, 'data-fk': 'wg-' + x.id, onclick: () => { W.group = x.id; render(); } },
          h('span.avatar', { style: { '--av': x.av }, 'aria-hidden': 'true' }, x.name.slice(0, 1)),
          h('div.row-main', null, h('span.row-title', null, x.name), h('span.row-sub', null, '멤버 ' + x.members.length + '명 · 나는 ' + roleName(x.role)))))),
        h('div', null,
          h('div.web-card', null,
            h('div.section-h', null, h('h2', null, (g.occ ? g.occ.label : '오늘') + ' 회차 응답'), h('span.meta', null, '업데이트 ' + g.updated)),
            h('ul.web-resp', null, g.members.map(m => {
              const shared = m.me ? g.shareMine : m.share;
              const r = resp[m.me ? 'me' : m.id];
              const text = !shared ? '비공개' : !r ? '기록 없음' : r.type === 'dismiss' ? '해제 ' + r.at : r.type === 'snooze' ? '스누즈 ' + r.count + '번 · ' + r.at : r.by + '님 명령 적용 · ' + r.at;
              return h('li.row', null, h('div.row-main', null, h('span.row-title', null, m.name + (m.me ? ' (나)' : '')), h('span.row-sub', null, roleName(m.role))),
                h('span.status-txt' + (!shared ? '.muted' : r && r.type === 'dismiss' ? '.done' : r && r.type === 'snooze' ? '.warn' : ''), null, !shared ? icon('lock', 14) : null, text));
            })),
            h('p.footnote', null, '조회만 할 수 있어요. 해제는 기상 증명이 아니고, 비공개 멤버의 응답은 보이지 않아요.')),
          h('div.web-card', null,
            h('div.section-h', null, h('h2', null, '이 그룹에서 내 설정')),
            h('div.row', null, h('div.row-main', null, h('span.row-title', null, '내 해제·스누즈를 그룹에 공개'),
              h('span.row-sub', null, '기본 꺼짐 · 공개하면 해제·스누즈 시각과 명령 적용 여부가 보여요 · 끄면 지난 기록도 숨겨요')),
              toggle(g.shareMine, { label: '내 해제·스누즈를 그룹에 공개', fk: 'w-share', onChange: next => {
                g.shareMine = next; const me = g.members.find(m => m.me); if (me) me.share = next; st.save();
                toast(next ? '이제 내 응답이 그룹에 보여요' : '공개를 껐어요 · 지난 기록도 숨겼어요'); setTimeout(render, 260);
              } })))))
    ];
  }

  function devices() {
    const s = S();
    return [
      h('h1', { tabindex: '-1' }, '알람 받을 기기'),
      h('p.web-sub', null, '알람 기기는 계정당 5대까지예요. 웹 브라우저는 알람 기기로 세지 않아요.'),
      h('div.web-card', null, s.devices.map(d => h('div.row', null,
        h('span.row-ic', null, icon(d.kind === 'web' ? 'monitor' : 'phone', 20)),
        h('div.row-main', null, h('span.row-title', null, d.name), h('span.row-sub', null, d.kind === 'web' ? '관리 전용 · 울리지 않아요' : (d.rev ? 'r' + d.rev + ' 적용 · ' : '') + '접속 ' + d.last)),
        d.kind === 'web' ? h('span.status-txt.muted', null, '알람 기기 아님') : h('span.badge' + (d.receive ? '.tint' : ''), null, d.receive ? '수신 켜짐' : '수신 꺼짐'))))
    ];
  }

  function account() {
    const s = S();
    return [
      h('h1', { tabindex: '-1' }, '계정·데이터'),
      h('div.web-card', null,
        h('div.row', null, h('div.row-main', null, h('span.row-title', null, s.displayName || '나'), h('span.row-sub', null, 'Google 계정 · 만 16세 이상 확인함'))),
        h('div.row', null, h('div.row-main', null, h('span.row-title', null, '내 데이터 내려받기'), h('span.row-sub', null, '내 알람·설정·응답만 JSON으로 · 다른 멤버 정보와 토큰은 빼요')),
          LA.pill('내려받기', () => toast('내 데이터만 JSON으로 만들어요(시안에서는 생략)'), { fk: 'w-export' })),
        h('div.row', null, h('div.row-main', null, h('span.row-title', null, '운영자·문의'), h('span.row-sub', null, '출시 전 입력'))),
        h('div.row', null, h('div.row-main', null, h('span.row-title', { style: { color: 'var(--danger)' } }, '탈퇴하기'), h('span.row-sub', null, '다시 로그인해 본인 확인 후 진행해요')),
          LA.pill('탈퇴', () => toast('재인증 후 삭제 작업 상태를 보여 줘요(시안에서는 생략)'), { fk: 'w-delete' })))
    ];
  }

  LA.web = { mount, refresh, toastHost: () => toastHost };
})(window.LA);
