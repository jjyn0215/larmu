/* core.js — DOM 빌더, 아이콘, 시간, 색(대비·커버 색 추출), 생성 커버, 스프링 모션 */
'use strict';
const LA = (window.LA = {});

/* ── DOM 빌더: 문자열 자식은 항상 텍스트 노드(사용자 입력 XSS 차단) ── */
LA.h = function h(tag, props, ...kids) {
  const el = document.createElement(tag);
  if (props) {
    for (const [k, v] of Object.entries(props)) {
      if (v == null || v === false) continue;
      if (k === 'class') el.className = v;
      else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
      else if (k === 'vars') for (const [n, val] of Object.entries(v)) el.style.setProperty(n, val);
      else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2), v);
      else if (k === 'text') el.textContent = v;
      else if (k in el && typeof v !== 'string' && k !== 'list') el[k] = v;
      else el.setAttribute(k, v === true ? '' : String(v));
    }
  }
  appendKids(el, kids);
  return el;
};
function appendKids(el, kids) {
  for (const k of kids) {
    if (k == null || k === false || k === true) continue;
    if (Array.isArray(k)) appendKids(el, k);
    else if (k instanceof Node) el.appendChild(k);
    else el.appendChild(document.createTextNode(String(k)));
  }
}
LA.$ = (sel, root = document) => root.querySelector(sel);
LA.$$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));

