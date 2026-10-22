/* ui.js — 공통 컴포넌트: 원형 버튼·셔터·스위치·세그먼트·하늘 카드·친구 줄·배지 */
'use strict';
(function () {
  const { h, icon, avatar } = LA;
  const U = (LA.ui = LA.ui || {});
  const C = (LA.c = {});

  C.circle = function circle(name, label, onclick, opt = {}) {
    return h('button', { type: 'button', class: 'cbtn' + (opt.big ? ' cbtn--big' : '') + (opt.cls ? ' ' + opt.cls : ''), 'aria-label': label, title: label, onclick, 'aria-expanded': opt.expanded, 'aria-haspopup': opt.popup, disabled: opt.disabled },
      icon(name, opt.big ? 26 : 22), opt.dot ? h('span', { class: 'cbtn-dot', 'aria-hidden': 'true' }) : null);
  };
  /* 셔터형 주 버튼(큰 원 + 해돋이 그라데이션 고리) */
  C.shutter = function shutter(opt) {
    return h('button', { type: 'button', class: 'shutter' + (opt.cls ? ' ' + opt.cls : ''), 'aria-label': opt.label, onclick: opt.onclick, disabled: opt.disabled, 'data-rise': opt.rise ? '' : null },
      h('span', { class: 'shutter-ring', 'aria-hidden': 'true' }),
      h('span', { class: 'shutter-core', 'aria-hidden': 'true' }, opt.icon ? icon(opt.icon, opt.iconSize || 34) : null, opt.text ? h('span', { class: 'shutter-text' }, opt.text) : null));
  };
  C.capBtn = function capBtn(node, cap) {
    return h('div', { class: 'capbtn' }, node, h('span', { class: 'capbtn-cap', 'aria-hidden': 'true' }, cap));
  };
  C.pill = function pill(text, opt = {}) {
    return h(opt.onclick ? 'button' : 'span', { type: opt.onclick ? 'button' : null, class: 'pill' + (opt.cls ? ' ' + opt.cls : ''), onclick: opt.onclick, 'aria-label': opt.label },
      opt.icon ? icon(opt.icon, 16) : null, h('span', null, text), opt.chev ? icon('down', 16, 'pill-chev') : null);
  };
  C.btn = function btn(text, onclick, opt = {}) {
    return h('button', { type: 'button', class: 'btn btn--' + (opt.kind || 'primary') + (opt.cls ? ' ' + opt.cls : ''), onclick, disabled: opt.disabled, 'aria-describedby': opt.describedby, id: opt.id },
      opt.icon ? icon(opt.icon, 20) : null, h('span', null, text));
  };
  C.badge = function badge(text, tone, ic) {
    return h('span', { class: 'badge badge--' + (tone || 'muted') }, ic ? icon(ic, 14) : null, text);
  };
  C.suggest = function suggest(text) { return h('span', { class: 'badge badge--suggest' }, icon('sparkle', 14), text || '제안'); };

  let swSeq = 0;
  C.switch = function sw(checked, onchange, opt = {}) {
    const b = h('button', { type: 'button', role: 'switch', class: 'sw' + (opt.cls ? ' ' + opt.cls : ''), 'aria-checked': checked ? 'true' : 'false', 'aria-label': opt.label, 'aria-labelledby': opt.labelledby, 'aria-describedby': opt.describedby, disabled: opt.disabled, id: opt.id },
      h('span', { class: 'sw-track', 'aria-hidden': 'true' }, h('span', { class: 'sw-knob' })));
    b.addEventListener('click', () => {
      const next = b.getAttribute('aria-checked') !== 'true';
      const ok = onchange(next, b);
      if (ok !== false) b.setAttribute('aria-checked', next ? 'true' : 'false');
    });
    return b;
  };
  /* 설정 행: 제목·보조 + 스위치 */
  C.rowSwitch = function rowSwitch(title, sub, checked, onchange, opt = {}) {
    const id = 'rs-' + (++swSeq);
    return h('div', { class: 'row' + (opt.cls ? ' ' + opt.cls : '') },
      opt.icon ? h('span', { class: 'row-ic', 'aria-hidden': 'true' }, icon(opt.icon, 20)) : null,
      h('div', { class: 'row-text' }, h('span', { class: 'row-title', id: id + '-t' }, title), sub ? h('span', { class: 'row-sub', id: id + '-s' }, sub) : null),
      C.switch(checked, onchange, { labelledby: id + '-t', describedby: sub ? id + '-s' : null, disabled: opt.disabled }));
  };
  C.rowLink = function rowLink(title, sub, onclick, opt = {}) {
    return h('button', { type: 'button', class: 'row row--link' + (opt.cls ? ' ' + opt.cls : ''), onclick },
      opt.icon ? h('span', { class: 'row-ic' + (opt.tone ? ' row-ic--' + opt.tone : ''), 'aria-hidden': 'true' }, icon(opt.icon, 20)) : null,
      h('span', { class: 'row-text' }, h('span', { class: 'row-title' }, title), sub ? h('span', { class: 'row-sub' }, sub) : null),
      opt.end || icon('right', 20, 'row-chev'));
  };
  /* 라디오 세그먼트 */
  C.seg = function seg(label, options, value, onchange, opt = {}) {
    const g = h('div', { class: 'seg' + (opt.cls ? ' ' + opt.cls : ''), role: 'radiogroup', 'aria-label': label });
    options.forEach((o) => {
      const b = h('button', { type: 'button', role: 'radio', class: 'seg-opt', 'aria-checked': o.value === value ? 'true' : 'false', tabindex: o.value === value ? '0' : '-1', 'data-value': o.value },
        o.icon ? icon(o.icon, 18) : null, h('span', null, o.label), o.lock ? icon('lock', 14, 'seg-lock') : null);
      b.addEventListener('click', () => {
        if (onchange(o.value) === false) return;
        LA.$$('[role=radio]', g).forEach((x) => { const on = x === b; x.setAttribute('aria-checked', on ? 'true' : 'false'); x.tabIndex = on ? 0 : -1; });
      });
      g.append(b);
    });
    return g;
  };
  C.section = function section(title, kids, opt = {}) {
    const id = 'sec-' + (++swSeq);
    return h('section', { class: 'sec' + (opt.cls ? ' ' + opt.cls : ''), 'aria-labelledby': id, id: opt.id },
      h('div', { class: 'sec-head' }, opt.icon ? icon(opt.icon, 18, 'sec-ic') : null, h('h2', { class: 'sec-title', id }, title), opt.end || null),
      kids);
  };
  C.note = function note(text, opt = {}) {
    return h('p', { class: 'note' + (opt.tone ? ' note--' + opt.tone : ''), id: opt.id }, opt.icon !== false ? icon(opt.icon || 'info', 16) : null, h('span', null, text));
  };

  /* 하늘 아트(카드·타일·울림 배경 공용, 장식) */
  C.art = function art() {
    return h('span', { class: 'art', 'aria-hidden': 'true' }, h('span', { class: 'art-sun' }), h('span', { class: 'art-hz' }), h('span', { class: 'art-grain' }));
  };

  /* 알람 상태 배지 */
  C.alarmBadges = function alarmBadges(a) {
    const out = [];
    const ring = LA.store.state.ring;
    if (ring && ring.alarmId === a.id && ring.phase === 'snoozed') out.push(C.badge('스누즈 중', 'snooze', 'zz'));
    if (a.kind === 'group' && !a.joined) out.push(C.badge('참여 안 함', 'muted'));
    if (a.kind === 'personal' && !a.enabled) out.push(C.badge('꺼짐', 'muted'));
    if (a.sync === 'pending' || (U.offline && a.dirty)) out.push(C.badge('동기화 대기', 'warn', 'refresh'));
    if (a.remote === 'unconfirmed') out.push(C.badge('원격 미확인', 'warn', 'info'));
    return out;
  };
  C.devicesText = function devicesText(a) {
    const devs = LA.store.state.devices.filter((d) => d.on);
    if (!LA.store.state.signedIn) return '이 휴대폰에서 울려요';
    if (!LA.store.active(a)) return devs.length ? '켜면 ' + devs.map((d) => d.name).join(' · ') + '에서 울려요' : '';
    return devs.map((d) => d.name).join(' · ') + '에서 울려요';
  };

  /* 뷰파인더 카드(오늘·편집·울림 공용 틀) */
  C.vf = function vf(a, opt = {}) {
    const now = new Date();
    const on = LA.store.active(a);
    const next = LA.nextOcc(a, now);
    const g = a.groupId ? LA.store.group(a.groupId) : null;
    const card = h('article', { class: 'vf' + (on ? '' : ' is-off') + (opt.cls ? ' ' + opt.cls : ''), 'data-sky': a.sky, 'data-vt': 'vf-' + a.id, 'aria-label': (opt.ariaPrefix || '') + LA.fmt(a.h, a.m) + ' ' + a.name },
      C.art(),
      h('div', { class: 'vf-top' },
        h('span', { class: 'chip-glass' }, icon(a.kind === 'group' ? 'users' : 'user', 16), h('span', null, g ? g.name : '개인 알람')),
        opt.toggle ? C.switch(on, (v) => opt.toggle(v), { cls: 'sw--glass', label: a.kind === 'group' ? '내 참여: ' + a.name : '알람 켜기: ' + a.name }) : null),
      h('div', { class: 'vf-mid' },
        h('div', { class: 'vf-time' }, LA.fmt(a.h, a.m)),
        h('div', { class: 'vf-when' }, on && next ? LA.dayLabel(next, now) + ' · ' + LA.until(next - now) : (a.kind === 'group' ? '참여하면 울려요 · ' : '꺼져 있어요 · ') + LA.daysText(a.days))),
      h('div', { class: 'vf-badges' }, C.alarmBadges(a)),
      h('div', { class: 'vf-bottom' },
        h('span', { class: 'vf-cap' }, a.name || '알람'),
        h('span', { class: 'vf-dev' }, icon('phone', 14), C.devicesText(a))));
    return card;
  };

  /* 친구 줄: 큰 원형 아바타 + 이름 + 상태(공개 멤버만) */
  C.friendRow = function friendRow(a, opt = {}) {
    const st = LA.store.state;
    const sec = h('section', { class: 'friends' + (opt.cls ? ' ' + opt.cls : ''), 'aria-label': '함께 깨는 사람' });
    if (!st.signedIn) {
      sec.append(h('div', { class: 'friends-solo' }, avatar(LA.store.me(), { size: 52, decorative: true }),
        h('div', { class: 'friends-solo-text' }, h('strong', null, '지금은 이 기기에서만'), h('span', null, '그룹은 만 16세 이상 계정이 필요해요')),
        h('button', { type: 'button', class: 'btn btn--ghost btn--s', onclick: () => LA.app.startAccount() }, '계정 연결')));
      return sec;
    }
    if (!a || a.kind !== 'group') {
      sec.append(h('div', { class: 'friends-solo' }, avatar(LA.store.me(), { size: 52, decorative: true }),
        h('div', { class: 'friends-solo-text' }, h('strong', null, '개인 알람'), h('span', null, '그룹에 보이지 않고 나만 봐요'))));
      return sec;
    }
    const g = LA.store.group(a.groupId);
    const sum = LA.store.summary(a);
    const rs = LA.store.responses(a);
    const o = sum.occ;
    const occLabel = o ? LA.dayLabel(new Date(o.at)).replace(/ \(.\)/, '') + ' ' + LA.fmtDate(new Date(o.at)) + ' 회차' : '';
    sec.append(
      h('div', { class: 'friends-head' },
        h('h2', { class: 'friends-title' }, o ? occLabel : '함께 깨는 사람'),
        h('button', { type: 'button', class: 'linkbtn', onclick: () => LA.app.go('group', { id: g.id }) }, g.name, icon('right', 16))),
      h('p', { class: 'friends-sum', 'aria-live': 'polite' },
        o ? [h('strong', { class: 'sum-num' }, '공개 멤버 ' + sum.pubResponded + '명 응답'), sum.privateCount ? h('span', { class: 'sum-lock' }, icon('lock', 13), '비공개 ' + sum.privateCount + '명') : null]
          : '울리면 공개를 켠 멤버의 해제·스누즈만 보여요'),
      h('ul', { class: 'friends-row', role: 'list' }, rs.map((r) => {
        const key = a.id + ':' + r.p.id + ':' + r.st + ':' + (o ? o.at : 0);
        const fresh = o && r.st !== 'private' && r.st !== 'none' && LA.motion.isNew(key) && opt.animate !== false;
        const av = avatar(r.p, { size: 58, state: o || r.st === 'ringing' ? r.st : (r.st === 'private' ? 'private' : null), cls: fresh ? 'is-new' : '' });
        const cap = r.me ? (r.timeout ? '자동 종료' : (o || r.st === 'ringing' ? LA.STATE_TEXT[r.st] : '나')) : (r.st === 'private' ? '비공개' : (o ? LA.STATE_TEXT[r.st] : ''));
        return h('li', { class: 'friend' + (r.me ? ' is-me' : '') },
          av,
          h('span', { class: 'friend-name' }, r.me ? '나' : r.p.name),
          cap ? h('span', { class: 'friend-cap', 'data-st': r.st, 'aria-hidden': 'true' }, cap) : null);
      })));
    return sec;
  };
})();
