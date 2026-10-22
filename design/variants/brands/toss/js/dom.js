/* DOM 헬퍼 · 아이콘 · 공통 컨트롤.
   문자열은 항상 텍스트 노드(textContent)로만 넣는다. innerHTML 미사용(XSS 방지). */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const SVGNS = 'http://www.w3.org/2000/svg';

  function append(el, kids) {
    for (const c of kids) {
      if (c == null || c === false || c === true) continue;
      if (Array.isArray(c)) append(el, c);
      else if (c instanceof Node) el.appendChild(c);
      else el.appendChild(document.createTextNode(String(c)));
    }
  }

  /** h('button.cta.press', {onclick}, '저장') */
  function h(sel, props, ...kids) {
    const parts = sel.split('.');
    const el = document.createElement(parts[0] || 'div');
    if (parts.length > 1) el.className = parts.slice(1).join(' ');
    if (props) {
      for (const [k, v] of Object.entries(props)) {
        if (v == null || v === false) continue;
        if (k === 'class') el.className = (el.className ? el.className + ' ' : '') + v;
        else if (k === 'style' && typeof v === 'object') {
          for (const [sk, sv] of Object.entries(v)) {
            if (sk.startsWith('--')) el.style.setProperty(sk, sv); else el.style[sk] = sv;
          }
        } else if (k === 'dataset') Object.assign(el.dataset, v);
        else if (k === 'text') el.textContent = v;
        else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2), v);
        else if (k === 'value') el.value = v;
        else if (v === true) el.setAttribute(k, '');
        else el.setAttribute(k, String(v));
      }
    }
    append(el, kids);
    return el;
  }

  /* 직접 그린 24×24 선 아이콘(경로만) */
  const P = {
    back: ['M15 5l-7 7 7 7'],
    chev: ['M10 6l6 6-6 6'],
    close: ['M6 6l12 12', 'M18 6L6 18'],
    plus: ['M12 5v14', 'M5 12h14'],
    check: ['M5.5 12.5l4.2 4.2L18.5 8'],
    sun: ['M3.5 18h17', 'M7.5 18a4.5 4.5 0 0 1 9 0', 'M12 6v3', 'M5.6 10.4l1.8 1.5', 'M18.4 10.4l-1.8 1.5'],
    people: ['M9 11a3.2 3.2 0 1 0 0-6.4A3.2 3.2 0 0 0 9 11z', 'M3 19.5c.7-3.3 3-5 6-5s5.3 1.7 6 5', 'M16 10.8a2.7 2.7 0 0 0 0-5.4', 'M17.2 14.2c2 .4 3.4 1.9 3.8 4.6'],
    receipt: ['M6 3.5h12v17l-2.4-1.5-2.4 1.5-1.2-.8-1.2.8-2.4-1.5L6 20.5z', 'M9 8.5h6', 'M9 12h6', 'M9 15.5h3.5'],
    user: ['M12 11.5a3.8 3.8 0 1 0 0-7.6 3.8 3.8 0 0 0 0 7.6z', 'M4.8 20c.9-3.8 3.6-5.7 7.2-5.7s6.3 1.9 7.2 5.7'],
    shield: ['M12 3.3l7 2.8v5.6c0 4.4-3 7.8-7 9.1-4-1.3-7-4.7-7-9.1V6.1z', 'M9 12l2.1 2.1L15.2 10'],
    shieldWarn: ['M12 3.3l7 2.8v5.6c0 4.4-3 7.8-7 9.1-4-1.3-7-4.7-7-9.1V6.1z', 'M12 8.3v4.2', 'M12 15.4v.2'],
    alarm: ['M12 20.3a7 7 0 1 0 0-14 7 7 0 0 0 0 14z', 'M12 9.8v3.6l2.3 1.4', 'M5.3 4.2L3 6.3', 'M18.7 4.2L21 6.3'],
    bell: ['M6.5 16.5V11a5.5 5.5 0 0 1 11 0v5.5l1.5 1.8H5z', 'M10 20.5h4'],
    zzz: ['M5 7h5l-5 6h5', 'M13 11.5h4l-4 5h4', 'M17.5 4.5h3l-3 3.5h3'],
    off: ['M12 20.3a7 7 0 1 0 0-14 7 7 0 0 0 0 14z', 'M8.5 9.8l7 7'],
    applied: ['M5 4.5v6A3.5 3.5 0 0 0 8.5 14H19', 'M15 10l4 4-4 4'],
    question: ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z', 'M9.6 9.6a2.5 2.5 0 1 1 3.4 2.3c-.6.3-1 .8-1 1.5v.5', 'M12 16.8v.2'],
    info: ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z', 'M12 11v5', 'M12 7.8v.2'],
    lock: ['M7 10.8h10a1.8 1.8 0 0 1 1.8 1.8v6a1.8 1.8 0 0 1-1.8 1.8H7a1.8 1.8 0 0 1-1.8-1.8v-6A1.8 1.8 0 0 1 7 10.8z', 'M8.5 10.8V8a3.5 3.5 0 0 1 7 0v2.8'],
    link: ['M10 14a4 4 0 0 0 5.7 0l3.1-3.1a4 4 0 0 0-5.7-5.7l-1.2 1.2', 'M14 10a4 4 0 0 0-5.7 0l-3.1 3.1a4 4 0 0 0 5.7 5.7l1.2-1.2'],
    refresh: ['M19.5 12a7.5 7.5 0 1 1-2.2-5.3', 'M19.5 4.5v4h-4'],
    phone: ['M8.6 3h6.8A1.6 1.6 0 0 1 17 4.6v14.8a1.6 1.6 0 0 1-1.6 1.6H8.6A1.6 1.6 0 0 1 7 19.4V4.6A1.6 1.6 0 0 1 8.6 3z', 'M11 18h2'],
    monitor: ['M4.6 4.5h14.8A1.6 1.6 0 0 1 21 6.1v8.8a1.6 1.6 0 0 1-1.6 1.6H4.6A1.6 1.6 0 0 1 3 14.9V6.1a1.6 1.6 0 0 1 1.6-1.6z', 'M8.5 20h7', 'M12 16.5V20'],
    speaker: ['M4 9.6h3.3L12 6v12l-4.7-3.6H4z', 'M15.4 9.2a4 4 0 0 1 0 5.6', 'M17.9 6.7a7.5 7.5 0 0 1 0 10.6'],
    battery: ['M4.6 8h12.8A1.6 1.6 0 0 1 19 9.6v4.8a1.6 1.6 0 0 1-1.6 1.6H4.6A1.6 1.6 0 0 1 3 14.4V9.6A1.6 1.6 0 0 1 4.6 8z', 'M21 10.8v2.4', 'M6 11h5v2H6z'],
    full: ['M4 9V5.5A1.5 1.5 0 0 1 5.5 4H9', 'M15 4h3.5A1.5 1.5 0 0 1 20 5.5V9', 'M20 15v3.5a1.5 1.5 0 0 1-1.5 1.5H15', 'M9 20H5.5A1.5 1.5 0 0 1 4 18.5V15'],
    wifiOff: ['M3.5 3.5l17 17', 'M2.5 9a14 14 0 0 1 4.3-2.7', 'M10.5 5.6A14 14 0 0 1 21.5 9', 'M5.6 12.4a9.5 9.5 0 0 1 3.3-2', 'M14.8 10.3a9.5 9.5 0 0 1 3.6 2.1', 'M12 19h.01', 'M9 15.6a4.4 4.4 0 0 1 6 0'],
    eyeOff: ['M3.5 3.5l17 17', 'M10.2 5.7A9.9 9.9 0 0 1 12 5.5c4.6 0 7.8 3.6 9 6.5-.5 1.2-1.3 2.5-2.4 3.6', 'M6.4 7.4C4.7 8.6 3.6 10.3 3 12c1.2 2.9 4.4 6.5 9 6.5 1.6 0 3-.4 4.2-1.1', 'M9.9 9.9a3 3 0 0 0 4.2 4.2'],
    globe: ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z', 'M3 12h18', 'M12 3c2.4 2.5 3.5 5.5 3.5 9s-1.1 6.5-3.5 9c-2.4-2.5-3.5-5.5-3.5-9s1.1-6.5 3.5-9z'],
    moon: ['M19.5 14.8A7.8 7.8 0 1 1 9.2 4.5a6.2 6.2 0 0 0 10.3 10.3z'],
    edit: ['M15.2 5.2l3.6 3.6', 'M4.5 19.5l1-4.4L15.6 5a1.6 1.6 0 0 1 2.3 0l1.1 1.1a1.6 1.6 0 0 1 0 2.3L8.9 18.5z'],
    download: ['M12 4v11', 'M7.5 10.5L12 15l4.5-4.5', 'M5 20h14'],
    calendar: ['M5.5 5h13a2 2 0 0 1 2 2v11.5a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z', 'M3.5 10h17', 'M8 3v4', 'M16 3v4'],
    del: ['M20 12H6', 'M11.5 6.5L6 12l5.5 5.5'],
    send: ['M4 12l16-8-6 16-2.5-6.5z', 'M11.5 13.5L20 4']
  };

  function icon(name, size = 24, cls = '') {
    const svg = document.createElementNS(SVGNS, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('width', size);
    svg.setAttribute('height', size);
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    svg.setAttribute('aria-hidden', 'true');
    svg.setAttribute('focusable', 'false');
    svg.setAttribute('class', 'ic ' + cls);
    for (const d of (P[name] || P.info)) {
      const p = document.createElementNS(SVGNS, 'path');
      p.setAttribute('d', d);
      svg.appendChild(p);
    }
    return svg;
  }

  /** 자체 로고 마크: 겹친 두 해(기존 시안 마크를 이 팔레트로) */
  function mark() {
    const svg = document.createElementNS(SVGNS, 'svg');
    svg.setAttribute('viewBox', '0 0 32 32');
    svg.setAttribute('class', 'mark');
    svg.setAttribute('aria-hidden', 'true');
    const r = document.createElementNS(SVGNS, 'rect');
    r.setAttribute('width', '32'); r.setAttribute('height', '32'); r.setAttribute('rx', '10');
    r.setAttribute('fill', 'var(--primary)');
    svg.appendChild(r);
    [['M6.5 21.5a6 6 0 0 1 12 0', 'var(--on-primary)'], ['M13.5 21.5a6 6 0 0 1 12 0', '#FFC56B']].forEach(([d, c]) => {
      const p = document.createElementNS(SVGNS, 'path');
      p.setAttribute('d', d); p.setAttribute('fill', 'none'); p.setAttribute('stroke', c); p.setAttribute('stroke-width', '2.6');
      p.setAttribute('stroke-linecap', 'round');
      svg.appendChild(p);
    });
    return svg;
  }

  /** 결과 화면 체크 마크(원 + 경로) — motion.check()가 그려 준다 */
  function resultMark(kind = 'ok') {
    const svg = document.createElementNS(SVGNS, 'svg');
    svg.setAttribute('viewBox', '0 0 72 72');
    svg.setAttribute('class', 'result-mark' + (kind === 'info' ? ' info' : ''));
    svg.setAttribute('aria-hidden', 'true');
    const c = document.createElementNS(SVGNS, 'circle');
    c.setAttribute('cx', '36'); c.setAttribute('cy', '36'); c.setAttribute('r', '36');
    svg.appendChild(c);
    const p = document.createElementNS(SVGNS, 'path');
    p.setAttribute('d', kind === 'info' ? 'M36 24v18M36 50v.5' : 'M22 37.5l9.5 9.5L50.5 27');
    p.setAttribute('fill', 'none'); p.setAttribute('stroke-width', '6');
    p.setAttribute('stroke-linecap', 'round'); p.setAttribute('stroke-linejoin', 'round');
    svg.appendChild(p);
    return svg;
  }

  /** 스위치(role=switch). onChange(next) 가 false를 돌려주면 상태를 되돌린다 */
  function toggle(on, opts = {}) {
    const btn = h('button.switch', {
      type: 'button', role: 'switch', 'aria-checked': String(!!on), 'aria-label': opts.label,
      disabled: opts.disabled, 'data-fk': opts.fk
    }, h('span.switch-track', { 'aria-hidden': 'true' }, h('span.switch-knob')));
    btn.addEventListener('click', (e) => {
      e.stopPropagation();
      const next = btn.getAttribute('aria-checked') !== 'true';
      if (opts.onChange && opts.onChange(next) === false) return;
      btn.setAttribute('aria-checked', String(next));
    });
    return btn;
  }

  function checkMark() { return h('span.check', { 'aria-hidden': 'true' }, icon('check', 18)); }

  /** 48px 터치 영역 + 작은 회색 알약 모양 버튼 */
  function pill(label, onclick, opts = {}) {
    return h('button.pill-btn.press' + (opts.tint ? '.tint' : ''), { type: 'button', onclick, 'aria-label': opts.aria, 'data-fk': opts.fk }, h('span', null, label));
  }
  function chip(label, onclick, opts = {}) {
    return h('button.chip.press', Object.assign({ type: 'button', onclick }, opts.attrs || {}), h('span', null, opts.icon ? icon(opts.icon, 16) : null, label));
  }

  LA.h = h;
  LA.icon = icon;
  LA.mark = mark;
  LA.resultMark = resultMark;
  LA.toggle = toggle;
  LA.checkMark = checkMark;
  LA.pill = pill;
  LA.chip = chip;
})(window.LA);
