/* DOM 헬퍼. 사용자 입력·상태 문자열은 항상 텍스트 노드(textContent)로만 넣는다(innerHTML 미사용).
   아이콘은 이 파일의 고정 path 상수로 createElementNS 해서 만든다. */
(function () {
  'use strict';
  const SVG = 'http://www.w3.org/2000/svg';

  function h(tag, props, ...children) {
    const el = document.createElement(tag);
    if (props) {
      for (const [k, v] of Object.entries(props)) {
        if (v == null || v === false) continue;
        if (k === 'class') el.className = v;
        else if (k === 'text') el.textContent = v;
        else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
        else if (k === 'dataset') Object.assign(el.dataset, v);
        else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2).toLowerCase(), v);
        else if (k === 'value') el.value = v;
        else if (v === true) el.setAttribute(k, '');
        else el.setAttribute(k, String(v));
      }
    }
    append(el, children);
    return el;
  }
  function append(el, children) {
    for (const c of children) {
      if (c == null || c === false || c === true) continue;
      if (Array.isArray(c)) append(el, c);
      else if (c instanceof Node) el.appendChild(c);
      else el.appendChild(document.createTextNode(String(c)));
    }
  }

  const PATHS = {
    plus: 'M12 5v14M5 12h14',
    minus: 'M5 12h14',
    close: 'M6 6l12 12M18 6L6 18',
    back: 'M19 12H5M11 6l-6 6 6 6',
    chevR: 'M9 6l6 6-6 6',
    chevD: 'M6 9l6 6 6-6',
    sunrise: 'M3 18h18M6.5 18a5.5 5.5 0 0 1 11 0M12 4v4M5.6 8.6l1.8 1.8M18.4 8.6l-1.8 1.8M8 21.5h8',
    sun: 'M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0zM12 2.5v2M12 19.5v2M4.6 4.6l1.4 1.4M18 18l1.4 1.4M2.5 12h2M19.5 12h2M4.6 19.4L6 18M18 6l1.4-1.4',
    user: 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4.5 21a7.5 7.5 0 0 1 15 0',
    users: 'M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7zM2.5 20a6.5 6.5 0 0 1 13 0M15.5 4.3a3.5 3.5 0 0 1 0 6.4M18 14a6.5 6.5 0 0 1 3.5 6',
    moon: 'M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z',
    bell: 'M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15zM10 20.5a2 2 0 0 0 4 0',
    clock: 'M12 21a8 8 0 1 0 0-16 8 8 0 0 0 0 16zM12 9v4l2.5 2M5 3L2 6M19 3l3 3',
    check: 'M5 12.5l4.5 4.5L19 7',
    zzz: 'M5 6h6l-6 7h6M14 11h5l-5 6h5',
    alert: 'M12 3.5l9.5 16.5h-19zM12 10v4.5M12 17.2v.01',
    share: 'M12 15V3.5M7.5 8L12 3.5 16.5 8M5 13v6a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-6',
    link: 'M10 14a5 5 0 0 0 7 0l3-3a5 5 0 0 0-7-7l-1 1M14 10a5 5 0 0 0-7 0l-3 3a5 5 0 0 0 7 7l1-1',
    shield: 'M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6zM8.5 12l2.5 2.5 4.5-5',
    phone: 'M7.5 2.5h9a1 1 0 0 1 1 1v17a1 1 0 0 1-1 1h-9a1 1 0 0 1-1-1v-17a1 1 0 0 1 1-1zM11 18h2',
    tablet: 'M5 3h14a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM11 18h2',
    globe: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM3 12h18M12 3c2.5 2.5 3.5 5.5 3.5 9s-1 6.5-3.5 9c-2.5-2.5-3.5-5.5-3.5-9s1-6.5 3.5-9z',
    play: 'M8 5v14l11-7z',
    pencil: 'M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4',
    trash: 'M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13',
    search: 'M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4',
    lock: 'M6 11h12v10H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3',
    wifiOff: 'M3 3l18 18M8.5 16.5a5 5 0 0 1 7 0M5 13a10 10 0 0 1 5-2.7M14 10.3a10 10 0 0 1 5 2.7M2 9.5a15 15 0 0 1 4.5-2.9M11 6a15 15 0 0 1 11 3.5M12 20h.01',
    info: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 11v5M12 8h.01',
    history: 'M3.5 12a8.5 8.5 0 1 0 2.8-6.3L3.5 8.3M3.5 3.5v4.8h4.8M12 7.5V12l3 2',
    volume: 'M4 9h4l5-4v14l-5-4H4zM16.5 8.5a5 5 0 0 1 0 7',
    vibrate: 'M8 4h8v16H8zM4 8v8M20 8v8',
    battery: 'M3 8h15v8H3zM21 11v2M6 11v2',
    fullscreen: 'M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5',
    copy: 'M8 8h11v13H8zM5 16V3h11',
    logout: 'M15 4h4v16h-4M10 8l-4 4 4 4M6 12h10',
    download: 'M12 3v12M7 10l5 5 5-5M5 21h14',
    eyeOff: 'M3 3l18 18M10.6 6.1A10 10 0 0 1 12 6c5 0 8.5 4 9.5 6a12.6 12.6 0 0 1-2.6 3.4M6.4 7.6A12.4 12.4 0 0 0 2.5 12c1 2 4.5 6 9.5 6a9.6 9.6 0 0 0 4.2-1M9.9 9.9a3 3 0 0 0 4.2 4.2',
    calendar: 'M4 6h16v14H4zM4 10h16M8 3v4M16 3v4',
    sliders: 'M4 7h9M17 7h3M4 17h3M11 17h9M15 5v4M9 15v4',
    send: 'M4 12l16-8-6 16-3-7z',
    sync: 'M20 11a8 8 0 0 0-14-4.5L4 9M4 4v5h5M4 13a8 8 0 0 0 14 4.5l2-2.5M20 20v-5h-5',
    dots: 'M5 12h.01M12 12h.01M19 12h.01',
    hand: 'M8 13V5.5a1.5 1.5 0 0 1 3 0V11M11 10V4.5a1.5 1.5 0 0 1 3 0V11M14 10.5V6a1.5 1.5 0 0 1 3 0v8a7 7 0 0 1-7 7h-.5a6 6 0 0 1-4.6-2.2L2.5 15.5a1.6 1.6 0 0 1 2.3-2.2L8 15.5',
  };

  function icon(name, size = 24, cls = '') {
    const svg = document.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('width', size);
    svg.setAttribute('height', size);
    svg.setAttribute('aria-hidden', 'true');
    svg.setAttribute('focusable', 'false');
    svg.setAttribute('class', 'ic ' + cls);
    const p = document.createElementNS(SVG, 'path');
    p.setAttribute('d', PATHS[name] || PATHS.info);
    if (name === 'play') p.setAttribute('fill', 'currentColor');
    svg.appendChild(p);
    return svg;
  }

  /** 자체 로고 마크: 겹친 두 해(원 시안의 Let’s alarm 마크). */
  function logo(size = 28) {
    const svg = document.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 32 32');
    svg.setAttribute('width', size);
    svg.setAttribute('height', size);
    svg.setAttribute('aria-hidden', 'true');
    svg.setAttribute('class', 'logo-mark');
    const r = document.createElementNS(SVG, 'rect');
    r.setAttribute('width', '32'); r.setAttribute('height', '32'); r.setAttribute('rx', '10');
    r.setAttribute('class', 'logo-bg');
    const a = document.createElementNS(SVG, 'path');
    a.setAttribute('d', 'M6.5 21.5a6 6 0 0 1 12 0');
    a.setAttribute('class', 'logo-a');
    const b = document.createElementNS(SVG, 'path');
    b.setAttribute('d', 'M13.5 21.5a6 6 0 0 1 12 0');
    b.setAttribute('class', 'logo-b');
    svg.append(r, a, b);
    return svg;
  }

  /** 스위치: role=switch, 48dp 터치. 누르면 즉시 썸이 스프링으로 이동하고 onChange(next). */
  function sw({ checked, label, onChange, disabled, describedBy, key }) {
    const b = h('button', {
      type: 'button', role: 'switch', class: 'switch', 'aria-checked': checked ? 'true' : 'false',
      'aria-label': label, disabled: !!disabled, 'aria-describedby': describedBy, 'data-key': key,
    }, h('span', { class: 'switch-track' }, h('span', { class: 'switch-thumb' })));
    b.addEventListener('click', (e) => {
      e.stopPropagation();
      const next = b.getAttribute('aria-checked') !== 'true';
      b.setAttribute('aria-checked', String(next));   // 썸이 CSS 스프링으로 즉시 이동
      if (onChange && onChange(next, b) === false) b.setAttribute('aria-checked', String(!next));
    });
    return b;
  }

  /** 세그먼트(라디오 그룹). */
  function seg({ label, value, options, onChange, key, small }) {
    const g = h('div', { class: 'seg' + (small ? ' seg-s' : ''), role: 'radiogroup', 'aria-label': label });
    options.forEach((o, i) => {
      const on = o.v === value;
      const b = h('button', {
        type: 'button', role: 'radio', class: 'seg-opt', 'aria-checked': on ? 'true' : 'false',
        tabindex: on ? '0' : '-1', disabled: !!o.disabled, 'data-key': key ? key + ':' + o.v : null,
        'data-flip': on && key ? key + '-thumb' : null, 'data-flip-scale': 'none',
      }, h('span', { class: 'seg-label' }, o.label), o.sub ? h('span', { class: 'seg-sub' }, o.sub) : null);
      b.addEventListener('click', () => { if (!o.disabled && o.v !== value) onChange(o.v); });
      b.addEventListener('keydown', (e) => {
        const dir = e.key === 'ArrowRight' || e.key === 'ArrowDown' ? 1 : e.key === 'ArrowLeft' || e.key === 'ArrowUp' ? -1 : 0;
        if (!dir) return;
        e.preventDefault();
        let j = i;
        for (let n = 0; n < options.length; n++) {
          j = (j + dir + options.length) % options.length;
          if (!options[j].disabled) break;
        }
        onChange(options[j].v);
      });
      g.appendChild(b);
    });
    return g;
  }

  const AV_COLORS = ['#F6D7C3', '#D9E7D3', '#D6E0F2', '#EBD8EE', '#F3E3B5', '#CFE6E6'];
  function avatar(m, size = 40, extra = '') {
    const c = AV_COLORS[(m.color != null ? m.color : 0) % AV_COLORS.length];
    return h('span', {
      class: 'avatar ' + extra, 'aria-hidden': 'true',
      style: { width: size + 'px', height: size + 'px', background: c, fontSize: Math.round(size * 0.42) + 'px' },
    }, (m.name || '?').slice(0, 1));
  }

  function badge(text, tone = '') { return h('span', { class: 'badge ' + (tone ? 'badge-' + tone : '') }, text); }
  function dot(tone, text) { return h('span', { class: 'dotline' }, h('span', { class: 'dot dot-' + tone, 'aria-hidden': 'true' }), text); }

  window.UI = { h, icon, logo, sw, seg, avatar, badge, dot, append };
})();
