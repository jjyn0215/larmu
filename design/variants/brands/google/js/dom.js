/* DOM 헬퍼·아이콘·M3 컴포넌트.
 * 규칙: 사용자 입력과 데이터 문자열은 모두 텍스트 노드(textContent)로만 넣는다.
 * innerHTML은 아래 ICONS 상수(직접 그린 SVG 경로)에만 쓴다. */
'use strict';

function h(tag, props, ...children) {
  const el = document.createElement(tag);
  if (props) {
    for (const [k, v] of Object.entries(props)) {
      if (v == null || v === false) continue;
      if (k === 'class') el.className = v;
      else if (k === 'text') el.textContent = v;
      else if (k === 'style' && typeof v === 'object') { for (const [sk, sv] of Object.entries(v)) { if (sk.startsWith('--')) el.style.setProperty(sk, sv); else el.style[sk] = sv; } }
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
  for (const c of children.flat(Infinity)) {
    if (c == null || c === false || c === true) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
  return el;
}

/* 24dp 격자, 2dp 선, 둥근 끝. 채움형(-fill)은 활성 내비게이션용. --cut은 채운 도형 위 선 색. */
const ICONS = {
  alarm: '<circle cx="12" cy="13" r="7"/><path d="M12 9.6V13l2.4 1.6M5.2 4.4 3 6.5M18.8 4.4 21 6.5"/>',
  'alarm-fill': '<circle cx="12" cy="13" r="8" fill="currentColor" stroke="none"/><path d="M12 9.4V13l2.6 1.7" stroke="var(--cut)"/><path d="M5.2 4.4 3 6.5M18.8 4.4 21 6.5"/>',
  group: '<circle cx="9" cy="8.5" r="3.2"/><path d="M3 19c.6-3.2 3-5 6-5s5.4 1.8 6 5M15.6 5.6a3 3 0 0 1 0 5.8M17.6 14.3c1.9.6 3 2.2 3.4 4.7"/>',
  'group-fill': '<circle cx="9" cy="8.5" r="3.7" fill="currentColor" stroke="none"/><path d="M2.4 19.6c.5-3.7 3.2-6 6.6-6s6.1 2.3 6.6 6z" fill="currentColor" stroke="none"/><path d="M15.6 5.6a3 3 0 0 1 0 5.8M17.6 14.3c1.9.6 3 2.2 3.4 4.7"/>',
  history: '<path d="M4 12a8 8 0 1 0 2.4-5.7L4 8.6"/><path d="M4 4v4.6h4.6M12 8v4.3l3 1.8"/>',
  'history-fill': '<circle cx="12.4" cy="12" r="8.6" fill="currentColor" stroke="none"/><path d="M12.4 7.8v4.5l3.1 1.9" stroke="var(--cut)"/><path d="M2.6 5.2v3.4H6"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  close: '<path d="M6 6l12 12M18 6 6 18"/>',
  back: '<path d="M19 12H5M11 6l-6 6 6 6"/>',
  check: '<path d="m5 12.5 4.5 4.5L19 7.5"/>',
  more: '<circle cx="12" cy="5.5" r="1.5" fill="currentColor" stroke="none"/><circle cx="12" cy="12" r="1.5" fill="currentColor" stroke="none"/><circle cx="12" cy="18.5" r="1.5" fill="currentColor" stroke="none"/>',
  shield: '<path d="M12 3.5 5 6.3v5.4c0 4.3 2.9 7.6 7 8.8 4.1-1.2 7-4.5 7-8.8V6.3z"/><path d="m9 12 2.2 2.2L15.4 10"/>',
  'shield-alert': '<path d="M12 3.5 5 6.3v5.4c0 4.3 2.9 7.6 7 8.8 4.1-1.2 7-4.5 7-8.8V6.3z"/><path d="M12 8.5v4.2M12 15.6v.01"/>',
  snooze: '<path d="M4 6h5l-5 6h5M13 11h7l-7 8h7"/>',
  'alarm-off': '<path d="M8.6 7A7 7 0 0 1 19 13c0 1-.2 2-.6 2.9M16.5 18.4A7 7 0 0 1 6.2 9.1M5.2 4.4 3 6.5M18.8 4.4 21 6.5M3.5 3.5l17 17"/>',
  lock: '<rect x="5" y="10.5" width="14" height="10" rx="2.5"/><path d="M8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5"/>',
  globe: '<circle cx="12" cy="12" r="8.5"/><path d="M3.5 12h17M12 3.5c2.4 2.4 3.5 5.2 3.5 8.5s-1.1 6.1-3.5 8.5c-2.4-2.4-3.5-5.2-3.5-8.5S9.6 5.9 12 3.5z"/>',
  phone: '<rect x="7" y="3" width="10" height="18" rx="2.5"/><path d="M11 17.8h2"/>',
  tablet: '<rect x="4.5" y="3" width="15" height="18" rx="2.5"/><path d="M11 17.8h2"/>',
  laptop: '<rect x="5" y="5" width="14" height="10" rx="1.8"/><path d="M3 19h18"/>',
  clock: '<circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12l3 2"/>',
  keyboard: '<rect x="3" y="6" width="18" height="12" rx="2.5"/><path d="M7 10h.01M10.5 10h.01M14 10h.01M17 10h.01M8 14h8"/>',
  'chev-right': '<path d="m9.5 6 6 6-6 6"/>',
  'chev-down': '<path d="m6 9.5 6 6 6-6"/>',
  info: '<circle cx="12" cy="12" r="8.5"/><path d="M12 11v5.4M12 7.8v.01"/>',
  warn: '<path d="M12 4.2 3 19.5h18z"/><path d="M12 10v4.4M12 17v.01"/>',
  'person-add': '<circle cx="10" cy="8.5" r="3.4"/><path d="M3.5 19.5c.6-3.4 3.2-5.4 6.5-5.4 1.7 0 3.2.5 4.3 1.4M18.5 13v6M15.5 16h6"/>',
  link: '<path d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1"/>',
  copy: '<rect x="8.5" y="8.5" width="11" height="11" rx="2.5"/><path d="M15.5 5.5V5A1.5 1.5 0 0 0 14 3.5H6A2.5 2.5 0 0 0 3.5 6v8A1.5 1.5 0 0 0 5 15.5h.5"/>',
  sun: '<circle cx="12" cy="12" r="4"/><path d="M12 2.5v2.2M12 19.3v2.2M2.5 12h2.2M19.3 12h2.2M5.3 5.3l1.6 1.6M17.1 17.1l1.6 1.6M5.3 18.7l1.6-1.6M17.1 6.9l1.6-1.6"/>',
  moon: '<path d="M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z"/>',
  music: '<path d="M9 18V6l10-2v12"/><circle cx="6.5" cy="18" r="2.5"/><circle cx="16.5" cy="16" r="2.5"/>',
  vibrate: '<rect x="8" y="4" width="8" height="16" rx="2"/><path d="M4.5 8v8M19.5 8v8"/>',
  delete: '<path d="M4.5 7h15M9.5 7V4.5h5V7M6.5 7l1 13h9l1-13"/>',
  logout: '<path d="M14 4.5H6.5a2 2 0 0 0-2 2v11a2 2 0 0 0 2 2H14M10 12h10.5M17 8.5l3.5 3.5-3.5 3.5"/>',
  offline: '<path d="M2.5 8.5a14 14 0 0 1 6-3M12 5c3.5 0 6.8 1.3 9.5 3.5M5.5 12a9 9 0 0 1 3.4-2.1M15 10.2c1.3.5 2.5 1 3.5 1.8M8.8 15.3a5 5 0 0 1 6.4 0M12 19.2v.01M3 3l18 18"/>',
  sync: '<path d="M19.5 9A7.5 7.5 0 0 0 6 6.5L4.5 8M4.5 15a7.5 7.5 0 0 0 13.5 2.5l1.5-1.5M4.5 4v4h4M19.5 20v-4h-4"/>',
  remote: '<circle cx="12" cy="12" r="2.2"/><path d="M8 8a5.6 5.6 0 0 0 0 8M16 8a5.6 5.6 0 0 1 0 8M5 5a9.9 9.9 0 0 0 0 14M19 5a9.9 9.9 0 0 1 0 14"/>',
  'eye-off': '<path d="M3 3l18 18M10.6 6.1A9.8 9.8 0 0 1 12 6c5 0 8.5 4.5 9.5 6-.5.8-1.6 2.3-3.2 3.6M6.4 7.6C4.5 8.9 3.1 10.7 2.5 12c1 1.5 4.5 6 9.5 6 1.5 0 2.9-.4 4.1-1M9.9 9.9a3 3 0 0 0 4.2 4.2"/>',
  edit: '<path d="M4.5 19.5h4l10-10a2.8 2.8 0 0 0-4-4l-10 10zM13.5 6.5l4 4"/>',
  calendar: '<rect x="3.5" y="5" width="17" height="15" rx="2.5"/><path d="M3.5 10h17M8 3v4M16 3v4"/>',
  label: '<path d="M4 6.5A2.5 2.5 0 0 1 6.5 4h6.6l7 7-7.6 7.6a1.5 1.5 0 0 1-2.1 0L4 12.2z"/><circle cx="8.5" cy="8.5" r="1.2"/>',
  account: '<circle cx="12" cy="12" r="8.5"/><circle cx="12" cy="10" r="3"/><path d="M6.6 18.4c1.2-2 3-3 5.4-3s4.2 1 5.4 3"/>',
  play: '<path d="M8 5.5v13l10.5-6.5z"/>',
  timeout: '<path d="M7 3.5h10M7 20.5h10M8 3.5c0 4.5 8 4.5 8 8.5s-8 4-8 8.5M16 3.5c0 4.5-8 4.5-8 8.5"/>',
  download: '<path d="M12 4v11M7.5 10.5 12 15l4.5-4.5M5 19.5h14"/>',
  devices: '<rect x="3" y="5" width="13" height="10" rx="1.8"/><path d="M2 18.5h11"/><rect x="16.5" y="9" width="5" height="10.5" rx="1.4"/>',
  palette: '<path d="M12 3.5a8.5 8.5 0 0 0 0 17c1.2 0 1.8-.8 1.8-1.7 0-1.2-1-1.6-1-2.6 0-.9.7-1.6 1.7-1.6h2.1a3.9 3.9 0 0 0 3.9-3.9c0-4-3.8-7.2-8.5-7.2z"/><circle cx="7.6" cy="11.5" r="1" fill="currentColor"/><circle cx="10" cy="7.6" r="1" fill="currentColor"/><circle cx="14.6" cy="7.8" r="1" fill="currentColor"/>',
};

function icon(name, cls) {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  s.setAttribute('viewBox', '0 0 24 24');
  s.setAttribute('aria-hidden', 'true');
  s.setAttribute('focusable', 'false');
  s.setAttribute('class', 'ic' + (cls ? ' ' + cls : ''));
  s.innerHTML = ICONS[name] || ''; // 상수 문자열만
  return s;
}

/* ── M3 Expressive 도형: 극좌표 r(θ)=R(1+a·cos nθ). a=0이면 원. 모양 morph는 a를 스프링으로 보간한다. */
function blobPath(cx, cy, R, n, amp, rot = 0, steps = 160) {
  let d = '';
  for (let i = 0; i <= steps; i++) {
    const t = (i / steps) * Math.PI * 2;
    const r = R * (1 + amp * Math.cos(n * (t + rot)));
    d += (i ? 'L' : 'M') + (cx + r * Math.cos(t)).toFixed(2) + ' ' + (cy + r * Math.sin(t)).toFixed(2);
  }
  return d + 'Z';
}

function shapeSvg(n, amp, cls, size = 100) {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  s.setAttribute('viewBox', `0 0 ${size} ${size}`);
  s.setAttribute('aria-hidden', 'true');
  s.setAttribute('class', 'shape ' + (cls || ''));
  const p = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  p.setAttribute('d', blobPath(size / 2, size / 2, size / 2 / (1 + amp), n, amp));
  s.append(p);
  return s;
}

/* ── 컴포넌트 ─────────────────────────────────────────── */

function Switch({ checked, label, onChange, disabled, describedBy }) {
  const b = h('button', {
    class: 'm3-switch', type: 'button', role: 'switch', 'aria-checked': String(!!checked),
    'aria-label': label, disabled: !!disabled, 'aria-describedby': describedBy,
  },
  h('span', { class: 'track' }, h('span', { class: 'thumb' }, icon('check', 'on'), icon('close', 'off'))));
  b.addEventListener('click', (e) => {
    e.stopPropagation();
    const next = b.getAttribute('aria-checked') !== 'true';
    const ok = onChange ? onChange(next, b) : true;
    if (ok !== false) b.setAttribute('aria-checked', String(next));
  });
  return b;
}

function setSwitch(b, v) { b.setAttribute('aria-checked', String(!!v)); }

function Segmented(options, value, onChange, ariaLabel) {
  const g = h('div', { class: 'seg', role: 'radiogroup', 'aria-label': ariaLabel });
  options.forEach((o) => {
    const b = h('button', {
      type: 'button', role: 'radio', class: 'seg-btn', 'aria-checked': String(o.value === value),
      disabled: !!o.disabled, 'aria-describedby': o.describedBy,
    }, icon('check', 'seg-check'), h('span', { text: o.label }));
    b.addEventListener('click', () => {
      if (b.getAttribute('aria-checked') === 'true') return;
      const ok = onChange(o.value);
      if (ok === false) return;
      g.querySelectorAll('.seg-btn').forEach((x) => x.setAttribute('aria-checked', String(x === b)));
    });
    g.append(b);
  });
  g.addEventListener('keydown', (e) => {
    if (!['ArrowLeft', 'ArrowRight'].includes(e.key)) return;
    const btns = [...g.querySelectorAll('.seg-btn:not(:disabled)')];
    const i = btns.indexOf(document.activeElement);
    if (i < 0) return;
    const n = btns[(i + (e.key === 'ArrowRight' ? 1 : btns.length - 1)) % btns.length];
    n.focus(); n.click(); e.preventDefault();
  });
  return g;
}

function Chip({ label, selected, onClick, leading, dropdown, cls, pressed = true }) {
  return h('button', {
    type: 'button', class: 'chip' + (selected ? ' is-selected' : '') + (cls ? ' ' + cls : ''),
    'aria-pressed': pressed ? String(!!selected) : null, onclick: onClick,
  }, selected && !leading ? icon('check', 'chip-lead') : (leading ? icon(leading, 'chip-lead') : null),
  h('span', { text: label }), dropdown ? icon('chev-down', 'chip-trail') : null);
}

function Btn(variant, label, opts = {}) {
  return h('button', {
    type: 'button', class: `btn btn-${variant}` + (opts.cls ? ' ' + opts.cls : ''), onclick: opts.onClick,
    disabled: !!opts.disabled, 'aria-label': opts.aria,
  }, opts.icon ? icon(opts.icon) : null, label ? h('span', { text: label }) : null);
}

function IconBtn(name, label, onClick, variant = 'standard', extra) {
  return h('button', { type: 'button', class: `icon-btn icon-btn-${variant}` + (extra ? ' ' + extra : ''), 'aria-label': label, title: label, onclick: onClick }, icon(name));
}

function hueOf(name) {
  let x = 0;
  for (const ch of String(name)) x = (x * 31 + ch.codePointAt(0)) % 360;
  return x;
}

function Avatar(name, size = 40, extra) {
  const a = h('span', { class: 'avatar' + (extra ? ' ' + extra : ''), 'aria-hidden': 'true', style: { '--av': String(hueOf(name)), width: size + 'px', height: size + 'px', fontSize: Math.round(size * 0.42) + 'px' } });
  a.textContent = [...String(name)][0] || '?';
  return a;
}

function AvatarStack(names, max = 4, size = 32) {
  const wrap = h('span', { class: 'avatar-stack', 'aria-label': `멤버 ${names.length}명` });
  names.slice(0, max).forEach((n) => wrap.append(Avatar(n, size)));
  if (names.length > max) wrap.append(h('span', { class: 'avatar avatar-more', style: { width: size + 'px', height: size + 'px' }, text: '+' + (names.length - max) }));
  return wrap;
}

function Badge(text, tone = 'neutral', ic) {
  return h('span', { class: `badge badge-${tone}` }, ic ? icon(ic) : null, h('span', { text }));
}

function Field({ label, value, maxlength = 30, onInput, id, readonly }) {
  const fid = id || 'f' + Math.random().toString(36).slice(2, 8);
  const input = h('input', { id: fid, class: 'field-input', type: 'text', value: value || '', maxlength, placeholder: ' ', readonly: !!readonly, autocomplete: 'off' });
  if (onInput) input.addEventListener('input', () => onInput(input.value));
  return h('div', { class: 'field' + (readonly ? ' is-readonly' : '') }, input, h('label', { for: fid, class: 'field-label', text: label }));
}

function Note(text, tone = 'neutral', ic = 'info') {
  return h('p', { class: `note note-${tone}` }, icon(ic), h('span', { text }));
}