/* ── 아이콘(직접 그린 24px 라인) ── */
const P = {
  plus: 'M12 5v14M5 12h14',
  back: 'M15 5l-7 7 7 7',
  down: 'M5 9l7 7 7-7',
  right: 'M9 5l7 7-7 7',
  more: 'M5 12h.01M12 12h.01M19 12h.01',
  check: 'M5 12.5l4.5 4.5L19 7.5',
  close: 'M6 6l12 12M18 6L6 18',
  bell: 'M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15zM10 20.5a2 2 0 0 0 4 0',
  zz: 'M5 7h6l-6 8h6M13 11h5l-5 6h5',
  users: 'M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7zM2.5 20a6.5 6.5 0 0 1 13 0M16 4.3a3.5 3.5 0 0 1 0 6.4M18 14.5a6.5 6.5 0 0 1 3.5 5.5',
  userPlus: 'M10 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7zM3.5 20a6.5 6.5 0 0 1 13 0M19 8v6M16 11h6',
  share: 'M12 15V4M8 7.5L12 3.5l4 4M5 12v7a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-7',
  link: 'M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1',
  msg: 'M4 5h16v11H9l-5 4z',
  mail: 'M3.5 6h17v12h-17zM4 7l8 6 8-6',
  lock: 'M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3',
  shield: 'M12 3l7.5 3v5.5c0 4.5-3.2 8.2-7.5 9.5-4.3-1.3-7.5-5-7.5-9.5V6z',
  sort: 'M7 4v16M3.5 16.5L7 20l3.5-3.5M17 20V4M13.5 7.5L17 4l3.5 3.5',
  grid: 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z',
  list: 'M4 6h16M4 12h16M4 18h16',
  phone: 'M7.5 2.5h9v19h-9zM11 18.5h2',
  tablet: 'M4.5 3.5h15v17h-15zM11 17.5h2',
  globe: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM3 12h18M12 3c2.5 2.8 2.5 15.2 0 18M12 3c-2.5 2.8-2.5 15.2 0 18',
  sun: 'M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM12 2v2M12 20v2M2 12h2M20 12h2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4',
  moon: 'M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z',
  today: 'M12 21a8 8 0 1 0 0-16 8 8 0 0 0 0 16zM12 9v4l2.5 2M4 4.5L7 2M20 4.5L17 2',
  together: 'M8 10.5a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM16 10.5a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM2.5 19.5a5.5 5.5 0 0 1 11 0M10.5 19.5a5.5 5.5 0 0 1 11 0',
  history: 'M4 12a8 8 0 1 0 2.3-5.6M4 4v4h4M12 8v4.5l3 2',
  info: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 11v5.5M12 7.5h.01',
  warn: 'M12 4l9 16H3zM12 10v4.5M12 17.5h.01',
  offline: 'M3 3l18 18M8.5 16.5a5 5 0 0 1 7 0M5 12.5a10 10 0 0 1 4-2.4M15 10.1a10 10 0 0 1 4 2.4M2 9a14 14 0 0 1 5-3M11 4.6A14 14 0 0 1 22 9M12 20h.01',
  settings: 'M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM19.4 13.5l1.6 1.2-2 3.5-1.9-.7a7.6 7.6 0 0 1-2.1 1.2l-.3 2h-4l-.3-2a7.6 7.6 0 0 1-2.1-1.2l-1.9.7-2-3.5 1.6-1.2a7.6 7.6 0 0 1 0-3l-1.6-1.2 2-3.5 1.9.7a7.6 7.6 0 0 1 2.1-1.2l.3-2h4l.3 2a7.6 7.6 0 0 1 2.1 1.2l1.9-.7 2 3.5-1.6 1.2a7.6 7.6 0 0 1 0 3z',
  trash: 'M4 7h16M9.5 7V4.5h5V7M6.5 7l1 13h9l1-13M10 11v5.5M14 11v5.5',
  edit: 'M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4',
  pause: 'M8 5v14M16 5v14',
  play: 'M8 5l11 7-11 7z',
  stop: 'M7 7h10v10H7z',
  sparkle: 'M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8zM19 16l.7 2 2 .7-2 .7-.7 2-.7-2-2-.7 2-.7z',
  vol: 'M4 9.5h4L13 5v14l-5-4.5H4zM16.5 9a4 4 0 0 1 0 6M19 6.5a7.5 7.5 0 0 1 0 11',
  google: 'M20 12.2c0-.6 0-1.2-.2-1.7H12v3.3h4.5a3.9 3.9 0 0 1-1.7 2.5v2.1h2.7c1.6-1.5 2.5-3.6 2.5-6.2zM12 20.5c2.3 0 4.2-.8 5.5-2.1l-2.7-2.1c-.7.5-1.7.8-2.8.8-2.2 0-4-1.5-4.7-3.4H4.6v2.2A8.5 8.5 0 0 0 12 20.5zM7.3 13.7a5 5 0 0 1 0-3.4V8.1H4.6a8.5 8.5 0 0 0 0 7.8zM12 6.9c1.2 0 2.3.4 3.2 1.2l2.4-2.4A8.4 8.4 0 0 0 4.6 8.1l2.7 2.2C8 8.4 9.8 6.9 12 6.9z',
};
const SVGNS = 'http://www.w3.org/2000/svg';
LA.icon = function icon(name, size = 24, extra) {
  const svg = document.createElementNS(SVGNS, 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('width', size);
  svg.setAttribute('height', size);
  svg.setAttribute('aria-hidden', 'true');
  svg.setAttribute('focusable', 'false');
  svg.setAttribute('class', 'ic' + (extra ? ' ' + extra : ''));
  const p = document.createElementNS(SVGNS, 'path');
  p.setAttribute('d', P[name] || P.info);
  const filled = name === 'play' || name === 'stop';
  p.setAttribute('fill', filled ? 'currentColor' : 'none');
  p.setAttribute('stroke', 'currentColor');
  p.setAttribute('stroke-width', name === 'more' ? '3.2' : '2');
  p.setAttribute('stroke-linecap', 'round');
  p.setAttribute('stroke-linejoin', 'round');
  svg.appendChild(p);
  return svg;
};

/* 자체 로고: 해 두 개가 겹친 원(“함께 일어나기”) + 소문자 워드마크 */
LA.logo = function logo(size = 28) {
  const svg = document.createElementNS(SVGNS, 'svg');
  svg.setAttribute('viewBox', '0 0 32 32');
  svg.setAttribute('width', size);
  svg.setAttribute('height', size);
  svg.setAttribute('aria-hidden', 'true');
  svg.innerHTML = '<circle cx="12" cy="17" r="9" fill="#FFB067"/><circle cx="20" cy="15" r="9" fill="#C3B1FF" fill-opacity=".85"/><path d="M4 23h24" stroke="#0F0E13" stroke-width="2.4" stroke-linecap="round"/>';
  return svg;
};

/* ── 시간 ── */
LA.DAYS = ['일', '월', '화', '수', '목', '금', '토'];
LA.DAYS_FULL = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];
LA.pad = (n) => String(n).padStart(2, '0');
LA.fmtTime = (h, m) => LA.pad(h) + ':' + LA.pad(m);
LA.fmtDays = function (days) {
  if (!days || !days.length) return '한 번';
  const s = [...days].sort().join('');
  if (s === '0123456') return '매일';
  if (s === '12345') return '평일';
  if (s === '06') return '주말';
  return [1, 2, 3, 4, 5, 6, 0].filter((d) => days.includes(d)).map((d) => LA.DAYS[d]).join(' ');
};
LA.nextOccurrence = function (al, from = new Date()) {
  for (let i = 0; i < 8; i++) {
    const d = new Date(from.getFullYear(), from.getMonth(), from.getDate() + i, al.h, al.m, 0, 0);
    if (d <= from) continue;
    if (!al.days.length || al.days.includes(d.getDay())) return d;
  }
  return null;
};
LA.fmtLeft = function (ms) {
  const min = Math.max(1, Math.round(ms / 60000));
  const h = Math.floor(min / 60), m = min % 60;
  if (h >= 24) return Math.floor(h / 24) + '일 ' + (h % 24) + '시간 후';
  if (!h) return m + '분 후';
  return h + '시간 ' + (m ? m + '분 ' : '') + '후';
};
LA.fmtDate = (d) => (d.getMonth() + 1) + '월 ' + d.getDate() + '일 (' + LA.DAYS[d.getDay()] + ')';
LA.dayKey = (d) => d.getFullYear() + '-' + LA.pad(d.getMonth() + 1) + '-' + LA.pad(d.getDate());
LA.fmtClock = (sec) => { sec = Math.max(0, Math.round(sec)); return Math.floor(sec / 60) + ':' + LA.pad(sec % 60); };

