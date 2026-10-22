/* core.js — DOM 빌더(문자열은 항상 텍스트 노드), 직접 그린 아이콘, 추상 이니셜 아바타, 시간 계산 */
'use strict';
const LA = (window.LA = {});

/* ── DOM 빌더: innerHTML을 쓰지 않는다. 문자열 자식은 textContent 노드로만 들어간다(XSS 차단) ── */
LA.h = function h(tag, props, ...kids) {
  const el = document.createElement(tag);
  if (props) {
    for (const [k, v] of Object.entries(props)) {
      if (v == null || v === false) continue;
      if (k === 'class') el.className = v;
      else if (k === 'text') el.textContent = v;
      else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
      else if (k === 'vars') for (const [n, val] of Object.entries(v)) el.style.setProperty(n, val);
      else if (k === 'dataset') Object.assign(el.dataset, v);
      else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2), v);
      else if ((k === 'value' || k === 'checked' || k === 'disabled' || k === 'hidden') && k in el) el[k] = v;
      else el.setAttribute(k, v === true ? '' : String(v));
    }
  }
  LA.append(el, kids);
  return el;
};
LA.append = function append(el, kids) {
  for (const k of kids) {
    if (k == null || k === false || k === true) continue;
    if (Array.isArray(k)) append(el, k);
    else if (k instanceof Node) el.appendChild(k);
    else el.appendChild(document.createTextNode(String(k)));
  }
  return el;
};
LA.$ = (sel, root = document) => root.querySelector(sel);
LA.$$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));

