/* 공통 컴포넌트. 모든 문자열은 텍스트 노드로만 들어간다. */
(function () {
  'use strict';
  const { h, icon } = window.Dom;
  const St = window.Store;
  const A = () => window.App;

  function btn(label, opts = {}) {
    const cls = 'btn ' + (opts.kind ? 'btn-' + opts.kind : 'btn-primary') + (opts.cls ? ' ' + opts.cls : '');
    return h('button', { type: 'button', class: cls, onclick: opts.onclick, disabled: opts.disabled, 'aria-label': opts.aria, 'aria-describedby': opts.describedby, id: opts.id },
      opts.icon ? icon(opts.icon, opts.iconSize || 22) : null,
      h('span', { class: 'btn-label', text: label }),
      opts.sub ? h('span', { class: 'btn-sub', text: opts.sub }) : null);
  }
  function roundBtn(ic, label, onclick, cls) {
    return h('button', { type: 'button', class: 'round-btn ' + (cls || ''), 'aria-label': label, onclick }, icon(ic, 22));
  }
  function linkBtn(label, onclick, cls) {
    return h('button', { type: 'button', class: 'link-btn ' + (cls || ''), onclick, text: label });
  }

  /** 스위치(M6: 켜지면 손잡이 안의 해가 돌며 떠오른다). */
  function toggle(checked, label, onchange, opts = {}) {
    const el = h('button', {
      type: 'button', role: 'switch', class: 'switch' + (opts.cls ? ' ' + opts.cls : ''), 'aria-checked': String(!!checked),
      'aria-label': label, disabled: opts.disabled, id: opts.id,
    }, h('span', { class: 'switch-track' }, h('span', { class: 'switch-thumb' }, icon('sun', 16, 'thumb-sun'))));
    el.addEventListener('click', (e) => {
      e.stopPropagation();
      const next = el.getAttribute('aria-checked') !== 'true';
      if (opts.confirm) { onchange(next, el); return; }      // 시트에서 확정하는 스위치는 즉시 바꾸지 않는다
      el.setAttribute('aria-checked', String(next));
      onchange(next, el);
    });
    return el;
  }

  /** 라디오 그룹(알약 세그먼트). */
  function segmented(name, options, value, onchange, opts = {}) {
    const wrap = h('div', { class: 'seg' + (opts.cls ? ' ' + opts.cls : ''), role: 'radiogroup', 'aria-label': name });
    options.forEach((o) => {
      const on = o.value === value;
      const b = h('button', {
        type: 'button', role: 'radio', class: 'seg-opt' + (on ? ' on' : '') + (o.locked ? ' locked' : ''), 'aria-checked': String(on),
        tabindex: on ? '0' : '-1', 'aria-disabled': o.locked ? 'true' : null, 'aria-describedby': o.describedby,
      }, o.icon ? icon(o.icon, 18) : null, h('span', { text: o.label }));
      b.addEventListener('click', () => { if (o.locked) { if (o.onLocked) o.onLocked(); return; } onchange(o.value); });
      wrap.appendChild(b);
    });
    wrap.addEventListener('keydown', (e) => {
      if (!['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(e.key)) return;
      const items = [...wrap.querySelectorAll('[role=radio]')];
      const i = items.indexOf(document.activeElement);
      if (i < 0) return;
      e.preventDefault();
      const d = (e.key === 'ArrowLeft' || e.key === 'ArrowUp') ? -1 : 1;
      items[(i + d + items.length) % items.length].focus();
    });
    return wrap;
  }

  /** 선택 카드(라디오, 설명 포함). */
  function choiceCards(name, options, value, onchange) {
    const wrap = h('div', { class: 'choices', role: 'radiogroup', 'aria-label': name });
    options.forEach((o) => {
      const on = o.value === value;
      const b = h('button', { type: 'button', role: 'radio', 'aria-checked': String(on), class: 'choice' + (on ? ' on' : ''), tabindex: on ? '0' : '-1' },
        o.art ? h('span', { class: 'choice-art' }, o.art) : null,
        h('span', { class: 'choice-txt' }, h('span', { class: 'choice-t', text: o.label }), o.desc ? h('span', { class: 'choice-d', text: o.desc }) : null),
        h('span', { class: 'choice-check', 'aria-hidden': 'true' }, icon('check', 18)));
      b.addEventListener('click', () => onchange(o.value));
      wrap.appendChild(b);
    });
    return wrap;
  }

  function chip(label, opts = {}) {
    return h(opts.onclick ? 'button' : 'span', {
      type: opts.onclick ? 'button' : null, class: 'chip ' + (opts.tone ? 'tone-' + opts.tone : '') + (opts.on ? ' on' : ''),
      onclick: opts.onclick, 'aria-pressed': opts.pressable ? String(!!opts.on) : null,
    }, opts.icon ? icon(opts.icon, 16) : null, h('span', { text: label }));
  }
  function badge(label, tone) { return h('span', { class: 'badge tone-' + (tone || 'plain'), text: label }); }

  const AV = ['honey', 'coral', 'sage', 'sky', 'lilac', 'peach'];
  function avatar(name, color, size = 40) {
    return h('span', { class: 'avatar av-' + AV[(color || 0) % AV.length], style: { '--av': size + 'px' }, 'aria-hidden': 'true', text: (name || '?').slice(0, 1) });
  }
  function avatarStack(members, max = 4) {
    const wrap = h('span', { class: 'av-stack', 'aria-hidden': 'true' });
    members.slice(0, max).forEach((m) => wrap.appendChild(avatar(m.name, m.color, 30)));
    if (members.length > max) wrap.appendChild(h('span', { class: 'avatar av-more', style: { '--av': '30px' }, text: '+' + (members.length - max) }));
    return wrap;
  }

  function section(title, children, opts = {}) {
    return h('section', { class: 'sec ' + (opts.cls || ''), 'aria-labelledby': opts.id },
      title ? h('h2', { class: 'sec-t', id: opts.id, text: title }) : null,
      opts.sub ? h('p', { class: 'sec-sub', text: opts.sub }) : null,
      children);
  }

  /** 목록 행(라벨/설명 + 오른쪽 컨트롤). */
  function row(label, desc, control, opts = {}) {
    const lid = 'r-' + Math.random().toString(36).slice(2, 8);
    if (control && control.getAttribute && control.getAttribute('role') === 'switch' && !control.hasAttribute('aria-label')) control.setAttribute('aria-labelledby', lid);
    return h(opts.onclick ? 'button' : 'div', { class: 'row ' + (opts.cls || ''), type: opts.onclick ? 'button' : null, onclick: opts.onclick },
      opts.lead || null,
      h('span', { class: 'row-txt' }, h('span', { class: 'row-l', id: lid, text: label }), desc ? h('span', { class: 'row-d', text: desc }) : null),
      control || (opts.onclick ? icon('chevR', 20, 'row-chev') : null));
  }

  function note(text, tone, ic) {
    return h('p', { class: 'note tone-' + (tone || 'plain') }, icon(ic || 'info', 18), h('span', { text }));
  }

  /** 상단 바(둥근 뒤로 버튼 + 제목 + 오른쪽). */
  function topbar(title, opts = {}) {
    return h('header', { class: 'topbar' + (opts.clear ? ' clear' : '') },
      opts.back !== false ? roundBtn('back', '뒤로', opts.onBack || (() => A().back())) : h('span', { class: 'tb-spacer' }),
      title ? h('h1', { class: 'tb-title', text: title, tabindex: '-1' }) : h('span'),
      opts.right || h('span', { class: 'tb-spacer' }));
  }

  /** 단계 점(Headspace 프로그램의 번호 원). */
  function steps(n, cur, label) {
    const wrap = h('ol', { class: 'steps', 'aria-label': label || '단계' });
    for (let i = 1; i <= n; i++) {
      wrap.appendChild(h('li', { class: 'step' + (i < cur ? ' done' : i === cur ? ' cur' : ''), 'aria-current': i === cur ? 'step' : null },
        i < cur ? icon('check', 16) : h('span', { text: String(i) }),
        h('span', { class: 'sr', text: i < cur ? '완료' : i === cur ? '현재 단계' : '다음 단계' })));
    }
    return wrap;
  }

  /** 큰 시각 입력(▲▼). Calm의 시간 알약을 접근성 친화 스테퍼로. */
  function timeStepper(hh, mm, onchange, opts = {}) {
    const col = (val, max, step, label, unit) => {
      const out = h('output', { class: 'ts-num', 'aria-live': 'polite', text: St.pad(val) });
      const set = (v) => { onchange(unit, ((v % max) + max) % max); };
      const up = h('button', { type: 'button', class: 'ts-btn', 'aria-label': label + ' 늘리기', disabled: opts.locked, onclick: () => set(val + step) }, icon('up', 24));
      const dn = h('button', { type: 'button', class: 'ts-btn', 'aria-label': label + ' 줄이기', disabled: opts.locked, onclick: () => set(val - step) }, icon('down', 24));
      const grp = h('div', { class: 'ts-col', role: 'group', 'aria-label': label + ' ' + val + (unit === 'h' ? '시' : '분') }, up, out, dn);
      grp.addEventListener('keydown', (e) => {
        if (opts.locked) return;
        if (e.key === 'ArrowUp') { e.preventDefault(); set(val + step); }
        if (e.key === 'ArrowDown') { e.preventDefault(); set(val - step); }
      });
      return grp;
    };
    return h('div', { class: 'ts' + (opts.locked ? ' locked' : '') },
      col(hh, 24, 1, '시', 'h'), h('span', { class: 'ts-colon', 'aria-hidden': 'true', text: ':' }), col(mm, 60, opts.minStep || 5, '분', 'm'));
  }

  /** 요일 원(Calm 리마인더의 체크 원). */
  function weekdays(days, onchange, opts = {}) {
    const wrap = h('div', { class: 'wd', role: 'group', 'aria-label': '반복 요일' });
    [1, 2, 3, 4, 5, 6, 0].forEach((d) => {
      const on = days.includes(d);
      wrap.appendChild(h('button', {
        type: 'button', class: 'wd-d' + (on ? ' on' : '') + (d === 0 ? ' sun' : ''), 'aria-pressed': String(on), 'aria-label': St.DAY_FULL[d],
        disabled: opts.locked,
        onclick: () => onchange(on ? days.filter((x) => x !== d) : [...days, d]),
      }, h('span', { class: 'wd-l', text: St.DAY[d] }), h('span', { class: 'wd-c', 'aria-hidden': 'true' }, icon('check', 14))));
    });
    return wrap;
  }

  function statusbar(dark) {
    const now = new Date();
    return h('div', { class: 'statusbar' + (dark ? ' on-dark' : ''), 'aria-hidden': 'true' },
      h('span', { class: 'sb-time', text: St.fmt(now.getHours(), now.getMinutes()) }),
      h('span', { class: 'sb-icons' }, h('i', { class: 'sb-sig' }), h('i', { class: 'sb-wifi' }), h('i', { class: 'sb-bat' })));
  }

  function tabbar(active) {
    const tabs = [['today', '오늘', 'sunrise'], ['groups', '함께', 'users'], ['history', '기록', 'history']];
    const nav = h('nav', { class: 'tabbar', 'aria-label': '주요 탭' });
    tabs.forEach(([id, label, ic]) => {
      const on = id === active;
      nav.appendChild(h('button', { type: 'button', class: 'tab' + (on ? ' on' : ''), 'aria-current': on ? 'page' : null, onclick: () => A().tab(id) },
        h('span', { class: 'tab-ic' }, icon(ic, 24)), h('span', { class: 'tab-l', text: label }),
        id === 'groups' && A().S.invites.length && A().S.loggedIn ? h('span', { class: 'tab-dot', 'aria-label': '새 초대' }) : null));
    });
    return nav;
  }

  window.UI = { btn, roundBtn, linkBtn, toggle, segmented, choiceCards, chip, badge, avatar, avatarStack, section, row, note, topbar, steps, timeStepper, weekdays, statusbar, tabbar };
})();
