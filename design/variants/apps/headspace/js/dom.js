/* DOM 헬퍼. 사용자 입력·상태 문자열은 항상 텍스트 노드(textContent)로만 넣는다(innerHTML 미사용).
   SVG(아이콘·일러스트)도 createElementNS로만 만든다. */
(function () {
  'use strict';
  const NS = 'http://www.w3.org/2000/svg';

  function h(tag, props, ...children) {
    const el = document.createElement(tag);
    setProps(el, props);
    append(el, children);
    return el;
  }
  function setProps(el, props) {
    if (!props) return;
    for (const [k, v] of Object.entries(props)) {
      if (v == null || v === false) continue;
      if (k === 'class') el.setAttribute('class', v);
      else if (k === 'text') el.textContent = v;
      else if (k === 'style' && typeof v === 'object') {
        for (const [sk, sv] of Object.entries(v)) {
          if (sk.startsWith('--')) el.style.setProperty(sk, sv); else el.style[sk] = sv;
        }
      } else if (k === 'dataset') Object.assign(el.dataset, v);
      else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2).toLowerCase(), v);
      else if (k === 'value') el.value = v;
      else if (v === true) el.setAttribute(k, '');
      else el.setAttribute(k, String(v));
    }
  }
  function append(el, children) {
    for (const c of children) {
      if (c == null || c === false || c === true) continue;
      if (Array.isArray(c)) append(el, c);
      else if (c instanceof Node) el.appendChild(c);
      else el.appendChild(document.createTextNode(String(c)));
    }
  }
  /** SVG 요소. */
  function s(tag, props, ...children) {
    const el = document.createElementNS(NS, tag);
    if (props) for (const [k, v] of Object.entries(props)) {
      if (v == null || v === false) continue;
      if (k === 'text') el.textContent = v;
      else el.setAttribute(k, String(v));
    }
    append(el, children);
    return el;
  }

  // 둥근 끝 라인 아이콘(24 격자, 직접 그림).
  const PATHS = {
    plus: 'M12 5v14M5 12h14',
    minus: 'M5 12h14',
    close: 'M6.5 6.5l11 11M17.5 6.5l-11 11',
    back: 'M19 12H5.5M11 6l-6 6 6 6',
    chevR: 'M9.5 6l6 6-6 6',
    chevD: 'M6 9.5l6 6 6-6',
    up: 'M6 15l6-6 6 6',
    down: 'M6 9l6 6 6-6',
    sun: 'M12 16.2a4.2 4.2 0 1 0 0-8.4 4.2 4.2 0 0 0 0 8.4zM12 2.8v1.9M12 19.3v1.9M4.9 4.9l1.3 1.3M17.8 17.8l1.3 1.3M2.8 12h1.9M19.3 12h1.9M4.9 19.1l1.3-1.3M17.8 6.2l1.3-1.3',
    sunrise: 'M3 18.5h18M6.5 18.5a5.5 5.5 0 0 1 11 0M12 4.5v3.2M5.4 9l1.6 1.6M18.6 9 17 10.6M8.5 21.5h7',
    moon: 'M19.5 14.6A7.8 7.8 0 1 1 9.4 4.5a6.2 6.2 0 0 0 10.1 10.1z',
    users: 'M9 11.2a3.4 3.4 0 1 0 0-6.8 3.4 3.4 0 0 0 0 6.8zM2.8 19.8a6.2 6.2 0 0 1 12.4 0M15.6 4.6a3.4 3.4 0 0 1 0 6.3M17.6 13.8a6.2 6.2 0 0 1 3.6 6',
    user: 'M12 11.8a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4.6 20.6a7.4 7.4 0 0 1 14.8 0',
    history: 'M3.8 12a8.2 8.2 0 1 0 2.4-5.8M3.6 4.4v3.9h3.9M12 8v4.4l2.8 1.8',
    bell: 'M6.2 16.4V11a5.8 5.8 0 0 1 11.6 0v5.4l1.6 2H4.6zM10 21a2.2 2.2 0 0 0 4 0',
    check: 'M5.5 12.5l4.2 4.2 8.8-9',
    zz: 'M5 6.5h5.5L5 13h5.5M13.5 11.5h5l-5 6h5',
    info: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 11v5.5M12 7.8v.01',
    alert: 'M12 4l9 15.5H3zM12 10v4.2M12 16.9v.01',
    link: 'M10 14a4.6 4.6 0 0 0 6.5 0l3-3A4.6 4.6 0 0 0 13 4.5l-1 1M14 10a4.6 4.6 0 0 0-6.5 0l-3 3A4.6 4.6 0 0 0 11 19.5l1-1',
    copy: 'M9 9h10.5v10.5H9zM15 9V4.5H4.5V15H9',
    shield: 'M12 3.2l7.6 2.9v5.6c0 4.8-3.3 7.8-7.6 9-4.3-1.2-7.6-4.2-7.6-9V6.1zM8.8 12l2.3 2.3 4.2-4.6',
    phone: 'M8 2.8h8a1.4 1.4 0 0 1 1.4 1.4v15.6a1.4 1.4 0 0 1-1.4 1.4H8a1.4 1.4 0 0 1-1.4-1.4V4.2A1.4 1.4 0 0 1 8 2.8zM11 18.2h2',
    tablet: 'M5.5 3h13a1.5 1.5 0 0 1 1.5 1.5v15a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 19.5v-15A1.5 1.5 0 0 1 5.5 3zM11 18h2',
    globe: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM3.2 12h17.6M12 3.2c2.4 2.4 3.4 5.4 3.4 8.8s-1 6.4-3.4 8.8c-2.4-2.4-3.4-5.4-3.4-8.8s1-6.4 3.4-8.8z',
    play: 'M8.5 5.5v13l10-6.5z',
    pencil: 'M4.5 19.5h3.8L19 8.8 15.2 5 4.5 15.7zM13.4 6.8l3.8 3.8',
    trash: 'M4.5 7h15M9.5 7V4.5h5V7M6.5 7l1 12.5h9l1-12.5',
    lock: 'M6.5 10.5h11v9.5h-11zM8.8 10.5V8a3.2 3.2 0 0 1 6.4 0v2.5',
    sound: 'M4.5 9.5h3.2l4.3-3.6v12.2l-4.3-3.6H4.5zM15.5 9a4.2 4.2 0 0 1 0 6M18 6.6a7.6 7.6 0 0 1 0 10.8',
    vibrate: 'M8.5 4.5h7v15h-7zM4.5 8.5v7M19.5 8.5v7M2 10.5v3M22 10.5v3',
    cloud: 'M7 18.5h10.2a4.3 4.3 0 0 0 .6-8.6 5.8 5.8 0 0 0-11.2 1.6A3.6 3.6 0 0 0 7 18.5z',
    sparkle: 'M12 3.5c.7 4.3 2.2 5.8 6.5 6.5-4.3.7-5.8 2.2-6.5 6.5-.7-4.3-2.2-5.8-6.5-6.5 4.3-.7 5.8-2.2 6.5-6.5z',
    download: 'M12 4v11M7.5 10.5 12 15l4.5-4.5M5 19.5h14',
    logout: 'M14.5 4.5h4v15h-4M10 8l-4 4 4 4M6 12h10',
    breath: 'M12 20a8 8 0 1 0 0-16 8 8 0 0 0 0 16zM12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8z',
    window: 'M5.5 20.5V10a6.5 6.5 0 0 1 13 0v10.5zM12 4v16.5M5.5 13h13',
    wave: 'M3 14c2.2-2.6 4.2-2.6 6 0s3.8 2.6 6 0 3.8-2.6 6 0',
    dots: 'M6 12h.01M12 12h.01M18 12h.01',
  };
  const FILLED = new Set(['play', 'sparkle']);

  function icon(name, size = 24, extra) {
    const svg = s('svg', { width: size, height: size, viewBox: '0 0 24 24', fill: 'none', 'aria-hidden': 'true', focusable: 'false', class: 'ic' + (extra ? ' ' + extra : '') });
    const d = PATHS[name] || PATHS.dots;
    if (FILLED.has(name)) svg.appendChild(s('path', { d, fill: 'currentColor' }));
    else svg.appendChild(s('path', { d, stroke: 'currentColor', 'stroke-width': name === 'dots' ? 3 : 2, 'stroke-linecap': 'round', 'stroke-linejoin': 'round' }));
    return svg;
  }

  window.Dom = { h, s, icon, append };
})();
