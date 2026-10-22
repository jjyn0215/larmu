/* DOM 헬퍼. 모든 문자열은 텍스트 노드(textContent)로만 넣는다 — innerHTML 사용 없음. */
(function () {
  'use strict';

  const SVGNS = 'http://www.w3.org/2000/svg';

  function append(el, kid) {
    if (kid == null || kid === false || kid === true) return;
    if (Array.isArray(kid)) { kid.forEach((k) => append(el, k)); return; }
    el.appendChild(kid instanceof Node ? kid : document.createTextNode(String(kid)));
  }

  /* h('button', {class, text, onclick, 'aria-label', style, disabled}, ...children) */
  function h(tag, props) {
    const el = document.createElement(tag);
    if (props) {
      Object.keys(props).forEach((k) => {
        const v = props[k];
        if (v == null || v === false) return;
        if (k === 'class') el.className = v;
        else if (k === 'text') el.textContent = v;
        else if (k === 'style') el.setAttribute('style', v);
        else if (k.slice(0, 2) === 'on' && typeof v === 'function') el.addEventListener(k.slice(2), v);
        else if (k === 'value') el.value = v;
        else if (k === 'checked' || k === 'disabled' || k === 'selected') el[k] = !!v;
        else el.setAttribute(k, v === true ? '' : String(v));
      });
    }
    for (let i = 2; i < arguments.length; i++) append(el, arguments[i]);
    return el;
  }

  /* 직접 그린 24px 라인 아이콘(정적 경로 데이터) */
  const ICONS = {
    plus: ['M12 5v14', 'M5 12h14'],
    close: ['M6 6l12 12', 'M18 6L6 18'],
    back: ['M15 5l-7 7 7 7'],
    chev: ['M9 5l7 7-7 7'],
    up: ['M6 15l6-6 6 6'],
    down: ['M6 9l6 6 6-6'],
    sun: ['M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z', 'M12 2.5v2', 'M12 19.5v2', 'M4.6 4.6l1.4 1.4', 'M18 18l1.4 1.4', 'M2.5 12h2', 'M19.5 12h2', 'M4.6 19.4L6 18', 'M18 6l1.4-1.4'],
    people: ['M9 5a3.2 3.2 0 1 0 0 6.4a3.2 3.2 0 1 0 0-6.4z', 'M3.5 19.5a5.5 5.5 0 0 1 11 0', 'M16.4 6.6a2.6 2.6 0 1 1 0 5.2', 'M16.5 14.2a4.6 4.6 0 0 1 4 5.3'],
    journal: ['M6.5 3.5h11a1.5 1.5 0 0 1 1.5 1.5v14a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 5 19V5a1.5 1.5 0 0 1 1.5-1.5z', 'M9 8h6', 'M9 12h6', 'M9 16h3'],
    shield: ['M12 3l7 3v5.2c0 4.4-3 7.8-7 9.8-4-2-7-5.4-7-9.8V6z', 'M9 12l2.2 2.2L15.5 10'],
    alert: ['M12 3l7 3v5.2c0 4.4-3 7.8-7 9.8-4-2-7-5.4-7-9.8V6z', 'M12 8v5', 'M12 16.2v.1'],
    wifiOff: ['M3 3l18 18', 'M8.6 16.4a5 5 0 0 1 6.8 0', 'M5 12.6a10 10 0 0 1 4.6-2.4', 'M19 12.6a10 10 0 0 0-3-1.9', 'M12 20h.01'],
    link: ['M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1', 'M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1'],
    bellOff: ['M3 3l18 18', 'M8.2 5.2A6 6 0 0 1 18 11v4', 'M6 11v5l-1.5 2H17', 'M10 20.5a2 2 0 0 0 4 0'],
    bell: ['M6 16v-5a6 6 0 1 1 12 0v5l1.5 2h-15z', 'M10 20.5a2 2 0 0 0 4 0'],
    lock: ['M6.5 11h11a1.5 1.5 0 0 1 1.5 1.5v6a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 5 18.5v-6A1.5 1.5 0 0 1 6.5 11z', 'M8 11V8a4 4 0 0 1 8 0v3'],
    check: ['M5 12.5l4.5 4.5L19 7.5'],
    trash: ['M4 7h16', 'M10 11v6', 'M14 11v6', 'M6 7l1 13h10l1-13', 'M9 7V4h6v3'],
    globe: ['M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z', 'M3 12h18', 'M12 3c2.5 2.6 3.8 5.6 3.8 9s-1.3 6.4-3.8 9c-2.5-2.6-3.8-5.6-3.8-9S9.5 5.6 12 3z'],
    monitor: ['M4.5 4h15A1.5 1.5 0 0 1 21 5.5v9a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 14.5v-9A1.5 1.5 0 0 1 4.5 4z', 'M8 20h8', 'M12 16v4'],
    phone: ['M8.5 2.5h7A1.5 1.5 0 0 1 17 4v16a1.5 1.5 0 0 1-1.5 1.5h-7A1.5 1.5 0 0 1 7 20V4a1.5 1.5 0 0 1 1.5-1.5z', 'M11 18h2'],
    spark: ['M12 3.5v4', 'M12 16.5v4', 'M3.5 12h4', 'M16.5 12h4', 'M6 6l2.6 2.6', 'M15.4 15.4L18 18', 'M18 6l-2.6 2.6', 'M8.6 15.4L6 18'],
    wave: ['M3.5 12c2.2-3.6 4.6-3.6 6.8 0s4.6 3.6 6.8 0', 'M17.1 12c1-1.6 2.1-2.4 3.4-2.4'],
    copy: ['M10.5 9h8A1.5 1.5 0 0 1 20 10.5v8a1.5 1.5 0 0 1-1.5 1.5h-8A1.5 1.5 0 0 1 9 18.5v-8A1.5 1.5 0 0 1 10.5 9z', 'M5 15V5.5A1.5 1.5 0 0 1 6.5 4H15'],
    user: ['M12 4a3.8 3.8 0 1 0 0 7.6a3.8 3.8 0 1 0 0-7.6z', 'M4.5 20a7.5 7.5 0 0 1 15 0'],
    edit: ['M4 20h4L19 9l-4-4L4 16z', 'M13.5 6.5l4 4'],
    clock: ['M12 3.5a8.5 8.5 0 1 0 0 17a8.5 8.5 0 1 0 0-17z', 'M12 7.5V12l3 2']
  };

  function icon(name, cls) {
    const svg = document.createElementNS(SVGNS, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('class', 'ic' + (cls ? ' ' + cls : ''));
    svg.setAttribute('aria-hidden', 'true');
    svg.setAttribute('focusable', 'false');
    (ICONS[name] || []).forEach((d) => {
      const p = document.createElementNS(SVGNS, 'path');
      p.setAttribute('d', d);
      svg.appendChild(p);
    });
    return svg;
  }

  function svgEl(tag, attrs) {
    const el = document.createElementNS(SVGNS, tag);
    Object.keys(attrs || {}).forEach((k) => el.setAttribute(k, String(attrs[k])));
    return el;
  }

  /* 세리프 이탤릭 강조. tone: dismiss|snooze|ring|applied|quiet|sun */
  function em(text, tone) {
    return h('em', { class: 'it' + (tone ? ' t-' + tone : '') }, text);
  }

  /* 스위치: 48px 터치 영역 안에 52×32 트랙 */
  function sw(o) {
    return h('button', {
      class: 'sw' + (o.small ? ' sw-s' : ''), type: 'button', role: 'switch', 'aria-checked': o.checked ? 'true' : 'false',
      'aria-label': o.label || null, 'aria-labelledby': o.labelledby || null, 'aria-describedby': o.describedby || null,
      'data-k': o.k, disabled: o.disabled,
      onclick: (e) => { e.stopPropagation(); o.onchange(!o.checked); }
    }, h('span', { class: 'sw-track' }, h('span', { class: 'sw-thumb' })));
  }

  /* 세그먼트(라디오 그룹). opts: [{v, label, sub, disabled}] */
  function seg(o) {
    const wrap = h('div', { class: 'seg' + (o.cls ? ' ' + o.cls : ''), role: 'radiogroup', 'aria-label': o.label || null, 'aria-labelledby': o.labelledby || null, 'data-seg': o.k });
    const btns = o.opts.map((x, i) => h('button', {
      type: 'button', role: 'radio', class: 'seg-b', 'aria-checked': x.v === o.value ? 'true' : 'false',
      tabindex: x.v === o.value ? '0' : '-1', disabled: x.disabled, 'data-k': o.k + '-' + x.v,
      onclick: () => { if (x.v !== o.value) o.onchange(x.v); },
      onkeydown: (e) => {
        const dir = e.key === 'ArrowRight' || e.key === 'ArrowDown' ? 1 : e.key === 'ArrowLeft' || e.key === 'ArrowUp' ? -1 : 0;
        if (!dir) return;
        e.preventDefault();
        for (let j = 1; j <= o.opts.length; j++) {
          const n = o.opts[(i + dir * j + o.opts.length * 2) % o.opts.length];
          if (!n.disabled) { o.onchange(n.v); break; }
        }
      }
    }, h('span', { class: 'seg-l' }, x.label), x.sub ? h('span', { class: 'seg-s' }, x.sub) : null));
    btns.forEach((b) => wrap.appendChild(b));
    return wrap;
  }

  /* 칩 버튼: 48px 터치 영역 + 시각 알약 */
  function chip(o) {
    return h('button', {
      type: 'button', class: 'chip' + (o.cls ? ' ' + o.cls : ''), 'data-k': o.k, onclick: o.onclick,
      'aria-pressed': o.pressed == null ? null : (o.pressed ? 'true' : 'false'), 'aria-label': o.aria || null,
      role: o.role || null, 'aria-checked': o.checked == null ? null : (o.checked ? 'true' : 'false'), disabled: o.disabled
    }, h('span', { class: 'chip-p' }, o.icon ? icon(o.icon) : null, o.label));
  }

  /* 이니셜 아바타. hue로 색, ring으로 상태 테두리 */
  function avatar(m, o) {
    o = o || {};
    return h('span', {
      class: 'av' + (o.size ? ' av-' + o.size : '') + (o.ring ? ' r-' + o.ring : ''),
      style: '--h:' + (m.hue == null ? 20 : m.hue), 'aria-hidden': o.label ? null : 'true', role: o.label ? 'img' : null, 'aria-label': o.label || null
    }, m.ini);
  }

  window.LAUI = { h, icon, svgEl, em, sw, seg, chip, avatar };
})();