/* ── 색: 대비 계산과 텍스트용 보정 ── */
const lin = (c) => { c /= 255; return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; };
LA.lum = ([r, g, b]) => 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
LA.contrast = (a, b) => { const x = LA.lum(a), y = LA.lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };
LA.hex = (h) => { h = h.replace('#', ''); return [0, 2, 4].map((i) => parseInt(h.slice(i, i + 2), 16)); };
LA.toHex = (rgb) => '#' + rgb.map((v) => Math.round(Math.max(0, Math.min(255, v))).toString(16).padStart(2, '0')).join('');
function rgb2hsl([r, g, b]) {
  r /= 255; g /= 255; b /= 255;
  const max = Math.max(r, g, b), min = Math.min(r, g, b), l = (max + min) / 2;
  if (max === min) return [0, 0, l];
  const d = max - min, s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
  let h = max === r ? (g - b) / d + (g < b ? 6 : 0) : max === g ? (b - r) / d + 2 : (r - g) / d + 4;
  return [h / 6, s, l];
}
function hsl2rgb([h, s, l]) {
  if (!s) return [l * 255, l * 255, l * 255];
  const q = l < 0.5 ? l * (1 + s) : l + s - l * s, p = 2 * l - q;
  const f = (t) => { t = (t + 1) % 1; return t < 1 / 6 ? p + (q - p) * 6 * t : t < 1 / 2 ? q : t < 2 / 3 ? p + (q - p) * (2 / 3 - t) * 6 : p; };
  return [f(h + 1 / 3) * 255, f(h) * 255, f(h - 1 / 3) * 255];
}
/* 추출한 커버 색을 “글자 대비가 보장되는” 머리 색으로 보정한다.
   다크: 흰 글자와 8.2:1 이상(보조 글자 #BDB8C6도 4.5:1 이상) / 라이트: 짙은 글자와 9.2:1 이상(보조 #4A4552도 4.5:1 이상). */
