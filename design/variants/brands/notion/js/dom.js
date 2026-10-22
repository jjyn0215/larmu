/* DOM 헬퍼 · 직접 그린 아이콘 · 공통 블록(태그, 속성 행, 스위치, 아바타, 콜아웃).
   문자열은 항상 텍스트 노드로만 넣는다(innerHTML 미사용 → XSS 차단). SVG는 고정 경로 데이터만 사용. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const SVG_NS = 'http://www.w3.org/2000/svg';

  /** h('div.cls#id', {attrs/on*}, ...children) */
  function h(sel, props, ...kids) {
    if (props == null || typeof props !== 'object' || props instanceof Node || Array.isArray(props)) {
      if (props != null) kids.unshift(props);
      props = {};
    }
    const m = sel.match(/^([a-z0-9-]+)?((?:[.#][\w-]+)*)$/i);
    const el = document.createElement((m && m[1]) || 'div');
    if (m && m[2]) {
      m[2].replace(/([.#])([\w-]+)/g, (_, t, v) => { if (t === '.') el.classList.add(v); else el.id = v; });
    }
    for (const k in props) {
      const v = props[k];
      if (v == null || v === false) continue;
      if (k === 'class') { String(v).split(/\s+/).filter(Boolean).forEach(c => el.classList.add(c)); }
      else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
      else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2).toLowerCase(), v);
      else if (k === 'text') el.textContent = v;
      else if (k === 'value') el.value = v;
      else if (k === 'checked' || k === 'disabled' || k === 'readOnly') el[k] = !!v;
      else if (k === 'dataset') Object.assign(el.dataset, v);
      else el.setAttribute(k, v === true ? '' : String(v));
    }
    append(el, kids);
    return el;
  }
  function append(el, kids) {
    for (const k of kids) {
      if (k == null || k === false) continue;
      if (Array.isArray(k)) append(el, k);
      else if (k instanceof Node) el.appendChild(k);
      else el.appendChild(document.createTextNode(String(k)));
    }
  }

  /* ── 아이콘(24×24 라인, 직접 그림). 일부 경로는 저장소 기존 시안 design/js/icons.js와 같은 자체 도형 ── */
  const P = {
    sunrise: 'M3 18h18M6.5 18a5.5 5.5 0 0 1 11 0|M12 5v3M4.9 9.9l2 2M19.1 9.9l-2 2|M8 21h8',
    users: 'C9,8.5,3.2|M3.5 19a5.5 5.5 0 0 1 11 0|C17,9.5,2.6|M15.5 14.2A4.6 4.6 0 0 1 21 18.6',
    history: 'M3.5 12a8.5 8.5 0 1 0 2.6-6.1|M3 4.5v4h4|M12 7.5V12l3 2',
    plus: 'M12 5v14M5 12h14',
    chevR: 'm9.5 6 6 6-6 6', chevL: 'm14.5 6-6 6 6 6', chevD: 'm6 9.5 6 6 6-6', chevUD: 'm8 9 4-4 4 4M8 15l4 4 4-4',
    close: 'M6 6l12 12M18 6 6 18',
    check: 'm5 12.5 4.5 4.5L19 7.5',
    alert: 'M12 4 2.8 19.5h18.4L12 4Z|M12 10v4.2M12 17v.2',
    info: 'C12,12,9|M12 11v5.5M12 7.8v.2',
    bell: 'M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 2h-15l1.5-2Z|M10 20.5a2.2 2.2 0 0 0 4 0',
    bellOff: 'M8.3 5.9A6 6 0 0 1 18 11v4M6 11v5.5l-1.5 2H17|M10 20.5a2.2 2.2 0 0 0 4 0M3.5 3.5l17 17',
    alarm: 'C12,13,7.5|M12 9v4.2l2.6 1.6M4 5.5 6.8 3M20 5.5 17.2 3',
    shield: 'M12 3 4.5 6v5.5c0 4.5 3.2 8.2 7.5 9.5 4.3-1.3 7.5-5 7.5-9.5V6L12 3Z|m8.8 12 2.3 2.3 4.2-4.3',
    gear: 'C12,12,3|M12 2.8v2.4M12 18.8v2.4M2.8 12h2.4M18.8 12h2.4M5.5 5.5l1.7 1.7M16.8 16.8l1.7 1.7M5.5 18.5l1.7-1.7M16.8 7.2l1.7-1.7',
    user: 'C12,8.5,3.8|M4.5 20a7.5 7.5 0 0 1 15 0',
    globe: 'C12,12,9|M3 12h18M12 3c2.6 2.7 3.8 5.7 3.8 9s-1.2 6.3-3.8 9c-2.6-2.7-3.8-5.7-3.8-9S9.4 5.7 12 3Z',
    vibrate: 'R8,4,8,16,2|M4.5 8v8M2 10v4M19.5 8v8M22 10v4',
    volume: 'M4 9.5h3.5L12 5.5v13l-4.5-4H4v-5Z|M15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11',
    battery: 'R3,7.5,16,9,2|M21.5 10.5v3M6 10.5v3M9 10.5v3',
    fullscreen: 'M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5',
    lock: 'R5,10.5,14,10,2|M8 10.5V8a4 4 0 0 1 8 0v2.5',
    wifiOff: 'M3 3l18 18M8.5 16a5 5 0 0 1 6.2-.5M5 12.6a10 10 0 0 1 4.5-2.4M14.8 10.3A10 10 0 0 1 19 12.6M2 9a15 15 0 0 1 4.3-2.6M12 4.5a15 15 0 0 1 10 4.5|M12 19.5v.1',
    sync: 'M4.5 12a7.5 7.5 0 0 1 13-5.1L19.5 9|M19.5 4.5V9H15M19.5 12a7.5 7.5 0 0 1-13 5.1L4.5 15|M4.5 19.5V15H9',
    question: 'C12,12,9|M9.6 9.3a2.5 2.5 0 1 1 3.4 2.4c-.6.3-1 .8-1 1.5v.6M12 16.8v.2',
    trash: 'M4.5 6.5h15M9.5 6.5V4.5h5v2M6.5 6.5l1 13.5h9l1-13.5|M10 10.5v6M14 10.5v6',
    download: 'M12 4v11M7.5 10.5 12 15l4.5-4.5M5 19.5h14',
    link: 'M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1|M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1',
    phone: 'R6.5,2.5,11,19,2.5|M10.5 18.5h3',
    tablet: 'R4,3,16,18,2.5|M10.5 18h3',
    monitor: 'R3,4,18,12.5,2|M8.5 20.5h7M12 16.5v4',
    snooze: 'M4 4.5h5l-5 6h5|M13 10.5h4l-4 5h4|M12.5 20.5a8 8 0 0 0 7.8-6.2',
    stop: 'C12,12,9|R8.8,8.8,6.4,6.4,1',
    edit: 'M4 20h4L19 9a2.8 2.8 0 0 0-4-4L4 16v4Z|m13.5 6.5 4 4',
    calendar: 'R3.5,5,17,15.5,2|M3.5 10h17M8 3v4M16 3v4',
    eye: 'M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12Z|C12,12,3',
    eyeOff: 'M3.5 3.5l17 17M10 6a9.5 9.5 0 0 1 2-.5c6 0 9.5 6.5 9.5 6.5a17 17 0 0 1-2.6 3.4M6.6 7.4C4 9.3 2.5 12 2.5 12S6 18.5 12 18.5a9 9 0 0 0 4.3-1.1|M9.9 9.9a3 3 0 0 0 4.2 4.2',
    logout: 'M14 4.5H6.5v15H14|M10.5 12H21M17.5 8.5 21 12l-3.5 3.5',
    moon: 'M19.5 14.5A8 8 0 1 1 9.5 4.5a6.5 6.5 0 0 0 10 10Z',
    sun: 'C12,12,4|M12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M5.3 18.7l1.4-1.4M17.3 6.7l1.4-1.4',
    pending: 'C12,12,9|M12 7.5V12l3 1.8',
    mail: 'R3.5,5.5,17,13,2|m4 7 8 6 8-6',
    data: 'M4.5 6c0-1.5 3.4-2.8 7.5-2.8s7.5 1.3 7.5 2.8-3.4 2.8-7.5 2.8S4.5 7.5 4.5 6Z|M4.5 6v12c0 1.5 3.4 2.8 7.5 2.8s7.5-1.3 7.5-2.8V6M4.5 12c0 1.5 3.4 2.8 7.5 2.8s7.5-1.3 7.5-2.8',
    /* Notion식 도구 아이콘(새로 그림) */
    table: 'R3.5,4.5,17,15,2|M3.5 9.5h17M3.5 14.5h17M9.5 9.5v10',
    board: 'R3.5,4.5,5,15,1.5|R9.5,4.5,5,10,1.5|R15.5,4.5,5,12.5,1.5',
    list: 'M9 6.5h11M9 12h11M9 17.5h11|D4.5,6.5|D4.5,12|D4.5,17.5',
    filter: 'M4 6.5h16M7 12h10M10 17.5h4',
    sort: 'M7 4.5v15M3.8 16.3 7 19.5l3.2-3.2M17 19.5v-15M13.8 7.7 17 4.5l3.2 3.2',
    search: 'C10.5,10.5,6|m15 15 5 5',
    more: 'D5.5,12|D12,12|D18.5,12',
    caret: 'F9,7,15,12,9,17',
    drag: 'D9,6|D15,6|D9,12|D15,12|D9,18|D15,18',
    peek: 'R3.5,4.5,17,15,2|M13.5 4.5v15',
    at: 'C12,12,3.5|M15.5 12v1.5a2.5 2.5 0 0 0 5 0V12a8.5 8.5 0 1 0-3.3 6.7',
    comment: 'M4.5 5.5h15v10.5h-8.5L6.5 19.5V16H4.5V5.5Z',
    slash: 'R3.5,3.5,17,17,3|m14.5 7.5-5 9',
    compose: 'M12 4.5H6.5a2 2 0 0 0-2 2v11a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2V12|M17.5 3.5 20.5 6.5 12.5 14.5H9.5v-3l8-8Z',
    type: 'M5 6.5h14M12 6.5v12',
    repeat: 'M4.5 11V9.5a3 3 0 0 1 3-3h11l-3-3|M19.5 13v1.5a3 3 0 0 1-3 3h-11l3 3',
    select: 'C12,12,8.5|m8.5 10.5 3.5 3.5 3.5-3.5',
    checkbox: 'R4,4,16,16,3|m8 12.3 2.8 2.8L16.2 9.5',
    box: 'R4,4,16,16,3',
    hash: 'M9.5 4 7.5 20M16.5 4l-2 16M4.5 9h16M3.5 15h16',
    share: 'M12 15V4M8 7.5 12 3.5l4 4|M5 12v7.5h14V12',
    key: 'C8,15,4|m11 12 8.5-8.5M16 7l2.5 2.5',
    send: 'M4 12 20 4.5 13 20l-2.2-6.8L4 12Z',
    google: 'C12,12,9|M16.5 12H12M16.4 12a4.5 4.5 0 1 1-1.3-3.2',
    /* 페이지 아이콘(글리프) — 이모지 대신 직접 그린 그림 */
    coffee: 'M4.5 9.5h12v5a5 5 0 0 1-5 5h-2a5 5 0 0 1-5-5v-5Z|M16.5 11h1.5a2.5 2.5 0 0 1 0 5h-1.8|M8.5 3.5c-.8 1 .8 2 0 3M12.5 3.5c-.8 1 .8 2 0 3',
    book: 'M4 5.5c2.7-1 5.3-1 8 .8 2.7-1.8 5.3-1.8 8-.8v13c-2.7-1-5.3-1-8 .8-2.7-1.8-5.3-1.8-8-.8v-13Z|M12 6.3v13',
    pill: 'M8.5 19.5a4.6 4.6 0 0 1-6.5-6.5l8.5-8.5a4.6 4.6 0 0 1 6.5 6.5l-8.5 8.5Z|M6.3 8.8l8.9 8.9',
    home: 'M4 11 12 4.5 20 11|M6 9.5V20h12V9.5|M10 20v-5.5h4V20',
    mountain: 'M2.5 19.5 9 8.5l4 6.5 2.5-3.5 6 8H2.5Z|M7.4 11.2 9 12.6l1.6-1.4',
    recycle: 'M7.5 9.5 10 5.2a2.3 2.3 0 0 1 4 0l1.2 2|M13.6 7.6h2.7V4.9|M18.3 12.2l2 3.5a2.3 2.3 0 0 1-2 3.4h-2.6|M17.2 17.3l-1.5 1.8 1.5 1.9|M8.5 19.1H6a2.3 2.3 0 0 1-2-3.4l1.4-2.4|M3.9 15l1.5-1.7 2.3.6',
    run: 'C14.5,4.8,1.8|M9.5 21l2.2-5.2 3 2.6V21|M7 12.5 9.6 8.6l4 .9 2 3.2 3 .8|M11.7 15.8l-1.5-6.6'
  };

  function icon(name, cls) {
    const spec = P[name];
    const svg = document.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '1.8');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    svg.setAttribute('aria-hidden', 'true');
    svg.setAttribute('focusable', 'false');
    svg.setAttribute('class', 'ic' + (cls ? ' ' + cls : ''));
    if (!spec) { console.warn('icon missing', name); return svg; }
    for (const part of spec.split('|')) {
      let el;
      const t = part[0], a = part.slice(1).split(',').map(Number);
      if (t === 'C' && part[1] !== ' ') {
        el = document.createElementNS(SVG_NS, 'circle');
        el.setAttribute('cx', a[0]); el.setAttribute('cy', a[1]); el.setAttribute('r', a[2]);
      } else if (t === 'R' && /^R[\d.]/.test(part)) {
        el = document.createElementNS(SVG_NS, 'rect');
        el.setAttribute('x', a[0]); el.setAttribute('y', a[1]); el.setAttribute('width', a[2]); el.setAttribute('height', a[3]); el.setAttribute('rx', a[4]);
      } else if (t === 'D' && /^D[\d.]/.test(part)) {
        el = document.createElementNS(SVG_NS, 'circle');
        el.setAttribute('cx', a[0]); el.setAttribute('cy', a[1]); el.setAttribute('r', 1.35);
        el.setAttribute('fill', 'currentColor'); el.setAttribute('stroke', 'none');
      } else if (t === 'F' && /^F[\d.]/.test(part)) {
        el = document.createElementNS(SVG_NS, 'path');
        el.setAttribute('d', `M${a[0]} ${a[1]}L${a[2]} ${a[3]}L${a[4]} ${a[5]}Z`);
        el.setAttribute('fill', 'currentColor'); el.setAttribute('stroke', 'none');
      } else {
        el = document.createElementNS(SVG_NS, 'path');
        el.setAttribute('d', part);
      }
      svg.appendChild(el);
    }
    return svg;
  }

  /* 페이지 아이콘: 글리프 + 자체 태그 색. size = s(20) | m(28) | l(56) */
  const GLYPHS = ['sunrise', 'alarm', 'coffee', 'book', 'pill', 'run', 'home', 'mountain', 'recycle', 'moon', 'bell', 'users'];
  const COLORS = ['gray', 'sand', 'rose', 'sage', 'sky', 'lilac'];
  function pageIcon(ic, size, label) {
    const g = ic || { glyph: 'alarm', color: 'gray' };
    return h('span', { class: `pi pi-${size || 's'} c-${g.color}`, 'aria-hidden': label ? null : 'true', role: label ? 'img' : null, 'aria-label': label || null }, icon(g.glyph));
  }

  /* 태그(선택 속성 값) */
  function tag(text, color, iconName) {
    return h('span', { class: `tag t-${color || 'gray'}` }, iconName ? icon(iconName) : null, text);
  }

  /* 스위치: role=switch, 48px 터치 영역 */
  function sw(on, label, onChange, opts = {}) {
    const b = h('button', {
      type: 'button', class: 'sw' + (opts.small ? ' sw-s' : ''), role: 'switch', 'aria-checked': on ? 'true' : 'false',
      'aria-label': label, disabled: opts.disabled || null,
      onclick: e => { e.stopPropagation(); onChange(!on, b); }
    }, h('span.sw-track', h('span.sw-knob')));
    return b;
  }

  /* 아바타: 이름 첫 글자(사진 없음) */
  function avatar(name, opts = {}) {
    const ch = (name || '?').trim().charAt(0);
    return h('span', { class: 'av' + (opts.size ? ' av-' + opts.size : ''), 'aria-hidden': 'true', dataset: { tone: String((name || '').length % 6) } }, ch);
  }

  /* 속성 행(Notion property row): 아이콘 + 이름(회색) + 값. onClick이 있으면 버튼 */
  function prop(iconName, label, value, opts = {}) {
    const inner = [
      h('span.prop-k', icon(iconName), h('span', label)),
      value == null && opts.trailing ? null : h('span.prop-v', value == null || value === '' ? h('span.empty', '비어 있음') : value)
    ];
    if (opts.onClick) {
      return h('button', { type: 'button', class: 'prop prop-btn' + (opts.cls ? ' ' + opts.cls : ''), onclick: opts.onClick, 'aria-label': opts.aria || null, disabled: opts.disabled || null },
        inner, h('span.prop-chev', icon('chevR')));
    }
    return h('div', { class: 'prop' + (opts.cls ? ' ' + opts.cls : '') }, inner, opts.trailing || null);
  }

  /* 콜아웃 블록 */
  function callout(iconName, body, tone, action) {
    return h('div', { class: 'callout' + (tone ? ' co-' + tone : '') },
      h('span.co-ic', icon(iconName)), h('div.co-body', body), action || null);
  }

  /* 단추 */
  function btn(label, onClick, cls, iconName, attrs) {
    return h('button', Object.assign({ type: 'button', class: 'btn ' + (cls || ''), onclick: onClick }, attrs || {}),
      iconName ? icon(iconName) : null, label != null ? h('span', label) : null);
  }
  function iconBtn(iconName, label, onClick, cls, attrs) {
    return h('button', Object.assign({ type: 'button', class: 'ibtn ' + (cls || ''), 'aria-label': label, title: label, onclick: onClick }, attrs || {}), icon(iconName));
  }

  /* 제안 배지(PRD에 없는 기능) */
  function proposal(extra) { return h('span', { class: 'proposal', title: 'PRD에 없는 기능 — 제안' }, '제안' + (extra ? ' · ' + extra : '')); }

  function clear(el) { while (el.firstChild) el.removeChild(el.firstChild); return el; }

  LA.dom = { h, icon, pageIcon, tag, sw, avatar, prop, callout, btn, iconBtn, proposal, clear, GLYPHS, COLORS };
})(window.LA);
