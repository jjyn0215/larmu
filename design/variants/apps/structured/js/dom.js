/* dom.js — DOM 빌더·아이콘·기본 컨트롤.
   사용자 입력·상태 문자열은 항상 텍스트 노드(textContent)로만 넣는다(innerHTML 미사용 → XSS 없음).
   아이콘은 이 파일의 고정 path 상수를 createElementNS로 그린다(자체 라인 아이콘). */
(function () {
  'use strict';
  const SVG = 'http://www.w3.org/2000/svg';
  const LA = (window.LA = window.LA || {});

  function h(tag, props, ...children) {
    const el = document.createElement(tag);
    if (props) {
      for (const k of Object.keys(props)) {
        const v = props[k];
        if (v == null || v === false) continue;
        if (k === 'class') el.className = v;
        else if (k === 'text') el.textContent = v;
        else if (k === 'style' && typeof v === 'object') {
          for (const s of Object.keys(v)) { if (s.startsWith('--')) el.style.setProperty(s, v[s]); else el.style[s] = v[s]; }
        } else if (k === 'dataset') Object.assign(el.dataset, v);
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
  const $ = (s, r) => (r || document).querySelector(s);
  const $$ = (s, r) => Array.from((r || document).querySelectorAll(s));

  const C = (x, y, r) => `M${x - r} ${y}a${r} ${r} 0 1 0 ${2 * r} 0a${r} ${r} 0 1 0 ${-2 * r} 0`;
  const PATHS = {
    plus: 'M12 5v14M5 12h14',
    close: 'M6 6l12 12M18 6L6 18',
    back: 'M19 12H5M11 6l-6 6 6 6',
    chevR: 'M9 6l6 6-6 6',
    chevL: 'M15 6l-6 6 6 6',
    chevD: 'M6 9l6 6 6-6',
    check: 'M5 12.5l4.5 4.5L19 7',
    sun: C(12, 12, 4) + 'M12 2.5v2M12 19.5v2M4.6 4.6l1.4 1.4M18 18l1.4 1.4M2.5 12h2M19.5 12h2M4.6 19.4L6 18M18 6l1.4-1.4',
    sunrise: 'M3 18h18M6.5 18a5.5 5.5 0 0 1 11 0M12 4v4M5.6 8.6l1.8 1.8M18.4 8.6l-1.8 1.8M8 21.5h8',
    moon: 'M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z',
    user: C(12, 8, 4) + 'M4.5 21a7.5 7.5 0 0 1 15 0',
    users: C(9, 7.5, 3.5) + 'M2.5 20a6.5 6.5 0 0 1 13 0M15.5 4.3a3.5 3.5 0 0 1 0 6.4M18 14a6.5 6.5 0 0 1 3.5 6',
    bell: 'M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15zM10 20.5a2 2 0 0 0 4 0',
    bellOff: 'M3 3l18 18M8.6 5.4A6 6 0 0 1 18 11v3.5M6 11v5l-1.5 2H16M10 20.5a2 2 0 0 0 4 0',
    timeline: C(6, 6, 2) + C(6, 18, 2) + 'M6 8v8M11 6h9M11 12h6M11 18h9',
    history: 'M3.5 12a8.5 8.5 0 1 0 2.8-6.3L3.5 8.3M3.5 3.5v4.8h4.8M12 7.5V12l3 2',
    shield: 'M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6zM8.5 12l2.5 2.5 4.5-5',
    alert: 'M12 3.5l9.5 16.5h-19zM12 10v4.5M12 17.2v.01',
    info: C(12, 12, 9) + 'M12 11v5M12 8h.01',
    zzz: 'M4 6h6l-6 7h6M14 11h5l-5 6h5',
    clock: C(12, 12, 8.5) + 'M12 7.5V12l3 2',
    globe: C(12, 12, 9) + 'M3 12h18M12 3c2.5 2.5 3.5 5.5 3.5 9s-1 6.5-3.5 9c-2.5-2.5-3.5-5.5-3.5-9s1-6.5 3.5-9z',
    lock: 'M6 11h12v10H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3',
    wifiOff: 'M3 3l18 18M8.5 16.5a5 5 0 0 1 7 0M5 13a10 10 0 0 1 5-2.7M14 10.3a10 10 0 0 1 5 2.7M2 9.5a15 15 0 0 1 4.5-2.9M11 6a15 15 0 0 1 11 3.5M12 20h.01',
    sync: 'M20 11a8 8 0 0 0-14-4.5L4 9M4 4v5h5M4 13a8 8 0 0 0 14 4.5l2-2.5M20 20v-5h-5',
    link: 'M10 14a5 5 0 0 0 7 0l3-3a5 5 0 0 0-7-7l-1 1M14 10a5 5 0 0 0-7 0l-3 3a5 5 0 0 0 7 7l1-1',
    copy: 'M8 8h11v13H8zM5 16V3h11',
    share: 'M12 15V3.5M7.5 8L12 3.5 16.5 8M5 13v6a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-6',
    dots: 'M5 12h.01M12 12h.01M19 12h.01',
    play: 'M8 5v14l11-7z',
    pencil: 'M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4',
    trash: 'M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13',
    logout: 'M15 4h4v16h-4M10 8l-4 4 4 4M6 12h10',
    download: 'M12 3v12M7 10l5 5 5-5M5 21h14',
    phone: 'M7.5 2.5h9a1 1 0 0 1 1 1v17a1 1 0 0 1-1 1h-9a1 1 0 0 1-1-1v-17a1 1 0 0 1 1-1zM11 18h2',
    laptop: 'M5 5h14v10H5zM2.5 19h19',
    volume: 'M4 9h4l5-4v14l-5-4H4zM16.5 8.5a5 5 0 0 1 0 7',
    vibrate: 'M8 4h8v16H8zM4 8v8M20 8v8',
    battery: 'M3 8h15v8H3zM21 11v2M6 11v2',
    fullscreen: 'M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5',
    moonOff: 'M3 3l18 18M20 14.5a8 8 0 0 1-2.4 3.1M14.5 20A8 8 0 0 1 5.5 8.3M9.5 4a6.5 6.5 0 0 0 0 1',
    calendar: 'M4 6h16v14H4zM4 10h16M8 3v4M16 3v4',
    signal: C(12, 12, 1.6) + 'M8.6 8.6a4.8 4.8 0 0 0 0 6.8M15.4 8.6a4.8 4.8 0 0 1 0 6.8M5.6 5.6a9 9 0 0 0 0 12.8M18.4 5.6a9 9 0 0 1 0 12.8',
    sparkle: 'M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8zM19 16l.7 1.8 1.8.7-1.8.7L19 21l-.7-1.8-1.8-.7 1.8-.7z',
    mail: 'M3.5 6h17v12h-17zM3.5 6.5l8.5 6.5 8.5-6.5',
    eye: 'M2.5 12c1-2 4.5-6 9.5-6s8.5 4 9.5 6c-1 2-4.5 6-9.5 6s-8.5-4-9.5-6z' + C(12, 12, 3),
    send: 'M4 12l16-8-6 16-3-7z',
    eyeOff: 'M3 3l18 18M10.6 6.1A10 10 0 0 1 12 6c5 0 8.5 4 9.5 6a12.6 12.6 0 0 1-2.6 3.4M6.4 7.6A12.4 12.4 0 0 0 2.5 12c1 2 4.5 6 9.5 6a9.6 9.6 0 0 0 4.2-1M9.9 9.9a3 3 0 0 0 4.2 4.2',
    run: C(14.5, 4.5, 1.8) + 'M8.5 21l3-5.5 3 2.5v3.5M5.5 11.5L9.5 8l4 1.5 2.5 3h3.5M11.5 15.5l-1.8-6',
    book: 'M5 4h11a3 3 0 0 1 3 3v13H8a3 3 0 0 1-3-3zM5 17a3 3 0 0 1 3-3h11',
    cup: 'M5 9h11v5a5 5 0 0 1-5 5h-1a5 5 0 0 1-5-5zM16 10h1.5a2.5 2.5 0 0 1 0 5H16M8 3.5V6M11 3.5V6M14 3.5V6',
    bed: 'M3 19V6M3 15h18v4M21 15v-3a3 3 0 0 0-3-3h-7v6' + C(7, 12, 1.6),
    bag: 'M4 8h16v11H4zM9 8V5.5h6V8M4 13h16',
    drop: 'M12 3.5c3.5 4.5 6 7.5 6 11a6 6 0 0 1-12 0c0-3.5 2.5-6.5 6-11z',
    stretch: C(12, 4.5, 1.8) + 'M4 9l8 1.5L20 9M12 10.5V15l-3.5 6M12 15l3.5 6',
    hand: 'M8 13V5.5a1.5 1.5 0 0 1 3 0V11M11 10V4.5a1.5 1.5 0 0 1 3 0V11M14 10.5V6a1.5 1.5 0 0 1 3 0v8a7 7 0 0 1-7 7h-.5a6 6 0 0 1-4.6-2.2L2.5 15.5a1.6 1.6 0 0 1 2.3-2.2L8 15.5',
    settings: C(12, 12, 3) + 'M12 2.5v3M12 18.5v3M2.5 12h3M18.5 12h3M5.3 5.3l2.1 2.1M16.6 16.6l2.1 2.1M5.3 18.7l2.1-2.1M16.6 7.4l2.1-2.1',
  };
  /* 알람 아이콘(장식 선택 — ‘제안’) */
  const ALARM_ICONS = ['sun', 'run', 'book', 'cup', 'bag', 'bed', 'drop', 'stretch', 'moon', 'bell'];

  function icon(name, size = 24, cls = '') {
    const svg = document.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('width', size);
    svg.setAttribute('height', size);
    svg.setAttribute('aria-hidden', 'true');
    svg.setAttribute('focusable', 'false');
    svg.setAttribute('class', 'ic ' + cls);
    const p = document.createElementNS(SVG, 'path');
    p.setAttribute('d', PATHS[name] || PATHS.bell);
    if (name === 'play') p.setAttribute('fill', 'currentColor');
    svg.appendChild(p);
    return svg;
  }

  /** 자체 로고: 세로 리본(타임라인) 위 두 알약 — Let’s alarm “하루 리본” 마크 */
  function logo(size = 28) {
    const svg = document.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 32 32');
    svg.setAttribute('width', size); svg.setAttribute('height', size);
    svg.setAttribute('aria-hidden', 'true'); svg.setAttribute('class', 'logo-mark');
    const mk = (tag, at) => { const e = document.createElementNS(SVG, tag); for (const k in at) e.setAttribute(k, at[k]); svg.appendChild(e); return e; };
    mk('rect', { width: 32, height: 32, rx: 10, class: 'lg-bg' });
    mk('path', { d: 'M16 4v24', class: 'lg-spine' });
    mk('rect', { x: 10, y: 6, width: 12, height: 9, rx: 4.5, class: 'lg-a' });
    mk('rect', { x: 10, y: 17, width: 12, height: 9, rx: 4.5, class: 'lg-b' });
    return svg;
  }

  /** 링 토글(알약 체크 자리 대체): role=switch, 52×56 터치. 개인=켜기, 그룹=내 참여 */
  function ringToggle({ checked, label, group, onChange, id, disabled }) {
    const cap = (on) => (group ? (on ? '참여' : '안 함') : (on ? '켜짐' : '꺼짐'));
    const b = h('button', {
      type: 'button', role: 'switch', class: 'rt' + (group ? ' rt-group' : ''), id,
      'aria-checked': checked ? 'true' : 'false', 'aria-label': label, disabled: !!disabled,
    }, h('span', { class: 'rt-dot' }, h('span', { class: 'rt-ink', 'aria-hidden': 'true' }), icon('bell', 18, 'rt-on'), icon('bellOff', 18, 'rt-off')),
    h('span', { class: 'rt-cap', 'aria-hidden': 'true' }, cap(checked)));
    b.addEventListener('click', (e) => {
      e.stopPropagation();
      const next = b.getAttribute('aria-checked') !== 'true';
      b.setAttribute('aria-checked', String(next));
      b.lastChild.textContent = cap(next);
      if (onChange && onChange(next, b) === false) { b.setAttribute('aria-checked', String(!next)); b.lastChild.textContent = cap(!next); }
    });
    return b;
  }

  /** 일반 스위치(설정 행): role=switch, 48dp 터치 */
  function sw({ checked, label, onChange, id, disabled, describedBy }) {
    const b = h('button', {
      type: 'button', role: 'switch', class: 'sw', id, 'aria-checked': checked ? 'true' : 'false',
      'aria-label': label, disabled: !!disabled, 'aria-describedby': describedBy,
    }, h('span', { class: 'sw-track' }, h('span', { class: 'sw-thumb' })));
    b.addEventListener('click', (e) => {
      e.stopPropagation();
      const next = b.getAttribute('aria-checked') !== 'true';
      b.setAttribute('aria-checked', String(next));
      if (onChange && onChange(next, b) === false) b.setAttribute('aria-checked', String(!next));
    });
    return b;
  }

  /** 세그먼트(라디오 그룹, 방향키 이동) */
  function seg({ label, value, options, onChange, id, cls }) {
    const g = h('div', { class: 'seg ' + (cls || ''), role: 'radiogroup', 'aria-label': label, id });
    options.forEach((o, i) => {
      const on = o.v === value;
      const b = h('button', {
        type: 'button', role: 'radio', class: 'seg-opt', 'aria-checked': on ? 'true' : 'false',
        tabindex: on ? '0' : '-1', disabled: !!o.disabled, id: id ? id + '-' + o.v : null,
      }, o.icon ? icon(o.icon, 18) : null, h('span', null, o.label), o.sub ? h('small', null, o.sub) : null);
      b.addEventListener('click', () => { if (!o.disabled && o.v !== value) onChange(o.v); });
      b.addEventListener('keydown', (e) => {
        const d = e.key === 'ArrowRight' || e.key === 'ArrowDown' ? 1 : e.key === 'ArrowLeft' || e.key === 'ArrowUp' ? -1 : 0;
        if (!d) return;
        e.preventDefault();
        let j = i;
        for (let n = 0; n < options.length; n++) { j = (j + d + options.length) % options.length; if (!options[j].disabled) break; }
        onChange(options[j].v);
        setTimeout(() => { const t = id && document.getElementById(id + '-' + options[j].v); if (t) t.focus(); }, 0);
      });
      g.appendChild(b);
    });
    return g;
  }

  const AV = ['#FFD9C7', '#D9D2FF', '#C9EEE6', '#FFE7B0', '#F8D0E0', '#D3E6FA'];
  function avatar(m, size = 36, cls = '') {
    return h('span', {
      class: 'av ' + cls, 'aria-hidden': 'true',
      style: { width: size + 'px', height: size + 'px', background: AV[(m.c || 0) % AV.length], fontSize: Math.round(size * 0.42) + 'px' },
    }, (m.name || '?').slice(0, 1));
  }

  function chip(text, tone, ic) { return h('span', { class: 'chip' + (tone ? ' chip-' + tone : '') }, ic ? icon(ic, 14) : null, text); }

  Object.assign(LA, { h, append, $, $$, icon, logo, ringToggle, sw, seg, avatar, chip, ALARM_ICONS });
})();
