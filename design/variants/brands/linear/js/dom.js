/* DOM 헬퍼 — 모든 문자열은 텍스트 노드로만 넣는다(innerHTML 미사용, XSS 방지).
   아이콘은 정적 path 데이터로 직접 그린 1.5px 라인 아이콘이다(Linear 아이콘 미사용). */
'use strict';

const D = (() => {
  const SVGNS = 'http://www.w3.org/2000/svg';

  function h(tag, attrs, ...kids) {
    const el = document.createElement(tag);
    if (attrs) setAttrs(el, attrs);
    append(el, kids);
    return el;
  }
  function setAttrs(el, attrs) {
    for (const k in attrs) {
      const v = attrs[k];
      if (v == null || v === false) continue;
      if (k === 'class') el.className = v;
      else if (k === 'text') el.textContent = v;
      else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
      else if (k === 'dataset') Object.assign(el.dataset, v);
      else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2), v);
      else if (v === true) el.setAttribute(k, '');
      else el.setAttribute(k, String(v));
    }
  }
  function append(el, kids) {
    for (const c of kids.flat(4)) {
      if (c == null || c === false || c === true) continue;
      el.appendChild(c instanceof Node ? c : document.createTextNode(String(c)));
    }
  }
  function svg(tag, attrs, ...kids) {
    const el = document.createElementNS(SVGNS, tag);
    for (const k in attrs || {}) if (attrs[k] != null) el.setAttribute(k, String(attrs[k]));
    for (const c of kids.flat()) if (c) el.appendChild(c);
    return el;
  }

  /* 24px 격자 라인 아이콘 */
  const P = {
    today: ['M12 3v2', 'M12 19v2', 'M4.6 6.6 6 8', 'M18 16l1.4 1.4', 'M3 12h2', 'M19 12h2', 'M6 16l-1.4 1.4', 'M18 8l1.4-1.4', 'C12 12 4'],
    together: ['C9 8.5 3', 'M3.5 19a5.5 5.5 0 0 1 11 0', 'C16.5 9.5 2.5', 'M15.5 14.2a4.5 4.5 0 0 1 5 4.8'],
    history: ['M4 7h16', 'M4 12h10', 'M4 17h7', 'C18 16.5 3.5', 'M18 15v1.6l1 .9'],
    plus: ['M12 5v14', 'M5 12h14'],
    chevR: ['M9.5 6l6 6-6 6'],
    chevL: ['M14.5 6l-6 6 6 6'],
    chevD: ['M6 9.5l6 6 6-6'],
    more: ['C5.5 12 1', 'C12 12 1', 'C18.5 12 1'],
    check: ['M5 12.5l4.5 4.5L19 7.5'],
    x: ['M6 6l12 12', 'M18 6 6 18'],
    shield: ['M12 3.5 5 6.5v5c0 4.3 3 7.6 7 9 4-1.4 7-4.7 7-9v-5z', 'M9 12l2.2 2.2L15.5 10'],
    phone: ['R7 3 10 18 2.5', 'M11 17.5h2'],
    tablet: ['R4.5 4 15 16 2.5', 'M11 16.5h2'],
    globe: ['C12 12 8.5', 'M3.5 12h17', 'M12 3.5c2.6 2.6 2.6 14.4 0 17', 'M12 3.5c-2.6 2.6-2.6 14.4 0 17'],
    lock: ['R5.5 10.5 13 10 2.5', 'M8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5'],
    snooze: ['C12 13 7.5', 'M12 9.5V13l2.5 1.5', 'M4.5 4.5 7 3', 'M19.5 4.5 17 3'],
    stop: ['C12 12 8.5', 'R9 9 6 6 1.2'],
    arrowIn: ['M4 12h11', 'M11 8l4 4-4 4', 'M19 5v14'],
    command: ['M9 6.5A2.5 2.5 0 1 0 6.5 9H9V6.5z', 'M15 6.5A2.5 2.5 0 1 1 17.5 9H15V6.5z', 'M9 17.5A2.5 2.5 0 1 1 6.5 15H9v2.5z', 'M15 17.5a2.5 2.5 0 1 0 2.5-2.5H15v2.5z', 'R9 9 6 6 0'],
    search: ['C11 11 6', 'M15.5 15.5 20 20'],
    sliders: ['M4 7h9', 'M17 7h3', 'C15 7 2', 'M4 17h3', 'M11 17h9', 'C9 17 2'],
    edit: ['M4 20h4L19 9l-4-4L4 16z', 'M13.5 6.5l4 4'],
    trash: ['M4.5 7h15', 'M9.5 7V4.5h5V7', 'M6.5 7l1 13h9l1-13'],
    link: ['M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1', 'M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1'],
    copy: ['R8.5 8.5 11 11 2', 'M15.5 5.5V5a1.5 1.5 0 0 0-1.5-1.5H5A1.5 1.5 0 0 0 3.5 5v9A1.5 1.5 0 0 0 5 15.5h.5'],
    alert: ['M12 4 2.8 19.5h18.4z', 'M12 10v4.5', 'M12 17.2v.3'],
    info: ['C12 12 8.5', 'M12 11v5', 'M12 7.8v.3'],
    wifiOff: ['M3 3l18 18', 'M8.5 16.5a5 5 0 0 1 7 0', 'M5 12.8a10 10 0 0 1 4.2-2.4', 'M19 12.8a10 10 0 0 0-3-2', 'M2 9a15 15 0 0 1 4.5-2.6', 'M22 9a15 15 0 0 0-10-3.8', 'M12 20v.2'],
    sync: ['M19.5 9A8 8 0 0 0 5 7.5', 'M4.5 4v4h4', 'M4.5 15A8 8 0 0 0 19 16.5', 'M19.5 20v-4h-4'],
    keyboard: ['R3 6 18 12 2', 'M7 10h.5', 'M11 10h.5', 'M15 10h.5', 'M7.5 14h9'],
    external: ['M14 4h6v6', 'M20 4l-9 9', 'M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5'],
    sun: ['C12 12 3.5', 'M12 3v1.5', 'M12 19.5V21', 'M3 12h1.5', 'M19.5 12H21', 'M5.6 5.6l1 1', 'M17.4 17.4l1 1', 'M5.6 18.4l1-1', 'M17.4 6.6l1-1'],
    moon: ['M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z'],
    arrowUp: ['M12 19V5', 'M6 11l6-6 6 6'],
    arrowDown: ['M12 5v14', 'M6 13l6 6 6-6'],
    bell: ['M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15z', 'M10 20.5a2 2 0 0 0 4 0'],
    volume: ['M4 9.5h3.5L12 6v12l-4.5-3.5H4z', 'M15.5 9a4 4 0 0 1 0 6', 'M18 6.5a7.5 7.5 0 0 1 0 11'],
    battery: ['R3 7.5 16 9 2', 'M21 10.5v3', 'M6 10.5v3'],
    moonOff: ['M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z', 'M3 3l18 18'],
    screen: ['R4 3.5 16 17 2.5', 'M9 20.5h6'],
    clock: ['C12 12 8.5', 'M12 7.5V12l3 2'],
    user: ['C12 8.5 3.5', 'M5 20a7 7 0 0 1 14 0'],
    play: ['M8 5.5v13l10-6.5z'],
    eye: ['M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z', 'C12 12 3'],
    logout: ['M14 4h4a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4', 'M10 16l-4-4 4-4', 'M6 12h10'],
    download: ['M12 4v11', 'M7 10.5l5 5 5-5', 'M5 19.5h14'],
    users: ['C9 8.5 3', 'M3.5 19a5.5 5.5 0 0 1 11 0', 'M15.5 5.6a3 3 0 0 1 0 5.8', 'M17.5 14a5.5 5.5 0 0 1 3 5'],
    calendar: ['R4 5.5 16 14.5 2', 'M4 10h16', 'M8.5 3.5v4', 'M15.5 3.5v4']
  };

  function icon(name, size) {
    const s = svg('svg', { viewBox: '0 0 24 24', width: size || 20, height: size || 20, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.6, 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true', class: 'ic' });
    for (const p of P[name] || []) {
      if (p[0] === 'C') { const [cx, cy, r] = p.slice(1).trim().split(/\s+/).map(Number); s.appendChild(svg('circle', { cx, cy, r, fill: r <= 1 ? 'currentColor' : 'none' })); }
      else if (p[0] === 'R') { const [x, y, w, hh, rx] = p.slice(1).trim().split(/\s+/).map(Number); s.appendChild(svg('rect', { x, y, width: w, height: hh, rx })); }
      else s.appendChild(svg('path', { d: p }));
    }
    return s;
  }

  /* 상태 아이콘 — Linear식 원형 진행 아이콘을 "기기 적용 상태"로 재해석.
     queued 0%(점선) · saved 25% · sent 50% · applied 100%(체크) · failed(!) · off(빈 원)
     준비 상태/응답에도 같은 문법: ok·limited·problem·ask / dismiss·snooze·applied·ringing·private·none */
  const ST = {
    queued: { p: 0, dash: true, tone: 'mute', label: '저장 대기' },
    saved: { p: .25, tone: 'amber', label: '서버 저장' },
    sent: { p: .5, tone: 'amber', label: '전달됨' },
    applied: { p: 1, tone: 'ok', label: '적용됨' },
    failed: { fail: true, tone: 'red', label: '실패' },
    off: { p: 0, tone: 'off', label: '꺼짐' },
    local: { p: 1, tone: 'ok', label: '이 기기에 예약' },
    ok: { p: 1, tone: 'ok', label: '정상' },
    limited: { p: .5, tone: 'amber', label: '제한' },
    problem: { fail: true, tone: 'red', label: '확인 필요' },
    ask: { p: 0, dash: true, tone: 'mute', label: '아직 확인 안 함' }
  };
  const C = 2 * Math.PI * 3.6;
  function status(st, opts) {
    const o = opts || {};
    const d = ST[st] || ST.queued;
    const size = o.size || 18;
    const s = svg('svg', { viewBox: '0 0 18 18', width: size, height: size, class: 'st st-' + d.tone + (d.dash ? ' st-dash' : ''), 'data-st': st, role: o.label === false ? null : 'img', 'aria-label': o.label === false ? null : (o.label || d.label), 'aria-hidden': o.label === false ? 'true' : null });
    s.appendChild(svg('circle', { class: 'st-ring', cx: 9, cy: 9, r: 7.2, fill: 'none', 'stroke-width': 1.6, 'stroke-dasharray': d.dash ? '2.2 2.4' : null }));
    if (d.fail) {
      s.appendChild(svg('path', { class: 'st-mark', d: 'M9 5.2v4.6', 'stroke-width': 1.8, 'stroke-linecap': 'round' }));
      s.appendChild(svg('circle', { class: 'st-dot', cx: 9, cy: 12.4, r: 1.05 }));
    } else {
      s.appendChild(svg('circle', { class: 'st-pie', cx: 9, cy: 9, r: 3.6, fill: 'none', 'stroke-width': 7.2, 'stroke-dasharray': C.toFixed(2) + ' ' + C.toFixed(2), 'stroke-dashoffset': (C * (1 - (d.p >= 1 ? 1 : d.p))).toFixed(2), transform: 'rotate(-90 9 9)' }));
      if (d.p >= 1) s.appendChild(svg('path', { class: 'st-check', d: 'M5.6 9.3l2.2 2.2 4.4-4.6', fill: 'none', 'stroke-width': 1.8, 'stroke-linecap': 'round', 'stroke-linejoin': 'round', pathLength: 10, 'stroke-dasharray': 10, 'stroke-dashoffset': 0 }));
    }
    if (o.key) s.dataset.key = o.key;
    return s;
  }
  status.meta = ST;
  status.C = C;

  /* 그룹 회차 응답 아이콘 */
  function resp(kind) {
    const map = {
      dismiss: ['check', 'ok', '해제함'], snooze: ['snooze', 'amber', '스누즈'], applied: ['arrowIn', 'cyan', '그룹 명령 적용'],
      ringing: ['bell', 'amber', '울리는 중'], private: ['lock', 'mute', '비공개'], none: ['clock', 'mute', '아직 기록 없음'], timeout: ['clock', 'mute', '자동 종료']
    };
    const m = map[kind] || map.none;
    const el = h('span', { class: 'resp resp-' + m[1] + (kind === 'ringing' ? ' is-ringing' : ''), role: 'img', 'aria-label': m[2] }, icon(m[0], 14));
    return el;
  }

  function kbd(...keys) {
    return h('span', { class: 'kbds', 'aria-hidden': 'true' }, keys.map((k) => h('kbd', { class: 'kbd', text: k })));
  }

  function sw(on, label, onChange, opts) {
    const o = opts || {};
    return h('button', {
      class: 'sw' + (on ? ' on' : ''), type: 'button', role: 'switch', 'aria-checked': on ? 'true' : 'false', 'aria-label': label,
      disabled: o.disabled, 'data-k': o.k, onclick: (e) => { e.stopPropagation(); onChange(!on, e.currentTarget); }
    }, h('span', { class: 'sw-track' }, h('span', { class: 'sw-knob' })));
  }

  /* 세그먼트(라디오 그룹) */
  function seg(name, value, options, onChange, opts) {
    const o = opts || {};
    return h('div', { class: 'seg' + (o.class ? ' ' + o.class : ''), role: 'radiogroup', 'aria-label': name },
      options.map((op) => h('button', {
        type: 'button', role: 'radio', class: 'seg-btn' + (op.value === value ? ' on' : ''), 'aria-checked': op.value === value ? 'true' : 'false',
        disabled: op.disabled, 'data-k': (o.k || name) + ':' + op.value, tabindex: op.value === value ? '0' : '-1',
        onclick: () => { if (op.value !== value) onChange(op.value); },
        onkeydown: (e) => {
          if (!['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(e.key)) return;
          e.preventDefault();
          const enabled = options.filter((x) => !x.disabled);
          const i = enabled.findIndex((x) => x.value === value);
          const n = enabled[(i + (e.key === 'ArrowRight' || e.key === 'ArrowDown' ? 1 : enabled.length - 1)) % enabled.length];
          if (n) onChange(n.value);
        }
      }, op.label, op.sub ? h('span', { class: 'seg-sub', text: op.sub }) : null))
    );
  }

  function avatar(text, tone, opts) {
    const o = opts || {};
    return h('span', { class: 'av av-' + (tone || 0) + (o.size ? ' av-' + o.size : ''), 'aria-hidden': o.label ? null : 'true', role: o.label ? 'img' : null, 'aria-label': o.label || null, title: o.title || null }, text,
      o.live ? h('span', { class: 'av-live', 'aria-hidden': 'true' }) : null);
  }

  function chip(content, opts) {
    const o = opts || {};
    const tag = o.onclick ? 'button' : 'span';
    return h(tag, { class: 'chip' + (o.tone ? ' chip-' + o.tone : '') + (o.class ? ' ' + o.class : ''), type: o.onclick ? 'button' : null, onclick: o.onclick, 'aria-label': o.label, 'aria-haspopup': o.popup ? 'menu' : null, 'data-k': o.k }, content);
  }

  function badge(text, tone) { return h('span', { class: 'badge badge-' + (tone || 'mute'), text }); }

  function vh(text) { return h('span', { class: 'vh', text }); }

  return { h, svg, icon, status, resp, kbd, sw, seg, avatar, chip, badge, vh, append };
})();