LA.headerTone = function (rgb, theme) {
  let [h, s, l] = rgb2hsl(rgb);
  s = Math.min(s, 0.62);
  const dark = theme !== 'light';
  const ink = dark ? [245, 243, 247] : [23, 20, 28];
  l = dark ? Math.min(l, 0.42) : Math.max(l, 0.8);
  let c = hsl2rgb([h, s, l]);
  for (let i = 0; i < 60 && LA.contrast(c, ink) < (dark ? 8.2 : 9.2); i++) { l += dark ? -0.015 : 0.012; c = hsl2rgb([h, s, l]); }
  return LA.toHex(c);
};

/* ── 생성 커버(자체 일러스트, 캔버스) ── */
LA.PALETTES = [
  { name: '새벽 라벤더', c: ['#6E5BD9', '#F2A7C3', '#FFD3A1', '#231C4F'] },
  { name: '엠버', c: ['#D9502F', '#FFB067', '#FFE2BF', '#4A1630'] },
  { name: '조수', c: ['#1F7A8C', '#9FE2E8', '#E8FBFF', '#12324A'] },
  { name: '로즈', c: ['#C2417A', '#FFC2D6', '#FFE9F0', '#3B1236'] },
  { name: '사프란', c: ['#D99A16', '#FFF0B8', '#FFFFFF', '#6B2E0E'] },
  { name: '인디고', c: ['#3346B8', '#8FA8FF', '#E3E9FF', '#0E1440'] },
  { name: '모래', c: ['#B07A62', '#F4D9C6', '#FFF6EF', '#3A2620'] },
  { name: '자두', c: ['#7A2E8E', '#E6A3F0', '#FBE6FF', '#241032'] },
];
const coverCache = new Map();
const domCache = new Map();
function drawCover(kind, pi, seed, px) {
  const cv = document.createElement('canvas');
  cv.width = cv.height = px;
  const x = cv.getContext('2d');
  const [c1, c2, c3, c4] = LA.PALETTES[pi % LA.PALETTES.length].c;
  const s = px / 100;
  const g = x.createLinearGradient(0, 0, 0, px);
  g.addColorStop(0, c1); g.addColorStop(1, c4);
  x.fillStyle = g; x.fillRect(0, 0, px, px);
  if (kind === 'blend') {
    // 그룹: 멤버 수만큼(최대 3) 겹친 원 — 여러 사람이 한 알람에 모이는 모양
    const n = Math.max(2, Math.min(3, seed || 2));
    const pos = n === 2 ? [[38, 54], [62, 44]] : [[34, 58], [56, 40], [66, 64]];
    const cols = [c2, c3, c1];
    x.globalCompositeOperation = 'source-over';
    pos.forEach(([cx, cy], i) => {
      x.globalAlpha = i === 0 ? 0.95 : 0.78;
      x.fillStyle = cols[i];
      x.beginPath(); x.arc(cx * s, cy * s, 25 * s, 0, Math.PI * 2); x.fill();
    });
    x.globalAlpha = 1;
  } else if (kind === 'event') {
    x.fillStyle = c2; x.globalAlpha = 0.9;
    x.beginPath(); x.arc(50 * s, 50 * s, 30 * s, 0, Math.PI * 2); x.fill();
    x.globalAlpha = 1;
  } else {
    // 알람: 지평선 위 해. 해의 높이는 시각(seed=시)으로 정해 아침 알람일수록 낮게 뜬다.
    const hr = typeof seed === 'number' ? seed : 7;
    const sunY = 78 - Math.max(0, Math.min(1, (hr - 4) / 10)) * 46;
    for (let i = 4; i >= 1; i--) {
      x.strokeStyle = c2; x.globalAlpha = 0.16 * i; x.lineWidth = 3 * s;
      x.beginPath(); x.arc(50 * s, 104 * s, (18 + i * 16) * s, Math.PI, 0); x.stroke();
    }
    x.globalAlpha = 1;
    const sg = x.createRadialGradient(50 * s, sunY * s, 2 * s, 50 * s, sunY * s, 22 * s);
    sg.addColorStop(0, c3); sg.addColorStop(1, c2);
    x.fillStyle = sg;
    x.beginPath(); x.arc(50 * s, sunY * s, 19 * s, 0, Math.PI * 2); x.fill();
    x.fillStyle = c4; x.globalAlpha = 0.92;
    x.fillRect(0, 80 * s, px, 20 * s);
    x.globalAlpha = 1;
  }
  return cv;
}
LA.coverURL = function (kind, pi, seed) {
  const key = kind + pi + ':' + seed;
  if (!coverCache.has(key)) coverCache.set(key, drawCover(kind, pi, seed, 320).toDataURL('image/png'));
  return coverCache.get(key);
};
/* 커버에서 대표 색 추출: 24×24로 줄인 뒤 4비트 양자화 버킷 중 채도 가중치가 가장 큰 버킷 평균 */
LA.dominant = function (kind, pi, seed) {
  const key = kind + pi + ':' + seed;
  if (domCache.has(key)) return domCache.get(key);
  const src = drawCover(kind, pi, seed, 48);
  const cv = document.createElement('canvas');
  cv.width = cv.height = 24;
  const x = cv.getContext('2d', { willReadFrequently: true });
  x.drawImage(src, 0, 0, 24, 24);
  const d = x.getImageData(0, 0, 24, 24).data;
  const buckets = new Map();
  for (let i = 0; i < d.length; i += 4) {
    const r = d[i], g = d[i + 1], b = d[i + 2];
    const mx = Math.max(r, g, b), mn = Math.min(r, g, b);
    const sat = mx ? (mx - mn) / mx : 0;
    const w = 0.25 + sat * (mx > 40 ? 1 : 0.2);
    const k = (r >> 4) + ',' + (g >> 4) + ',' + (b >> 4);
    const e = buckets.get(k) || { w: 0, r: 0, g: 0, b: 0 };
    e.w += w; e.r += r * w; e.g += g * w; e.b += b * w;
    buckets.set(k, e);
  }
  let best = null;
  for (const e of buckets.values()) if (!best || e.w > best.w) best = e;
  const rgb = [best.r / best.w, best.g / best.w, best.b / best.w];
  domCache.set(key, rgb);
  return rgb;
};
LA.cover = function (kind, pi, seed, cls, alt) {
  return LA.h('img', { class: 'cover ' + (cls || ''), src: LA.coverURL(kind, pi, seed), alt: alt || '', draggable: 'false' });
};

