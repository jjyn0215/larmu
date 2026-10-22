/* DOM 헬퍼 — 모든 문자열은 텍스트 노드로만 넣는다(innerHTML 미사용). */
(function () {
  'use strict';

  function h(tag, props, ...children) {
    const el = document.createElement(tag);
    if (props) {
      for (const [k, v] of Object.entries(props)) {
        if (v == null || v === false) continue;
        if (k === 'class') el.className = Array.isArray(v) ? v.filter(Boolean).join(' ') : v;
        else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
        else if (k === 'dataset') Object.assign(el.dataset, v);
        else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2).toLowerCase(), v);
        else if (k === 'text') el.textContent = v;
        else if (v === true) el.setAttribute(k, '');
        else el.setAttribute(k, String(v));
      }
    }
    append(el, children);
    return el;
  }

  function append(el, children) {
    for (const c of children.flat(Infinity)) {
      if (c == null || c === false) continue;
      el.appendChild(c instanceof Node ? c : document.createTextNode(String(c)));
    }
    return el;
  }

  /* 직접 그린 아이콘(24 viewBox, 굵은 둥근 선). 고유 일러스트·로고 미사용. */
  const P = {
    today: ['M3 18h18', 'M6.5 18a5.5 5.5 0 0 1 11 0', 'M12 4v3', 'M4.6 8.6l2 2', 'M19.4 8.6l-2 2'],
    group: ['M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7z', 'M2.5 20a6.5 6.5 0 0 1 13 0', 'M16 4.3a3.5 3.5 0 0 1 0 6.4', 'M18 14.2a6.5 6.5 0 0 1 3.5 5.8'],
    history: ['M4 6.5A2.5 2.5 0 0 1 6.5 4h11A2.5 2.5 0 0 1 20 6.5v11a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 17.5z', 'M4 9h16', 'M8.5 2.5v3', 'M15.5 2.5v3', 'M8.5 14.5l2.2 2.2 4.5-4.5'],
    plus: ['M12 5v14', 'M5 12h14'],
    check: ['M5 12.5l4.5 4.5L19 7.5'],
    x: ['M6 6l12 12', 'M18 6L6 18'],
    back: ['M19 12H5', 'M11 6l-6 6 6 6'],
    chev: ['M9 6l6 6-6 6'],
    up: ['M6 15l6-6 6 6'],
    down: ['M6 9l6 6 6-6'],
    bell: ['M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15z', 'M10 21h4'],
    lock: ['M6 11h12v9H6z', 'M8.5 11V8a3.5 3.5 0 0 1 7 0v3'],
    eyeoff: ['M3 3l18 18', 'M10.6 6.1A9.8 9.8 0 0 1 12 6c5 0 8.5 4 9.5 6a12 12 0 0 1-2.6 3.4', 'M6.2 7.6C4.3 8.9 3 10.7 2.5 12c1 2 4.5 6 9.5 6 1.6 0 3-.4 4.3-1', 'M9.9 9.9a3 3 0 0 0 4.2 4.2'],
    flame: ['M12 21c-3.9 0-6.5-2.6-6.5-6.2 0-3.3 2.4-5.4 3.8-8.3.3 1.9 1.2 3 2.4 3.6.2-2.6 1.3-5.4 3.6-7.1-.3 3.2 3.2 5.6 3.2 10.4 0 4.3-2.7 7.6-6.5 7.6z'],
    shield: ['M12 3l7 3v5.5c0 4.4-3 8-7 9.5-4-1.5-7-5.1-7-9.5V6z', 'M8.8 12.2l2.2 2.2 4.3-4.3'],
    shieldwarn: ['M12 3l7 3v5.5c0 4.4-3 8-7 9.5-4-1.5-7-5.1-7-9.5V6z', 'M12 8v4.5', 'M12 15.6v.4'],
    link: ['M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1', 'M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1'],
    share: ['M12 3v12', 'M7.5 7.5L12 3l4.5 4.5', 'M5 13v6a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-6'],
    message: ['M4 5h16v11H9l-5 4z'],
    gear: ['M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z', 'M19.4 13.5l1.6 1.2-2 3.4-1.9-.7a7 7 0 0 1-2.1 1.2L14.7 21h-4l-.3-2.4a7 7 0 0 1-2.1-1.2l-1.9.7-2-3.4 1.6-1.2a7 7 0 0 1 0-2.4L4.4 10l2-3.4 1.9.7a7 7 0 0 1 2.1-1.2L10.7 3h4l.3 2.4a7 7 0 0 1 2.1 1.2l1.9-.7 2 3.4-1.6 1.2a7 7 0 0 1 0 2.4z'],
    user: ['M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8z', 'M4 21a8 8 0 0 1 16 0'],
    phone: ['M7 3h10v18H7z', 'M11 18h2'],
    laptop: ['M5 5h14v10H5z', 'M2.5 19h19'],
    globe: ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z', 'M3 12h18', 'M12 3c2.5 2.6 3.7 5.6 3.7 9s-1.2 6.4-3.7 9c-2.5-2.6-3.7-5.6-3.7-9S9.5 5.6 12 3z'],
    edit: ['M4 20h4L19 9l-4-4L4 16z', 'M13.5 6.5l4 4'],
    trash: ['M4 7h16', 'M9 7V4h6v3', 'M6.5 7l1 13h9l1-13'],
    info: ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z', 'M12 11v5.5', 'M12 7.6v.4'],
    warn: ['M12 3.5l9.5 16.5h-19z', 'M12 10v4.5', 'M12 17.2v.4'],
    snooze: ['M4 5h6l-6 7h6', 'M13 11h7l-7 9h7'],
    sparkle: ['M12 3c.6 4.2 2.3 6.1 6.5 6.8-4.2.8-5.9 2.7-6.5 7.2-.6-4.5-2.3-6.4-6.5-7.2C9.7 9.1 11.4 7.2 12 3z', 'M19 15.5c.2 1.6.9 2.3 2.5 2.5-1.6.3-2.3 1-2.5 2.5-.3-1.5-1-2.2-2.5-2.5 1.5-.2 2.2-.9 2.5-2.5z'],
    copy: ['M8 8h12v12H8z', 'M16 8V4H4v12h4'],
    moon: ['M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z'],
    clock: ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z', 'M12 7v5l3.5 2'],
    key: ['M14.5 9.5a4.5 4.5 0 1 1-1.3-3.2', 'M13.2 6.3L21 6.5V10h-3v3h-3l-1.7-2'],
    wifioff: ['M3 3l18 18', 'M8.5 16.5a5 5 0 0 1 7 0', 'M5 12.5a10 10 0 0 1 4.3-2.4', 'M14.8 10.1A10 10 0 0 1 19 12.5', 'M12 20v.3'],
    send: ['M4 12l16-8-6 16-2.5-6.5z', 'M11.5 13.5L20 4'],
    door: ['M5 3h10v18H5z', 'M15 12h6', 'M18 9l3 3-3 3'],
  };
  const SVGNS = 'http://www.w3.org/2000/svg';

  function icon(name, size) {
    const s = document.createElementNS(SVGNS, 'svg');
    s.setAttribute('viewBox', '0 0 24 24');
    s.setAttribute('width', String(size || 24));
    s.setAttribute('height', String(size || 24));
    s.setAttribute('aria-hidden', 'true');
    s.setAttribute('focusable', 'false');
    s.classList.add('ic', 'ic-' + name);
    for (const d of P[name] || []) {
      const p = document.createElementNS(SVGNS, 'path');
      p.setAttribute('d', d);
      s.appendChild(p);
    }
    return s;
  }

  /* 자체 마크: 수평선 위로 겹쳐 뜨는 두 해(기존 시안의 '겹친 두 해' 계승) */
  function mark(size) {
    const s = document.createElementNS(SVGNS, 'svg');
    s.setAttribute('viewBox', '0 0 48 48');
    s.setAttribute('width', String(size || 40));
    s.setAttribute('height', String(size || 40));
    s.setAttribute('aria-hidden', 'true');
    s.classList.add('mark');
    const parts = [
      ['rect', { x: 2, y: 2, width: 44, height: 44, rx: 14, class: 'mk-bg' }],
      ['path', { d: 'M9 32a9 9 0 0 1 18 0z', class: 'mk-sun1' }],
      ['path', { d: 'M20 32a9.5 9.5 0 0 1 19 0z', class: 'mk-sun2' }],
      ['path', { d: 'M8 34.5h32', class: 'mk-line' }],
    ];
    for (const [tag, attrs] of parts) {
      const e = document.createElementNS(SVGNS, tag);
      for (const [k, v] of Object.entries(attrs)) e.setAttribute(k, String(v));
      s.appendChild(e);
    }
    return s;
  }

  function clear(el) { while (el.firstChild) el.removeChild(el.firstChild); return el; }

  window.LA = window.LA || {};
  Object.assign(window.LA, { h, append, icon, mark, clear });
})();