/* ── 아이콘: 24px 라인(2px), 직접 그림 ── */
const P = {
  plus: 'M12 5v14M5 12h14',
  close: 'M6 6l12 12M18 6L6 18',
  check: 'M5 12.5l4.5 4.5L19 7.5',
  back: 'M15 5l-7 7 7 7',
  right: 'M9 5l7 7-7 7',
  down: 'M6 9l6 6 6-6',
  up: 'M6 15l6-6 6 6',
  more: 'M5.5 12h.01M12 12h.01M18.5 12h.01',
  edit: 'M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4',
  grid: 'M4.5 4.5h6v6h-6zM13.5 4.5h6v6h-6zM4.5 13.5h6v6h-6zM13.5 13.5h6v6h-6z',
  cards: 'M6 4.5h12a2 2 0 0 1 2 2V15a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6.5a2 2 0 0 1 2-2zM7 20h10',
  bell: 'M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15zM10 20.5a2 2 0 0 0 4 0',
  bellOff: 'M3 3l18 18M8.6 5.2A6 6 0 0 1 18 11v4M6 11v5l-1.5 2H16M10 20.5a2 2 0 0 0 4 0',
  zz: 'M5 7h6l-6 8h6M13 11h5l-5 6h5',
  users: 'M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7zM2.5 20a6.5 6.5 0 0 1 13 0M16 4.3a3.5 3.5 0 0 1 0 6.4M18 14.5a6.5 6.5 0 0 1 3.5 5.5',
  user: 'M12 11.5a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4.5 21a7.5 7.5 0 0 1 15 0',
  userPlus: 'M10 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7zM3.5 20a6.5 6.5 0 0 1 13 0M19 8v6M16 11h6',
  link: 'M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1',
  msg: 'M4.5 5h15v11h-9l-6 4.5z',
  mail: 'M3.5 6h17v12h-17zM4 7l8 6 8-6',
  share: 'M12 15V4M8 7.5L12 3.5l4 4M5 12v7a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-7',
  copy: 'M8 8h11v12H8zM5 16V4h11',
  lock: 'M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3',
  shield: 'M12 3l7.5 3v5.5c0 4.5-3.2 8.2-7.5 9.5-4.3-1.3-7.5-5-7.5-9.5V6z',
  shieldOk: 'M12 3l7.5 3v5.5c0 4.5-3.2 8.2-7.5 9.5-4.3-1.3-7.5-5-7.5-9.5V6zM8.5 12l2.5 2.5 4.5-5',
  sun: 'M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M5.3 18.7l1.4-1.4M17.3 6.7l1.4-1.4',
  moon: 'M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z',
  phone: 'M7.5 2.5h9v19h-9zM11 18.5h2',
  tablet: 'M4.5 3.5h15v17h-15zM11 17.5h2',
  globe: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM3 12h18M12 3c2.5 2.8 2.5 15.2 0 18M12 3c-2.5 2.8-2.5 15.2 0 18',
  settings: 'M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM19.4 13.5l1.6 1.2-2 3.5-1.9-.7a7.6 7.6 0 0 1-2.1 1.2l-.3 2h-4l-.3-2a7.6 7.6 0 0 1-2.1-1.2l-1.9.7-2-3.5 1.6-1.2a7.6 7.6 0 0 1 0-3l-1.6-1.2 2-3.5 1.9.7a7.6 7.6 0 0 1 2.1-1.2l.3-2h4l.3 2a7.6 7.6 0 0 1 2.1 1.2l1.9-.7 2 3.5-1.6 1.2a7.6 7.6 0 0 1 0 3z',
  trash: 'M4 7h16M9.5 7V4.5h5V7M6.5 7l1 13h9l1-13M10 11v5.5M14 11v5.5',
  info: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 11v5.5M12 7.5h.01',
  warn: 'M12 4l9 16H3zM12 10v4.5M12 17.5h.01',
  offline: 'M3 3l18 18M8.5 16.5a5 5 0 0 1 7 0M5 12.5a10 10 0 0 1 4-2.4M15 10.1a10 10 0 0 1 4 2.4M2 9a14 14 0 0 1 5-3M11 4.6A14 14 0 0 1 22 9M12 20h.01',
  today: 'M12 21a8 8 0 1 0 0-16 8 8 0 0 0 0 16zM12 9v4l2.5 2M4 4.5L7 2M20 4.5L17 2',
  together: 'M8 10.5a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM16 10.5a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM2.5 19.5a5.5 5.5 0 0 1 11 0M10.5 19.5a5.5 5.5 0 0 1 11 0',
  history: 'M4 12a8 8 0 1 0 2.3-5.6M4 4v4h4M12 8v4.5l3 2',
  clock: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7.5V12l3 2',
  sparkle: 'M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8zM19 16l.7 2 2 .7-2 .7-.7 2-.7-2-2-.7 2-.7z',
  eye: 'M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12zM12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z',
  eyeOff: 'M3 3l18 18M10.6 5.6A10 10 0 0 1 12 5.5c6 0 9.5 6.5 9.5 6.5a17 17 0 0 1-2.6 3.4M6.3 7.3A16 16 0 0 0 2.5 12S6 18.5 12 18.5a9.6 9.6 0 0 0 4.4-1.1M9.9 9.9a3 3 0 0 0 4.2 4.2',
  widget: 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h16v7H4z',
  home: 'M4 11l8-7 8 7v9h-5.5v-6h-5v6H4z',
  sound: 'M4 9.5h4L13 5v14l-5-4.5H4zM16.5 9a4 4 0 0 1 0 6M19 6.5a7.5 7.5 0 0 1 0 11',
  vibrate: 'M8 4h8v16H8zM4.5 8v8M19.5 8v8M2 10v4M22 10v4',
  play: 'M8 5l11 7-11 7z',
  download: 'M12 4v11M7.5 10.5L12 15l4.5-4.5M5 19h14',
  door: 'M14 4h5v16h-5M10 8l-4 4 4 4M6 12h10',
  refresh: 'M20 12a8 8 0 1 1-2.3-5.6M20 4v4h-4',
  device: 'M6.5 3h11v18h-11zM10.5 18h3',
  calendar: 'M4.5 5.5h15v14h-15zM4.5 10h15M8.5 3.5v4M15.5 3.5v4',
  search: 'M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4',
  heartish: 'M12 20s-7.5-4.6-7.5-10A4.5 4.5 0 0 1 12 7a4.5 4.5 0 0 1 7.5 3c0 5.4-7.5 10-7.5 10z'
};
const SVGNS = 'http://www.w3.org/2000/svg';
LA.icon = function icon(name, size = 24, cls) {
  const svg = document.createElementNS(SVGNS, 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('width', size);
  svg.setAttribute('height', size);
  svg.setAttribute('aria-hidden', 'true');
  svg.setAttribute('focusable', 'false');
  svg.setAttribute('class', 'ic' + (cls ? ' ' + cls : ''));
  const p = document.createElementNS(SVGNS, 'path');
  p.setAttribute('d', P[name] || P.info);
  svg.appendChild(p);
  return svg;
};
LA.svgEl = function svgEl(tag, attrs) {
  const el = document.createElementNS(SVGNS, tag);
  for (const [k, v] of Object.entries(attrs || {})) el.setAttribute(k, v);
  return el;
};

/* ── 로고(자체): 둥근 사각 안의 해 + 해를 감싼 고리 ── */
LA.logo = function logo(size = 28) {
  const s = LA.svgEl('svg', { viewBox: '0 0 32 32', width: size, height: size, 'aria-hidden': 'true', class: 'logo-mark' });
  const defs = LA.svgEl('defs');
  const g = LA.svgEl('linearGradient', { id: 'lg-sun-' + size, x1: '0', y1: '0', x2: '1', y2: '1' });
  g.append(LA.svgEl('stop', { offset: '0', 'stop-color': '#FFC978' }), LA.svgEl('stop', { offset: '.55', 'stop-color': '#FF8A5C' }), LA.svgEl('stop', { offset: '1', 'stop-color': '#FF6F91' }));
  defs.append(g);
  s.append(defs,
    LA.svgEl('rect', { x: '1', y: '1', width: '30', height: '30', rx: '10', fill: '#1A1411' }),
    LA.svgEl('circle', { cx: '16', cy: '17', r: '8.5', fill: 'none', stroke: 'url(#lg-sun-' + size + ')', 'stroke-width': '2.4' }),
    LA.svgEl('circle', { cx: '16', cy: '17', r: '4.2', fill: 'url(#lg-sun-' + size + ')' }));
  return s;
};

/* ── 추상 이니셜 아바타 ──
   state: null | 'dismiss' | 'snooze' | 'group' | 'ringing' | 'private' | 'none'
   비공개(private)는 상태 링·시각을 절대 그리지 않는다(자물쇠 배지만). */
const STATE_ICON = { dismiss: 'check', snooze: 'zz', group: 'users', ringing: 'bell', private: 'lock' };
LA.STATE_TEXT = { dismiss: '해제했어요', snooze: '스누즈 중', group: '그룹 명령 적용', ringing: '울리는 중', private: '비공개', none: '응답 전' };
LA.avatar = function avatar(p, opt = {}) {
  const size = opt.size || 56;
  const st = opt.state || null;
  const initial = p ? (p.initial || (p.name || '?').slice(0, 1)) : '?';
  const el = LA.h('span', {
    class: 'av tone-' + ((p && p.tone) || 'sand') + (opt.cls ? ' ' + opt.cls : ''),
    vars: { '--sz': size + 'px' },
    'data-state': st || null,
    'data-person': p ? p.id : null,
    role: opt.decorative ? null : 'img',
    'aria-hidden': opt.decorative ? 'true' : null,
    'aria-label': opt.decorative ? null : (opt.label || (p ? p.name : '') + (st && st !== 'none' ? ' · ' + LA.STATE_TEXT[st] : ''))
  }, LA.h('span', { class: 'av-face', 'aria-hidden': 'true' }, initial));
  if (st && st !== 'private' && st !== 'none') {
    const r = LA.svgEl('svg', { class: 'av-ring', viewBox: '0 0 100 100', 'aria-hidden': 'true' });
    r.append(LA.svgEl('circle', { cx: '50', cy: '50', r: '47', pathLength: '100' }));
    el.append(r);
  }
  if (st && STATE_ICON[st] && opt.badge !== false) el.append(LA.h('span', { class: 'av-badge', 'aria-hidden': 'true' }, LA.icon(STATE_ICON[st], 14)));
  return el;
};
/* 겹친 아바타 묶음 */
LA.cluster = function cluster(people, opt = {}) {
  const max = opt.max || 4;
  const size = opt.size || 40;
  const shown = people.slice(0, max);
  const more = people.length - shown.length;
  return LA.h('span', { class: 'cluster' + (opt.cls ? ' ' + opt.cls : ''), vars: { '--sz': size + 'px' }, role: 'img', 'aria-label': opt.label || people.map((p) => p.name).join(', ') },
    shown.map((p) => LA.avatar(p, { size, decorative: true })),
    more > 0 ? LA.h('span', { class: 'cluster-more', 'aria-hidden': 'true' }, '+' + more) : null);
};

/* ── 시간 ── */
LA.DAYS = ['일', '월', '화', '수', '목', '금', '토'];
LA.DAYS_FULL = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];
LA.pad = (n) => String(n).padStart(2, '0');
LA.fmt = (h, m) => LA.pad(h) + ':' + LA.pad(m);
LA.fmtDate = (d) => LA.fmt(d.getHours(), d.getMinutes());
LA.nextOcc = function nextOcc(a, from = new Date()) {
  for (let i = 0; i < 8; i++) {
    const d = new Date(from.getFullYear(), from.getMonth(), from.getDate() + i, a.h, a.m, 0, 0);
    if (d <= from) continue;
    if (!a.days.length || a.days.includes(d.getDay())) return d;
  }
  return null;
};
LA.until = function until(ms) {
  const min = Math.max(0, Math.round(ms / 60000));
  if (min < 1) return '곧';
  const h = Math.floor(min / 60), m = min % 60;
  if (!h) return m + '분 후';
  return h + '시간' + (m ? ' ' + m + '분' : '') + ' 후';
};
LA.dayLabel = function dayLabel(d, now = new Date()) {
  const a = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const b = new Date(d.getFullYear(), d.getMonth(), d.getDate());
  const diff = Math.round((b - a) / 86400000);
  const wd = LA.DAYS[d.getDay()];
  if (diff === 0) return '오늘 (' + wd + ')';
  if (diff === 1) return '내일 (' + wd + ')';
  if (diff === 2) return '모레 (' + wd + ')';
  if (diff === -1) return '어제 (' + wd + ')';
  return (d.getMonth() + 1) + '월 ' + d.getDate() + '일 (' + wd + ')';
};
LA.daysText = function daysText(days) {
  const s = [...days].sort((x, y) => x - y).join(',');
  if (!days.length) return '한 번';
  if (s === '0,1,2,3,4,5,6') return '매일';
  if (s === '1,2,3,4,5') return '평일';
  if (s === '0,6') return '주말';
  const order = [1, 2, 3, 4, 5, 6, 0];
  return order.filter((d) => days.includes(d)).map((d) => LA.DAYS[d]).join(' ');
};
LA.mmss = (ms) => { const s = Math.max(0, Math.ceil(ms / 1000)); return Math.floor(s / 60) + ':' + LA.pad(s % 60); };
LA.uid = (p = 'id') => p + '-' + Math.random().toString(36).slice(2, 8);