/* ── 모션 ── */
LA.reduced = () => document.documentElement.dataset.motion === 'reduce' || matchMedia('(prefers-reduced-motion: reduce)').matches;
/* 감쇠 스프링을 직접 적분해 CSS linear() 이징과 길이를 만든다(외부 라이브러리 없음). */
const springCache = new Map();
LA.spring = function ({ stiffness = 380, damping = 34, mass = 1 } = {}) {
  const key = stiffness + '/' + damping + '/' + mass;
  if (springCache.has(key)) return springCache.get(key);
  const dt = 1 / 240;
  let x = 0, v = 0, t = 0;
  const pts = [0];
  let acc = 0;
  while (t < 3) {
    const a = (-stiffness * (x - 1) - damping * v) / mass;
    v += a * dt; x += v * dt; t += dt; acc += dt;
    if (acc >= 1 / 60) { pts.push(+x.toFixed(4)); acc = 0; }
    if (Math.abs(x - 1) < 0.0008 && Math.abs(v) < 0.01) break;
  }
  pts.push(1);
  const res = {
    duration: Math.round(t * 1000),
    easing: LA.supportsLinear ? 'linear(' + pts.join(', ') + ')' : 'cubic-bezier(.2,.9,.1,1)',
    overshoot: Math.max(...pts) - 1,
  };
  springCache.set(key, res);
  return res;
};
LA.supportsLinear = typeof CSS !== 'undefined' && CSS.supports && CSS.supports('transition-timing-function', 'linear(0, 1)');
LA.anim = function (el, frames, opts) {
  if (!el || !el.animate) return Promise.resolve();
  const o = Object.assign({ fill: 'both' }, opts);
  if (LA.reduced()) o.duration = 0;
  const a = el.animate(frames, o);
  return a.finished.then(() => a, () => a);
};
