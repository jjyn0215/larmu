/* 셸: 뷰어(시안 도구) · 폰 프레임 · 라우터 · 시트/대화상자/스낵바 · FAB · 리플 */
'use strict';

const S = () => Store.state;
const $ = (sel, root = document) => root.querySelector(sel);
const UI_KEY = 'letsalarm-brand-google-ui';
const ui = Object.assign({ view: 'app', theme: 'light', seed: 'apricot', rm: false, webPage: 'schedules' }, (() => { try { return JSON.parse(localStorage.getItem(UI_KEY)) || {}; } catch (_) { return {}; } })());
const saveUi = () => { try { localStorage.setItem(UI_KEY, JSON.stringify(ui)); } catch (_) { /* 무시 */ } };

const TABS = [
  { id: 'today', label: '오늘', icon: 'alarm' },
  { id: 'together', label: '함께', icon: 'group' },
  { id: 'history', label: '기록', icon: 'history' },
];
const tabOf = (r) => ({ today: 'today', edit: 'today', together: 'together', group: 'together', invite: 'together', history: 'history' })[r.name] || 'today';
const FULLSCREEN = new Set(['edit', 'invite']);

/* ── 테마·모션 ───────────────────────────── */
function applyTheme() {
  const html = document.documentElement;
  html.dataset.theme = ui.theme;
  Color.apply(html, ui.seed, ui.theme === 'dark');
}
const rmQuery = matchMedia('(prefers-reduced-motion: reduce)');
function syncReduced() { document.documentElement.classList.toggle('reduce-motion', rmQuery.matches || ui.rm); }

/* ── 뷰어(시안 도구 영역, 앱 UI 아님) ───────────── */
const JUMPS = [
  { id: 'today', label: '오늘', go: () => jumpTab('today') },
  { id: 'edit', label: '알람 편집(그룹)', go: () => { jumpTab('today'); setTimeout(() => openEdit('g1'), 60); } },
  { id: 'picker', label: '시간 선택기', go: () => { jumpTab('today'); setTimeout(() => { openEdit('a1'); setTimeout(openTimePicker, 520); }, 60); } },
  { id: 'ring', label: '울림(그룹 알람)', go: () => { jumpTab('today'); setTimeout(() => startRing('g1'), 60); } },
  { id: 'together', label: '함께', go: () => jumpTab('together') },
  { id: 'group', label: '그룹 상세', go: () => { setView('app'); closeOverlays(); go({ name: 'group', id: (S().groups[0] || {}).id || 'gr1' }); } },
  { id: 'invite', label: '초대 미리보기', go: () => { setView('app'); closeOverlays(); go({ name: 'invite', id: 'inv1' }); } },
  { id: 'history', label: '기록', go: () => jumpTab('history') },
  { id: 'ready', label: '울림 준비·기기', go: () => { jumpTab('today'); setTimeout(openReadiness, 60); } },
  { id: 'web-sched', label: '웹 · 일정', go: () => { setView('web'); webGo('schedules'); } },
  { id: 'web-group', label: '웹 · 그룹', go: () => { setView('web'); webGo('groups'); } },
];

function jumpTab(t) { setView('app'); closeOverlays(); go({ name: t }, { kind: 'none' }); }

function buildViewer() {
  const root = $('#viewer');
  const seedGroup = h('div', { class: 'seed-pick', role: 'radiogroup', 'aria-label': '동적 색 시드' });
  for (const [k, v] of Object.entries(Color.SEEDS)) {
    const sw = h('button', { type: 'button', role: 'radio', class: 'seed', 'aria-checked': String(ui.seed === k), 'aria-label': `색 시드: ${v.label}`, title: v.label, style: { '--sw': Color.tone(60, v.c, v.h), '--sw2': Color.tone(85, v.c * 0.7, (v.h + 60) % 360) } });
    sw.addEventListener('click', () => {
      ui.seed = k; saveUi();
      seedGroup.querySelectorAll('.seed').forEach((x) => x.setAttribute('aria-checked', String(x === sw)));
      Motion.transition('theme', applyTheme);
    });
    seedGroup.append(sw);
  }
  const online = Switch({ checked: S().online, label: '온라인', onChange: (v) => setOnline(v) });
  online.id = 'swOnline';
  const rm = Switch({ checked: ui.rm, label: '모션 줄이기', onChange: (v) => { ui.rm = v; saveUi(); syncReduced(); } });

  root.replaceChildren(
    h('header', { class: 'vbar' },
      h('div', { class: 'vbar-title' }, shapeSvg(8, 0.1, 'vbar-mark'), h('div', {},
        h('strong', { text: 'Let’s alarm' }), h('span', { text: 'Google 편 — Material 3 Expressive 패턴 시안' }))),
      h('div', { class: 'vbar-controls' },
        Segmented([{ value: 'app', label: 'Android 앱' }, { value: 'web', label: '웹 관리' }], ui.view, (v) => setView(v), '미리보기 대상'),
        Segmented([{ value: 'light', label: '라이트' }, { value: 'dark', label: '다크' }], ui.theme, (v) => { ui.theme = v; saveUi(); Motion.transition('theme', applyTheme); }, '테마'),
        h('div', { class: 'vctl' }, icon('palette'), seedGroup),
        h('label', { class: 'vctl' }, h('span', { text: '온라인' }), online),
        h('label', { class: 'vctl' }, h('span', { text: '모션 줄이기' }), rm),
        Btn('filled', '울림 시뮬레이션', { icon: 'alarm', onClick: simulateRing }),
        Btn('outlined', '데모 데이터', { onClick: () => resetAll('demo') }),
        Btn('outlined', '첫 실행부터', { onClick: () => resetAll('first') }))),
    h('nav', { class: 'vnav', 'aria-label': '화면 바로가기' },
      h('h2', { class: 'vnav-title', text: '화면' }),
      ...JUMPS.map((j) => h('button', { type: 'button', class: 'vnav-item', dataset: { jump: j.id }, onclick: j.go, text: j.label }))),
    h('main', { class: 'stage', id: 'stage' },
      h('div', { class: 'phone-wrap', id: 'phoneWrap' }),
      h('div', { class: 'web-wrap', id: 'webWrap', hidden: true })),
    h('aside', { class: 'vnotes', id: 'notes', 'aria-label': '디자인 노트' }),
  );
}

function setView(v) {
  if (ui.view !== v) { ui.view = v; saveUi(); }
  const vb = document.querySelector('.vbar .seg');
  if (vb) vb.querySelectorAll('.seg-btn').forEach((b, i) => b.setAttribute('aria-checked', String((i === 0) === (v === 'app'))));
  $('#phoneWrap').hidden = v !== 'app';
  $('#webWrap').hidden = v !== 'web';
  $('#viewer').classList.toggle('is-web', v === 'web');
  if (v === 'web') renderWeb(); else fitPhone();
  renderNotes();
}

function setOnline(v) {
  S().online = v; Store.save();
  const sw = $('#swOnline'); if (sw) setSwitch(sw, v);
  syncStatus();
  if (v) flushPendingRemote();
  softRefresh();
  toast(v ? '다시 연결됐어요' : '오프라인 — 개인 알람은 그대로 울려요');
}

function resetAll(kind) {
  closeOverlays();
  Store.reset(kind);
  const sw = $('#swOnline'); if (sw) setSwitch(sw, true);
  renderScreen(); syncStatus();
  if (ui.view === 'web') renderWeb();
  toast(kind === 'first' ? '첫 실행 상태로 돌렸어요(로그인 전, 알람 없음)' : '데모 데이터로 돌렸어요');
}

function simulateRing() {
  setView('app');
  closeOverlays();
  const s = S();
  const g = s.alarms.find((a) => a.kind === 'group' && a.joined && a.enabled);
  const pick = g || s.alarms.find(isActive) || s.alarms[0];
  if (!pick) { toast('울릴 알람이 없어요. 먼저 알람을 추가하세요.'); return; }
  startRing(pick.id);
}

/* ── 폰 셸 ─────────────────────────────── */
function buildPhone() {
  const nav = h('nav', { class: 'navbar', id: 'navbar', 'aria-label': '주 메뉴' },
    ...TABS.map((t) => h('button', { type: 'button', class: 'nav-item', dataset: { tab: t.id }, onclick: () => goTab(t.id) },
      h('span', { class: 'nav-ind' }, icon(t.icon, 'ic-out'), icon(t.icon + '-fill', 'ic-fill')),
      h('span', { class: 'nav-label', text: t.label }))));
  const phone = h('div', { class: 'phone', id: 'phone', role: 'region', 'aria-label': 'Android 앱 미리보기(412×915dp)' },
    h('div', { class: 'statusbar', 'aria-hidden': 'true' },
      h('span', { class: 'sb-time', id: 'sbTime' }),
      h('span', { class: 'sb-icons', id: 'sbIcons' })),
    h('div', { class: 'app', id: 'app' },
      h('main', { class: 'screen-host', id: 'screenHost' }),
      h('div', { class: 'fab-host', id: 'fabHost' }),
      h('div', { class: 'snack-host', id: 'snackHost', 'aria-live': 'polite' }),
      nav),
    h('div', { class: 'gesturebar', 'aria-hidden': 'true' }, h('span')),
    h('div', { class: 'overlay', id: 'overlay' }));
  $('#phoneWrap').append(phone);
  window.addEventListener('resize', fitPhone);
}

function fitPhone() {
  const wrap = $('#phoneWrap'), phone = $('#phone');
  if (!wrap || !phone || wrap.hidden) return;
  const r = wrap.getBoundingClientRect();
  const sc = Math.min(1, (r.height - 24) / 915, (r.width - 24) / 412);
  phone.style.setProperty('--scale', String(Math.max(0.4, sc)));
  wrap.style.setProperty('--ph', Math.round(915 * sc) + 'px');
}
const phoneScale = () => parseFloat(getComputedStyle($('#phone')).getPropertyValue('--scale')) || 1;

function syncStatus() {
  const s = S();
  const icons = $('#sbIcons'); if (!icons) return;
  icons.replaceChildren(s.online ? icon('sync', 'sb-ok') : icon('offline'), h('span', { class: 'sb-batt' }));
  const d = new Date();
  $('#sbTime').textContent = `${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/* ── 라우터 ─────────────────────────────── */
let lastTabRoute = { name: 'today' };

function go(route, opts = {}) {
  const s = S();
  const kind = opts.kind || 'fade';
  if (!FULLSCREEN.has(route.name) && route.name !== 'group') lastTabRoute = route;
  if (opts.from) opts.from.style.viewTransitionName = 'ct';
  const t = Motion.transition(kind, () => {
    if (opts.from) opts.from.style.viewTransitionName = '';
    s.route = route; Store.save();
    renderScreen();
    if (opts.target) { const el = opts.target(); if (el) { el.style.viewTransitionName = 'ct'; opts._t = el; } }
    if (opts.ctSelf) { const sc = $('#screenHost .screen'); if (sc) { sc.style.viewTransitionName = 'ct'; opts._t = sc; } }
  });
  t.finished.then(() => { if (opts._t) opts._t.style.viewTransitionName = ''; });
  return t;
}

/* scrollIntoView는 overflow:hidden인 폰 프레임까지 밀어 버리므로 화면(.screen)만 스크롤한다 */
function scrollToIn(el, block = 'center') {
  const sc = el.closest('.screen'); if (!sc) return;
  const top = el.getBoundingClientRect().top - sc.getBoundingClientRect().top;
  const sc2 = phoneScale();
  const y = sc.scrollTop + top / sc2 - (block === 'center' ? sc.clientHeight / 2 - el.offsetHeight / 2 : 72);
  sc.scrollTo({ top: Math.max(0, y), behavior: Motion.reduced() ? 'auto' : 'smooth' });
}

function goTab(id) {
  const s = S();
  if (s.route.name === id) { const sc = $('#screenHost .screen'); if (sc) sc.scrollTo({ top: 0, behavior: Motion.reduced() ? 'auto' : 'smooth' }); return; }
  closeOverlays();
  go({ name: id });
}

function renderScreen(keepScroll) {
  const s = S();
  const host = $('#screenHost');
  const prev = host.querySelector('.screen');
  const top = keepScroll && prev ? prev.scrollTop : 0;
  let el;
  switch (s.route.name) {
    case 'together': el = TogetherScreen(); break;
    case 'history': el = HistoryScreen(); break;
    case 'edit': el = draft ? EditScreen() : TodayScreen(); break;
    case 'group': el = GroupScreen(s.route); break;
    case 'invite': el = InviteScreen(s.route); break;
    default: el = TodayScreen();
  }
  el.classList.add('screen');
  el.dataset.route = s.route.name;
  host.replaceChildren(el);
  if (top) el.scrollTop = top;
  bindFabScroll(el);
  syncNav(); syncFab(); renderNotes();
}

/* 스위치 등 제자리 애니메이션이 끝난 뒤 같은 모습으로 다시 그린다(배지·히어로 갱신) */
let refreshTimer;
function softRefresh(delay = 340) {
  clearTimeout(refreshTimer);
  refreshTimer = setTimeout(() => {
    if (document.documentElement.dataset.vt) { softRefresh(120); return; }
    renderScreen(true);
    if (ui.view === 'web') renderWeb(true);
  }, delay);
}

function syncNav() {
  const r = S().route; const tab = tabOf(r);
  const nav = $('#navbar');
  nav.hidden = FULLSCREEN.has(r.name);
  nav.querySelectorAll('.nav-item').forEach((b) => {
    const on = b.dataset.tab === tab;
    if (on) b.setAttribute('aria-current', 'page'); else b.removeAttribute('aria-current');
  });
}

/* ── FAB(확장형 ↔ 아이콘형) ─────────────── */
function syncFab() {
  const r = S().route; const host = $('#fabHost');
  let cfg = null;
  if (r.name === 'today') cfg = { label: '알람 추가', icon: 'plus', onClick: (e) => openEdit(null, e.currentTarget) };
  else if (r.name === 'together' && S().signedIn) cfg = { label: '새 그룹', icon: 'plus', onClick: openCreateGroup };
  host.replaceChildren();
  if (!cfg) return;
  host.append(h('button', { type: 'button', class: 'fab', id: 'fab', 'aria-label': cfg.label, onclick: cfg.onClick },
    icon(cfg.icon), h('span', { class: 'fab-label', text: cfg.label })));
}

function bindFabScroll(sc) {
  let last = 0;
  sc.addEventListener('scroll', () => {
    const y = sc.scrollTop;
    sc.classList.toggle('is-scrolled', y > 8);
    const fab = $('#fab'); if (!fab) { last = y; return; }
    if (y > last + 6) fab.classList.add('is-collapsed');
    else if (y < last - 6 || y < 8) fab.classList.remove('is-collapsed');
    last = y;
  }, { passive: true });
}

/* ── 공통 레이아웃 조각 ─────────────────── */
function TopBar(title, { back, actions = [], variant = 'large' } = {}) {
  return h('header', { class: `topbar topbar-${variant}` },
    back ? IconBtn('back', '뒤로', back) : null,
    h('h1', { class: 'topbar-title', text: title }),
    h('div', { class: 'topbar-actions' }, ...actions));
}

function tabActions() {
  const s = S();
  const issues = s.readiness.filter((x) => !x.ok).length;
  const ready = h('button', { type: 'button', class: 'icon-btn icon-btn-standard ready-btn', 'aria-label': issues ? `울림 준비 상태: 확인할 항목 ${issues}개` : '울림 준비 상태: 모두 준비됨', title: '울림 준비 상태', onclick: openReadiness },
    icon(issues ? 'shield-alert' : 'shield'), issues ? h('span', { class: 'dot', 'aria-hidden': 'true' }) : null);
  const acc = s.signedIn
    ? h('button', { type: 'button', class: 'avatar-btn', 'aria-label': `계정: ${s.me.name}`, onclick: openAccount }, Avatar(s.me.name, 32))
    : h('button', { type: 'button', class: 'btn btn-text btn-signin', onclick: () => startSignIn() }, icon('account'), h('span', { text: '로그인' }));
  return [ready, acc];
}

function Section(title, ...children) {
  return h('section', { class: 'sec' }, title ? h('h2', { class: 'sec-title', text: title }) : null, ...children);
}

function ListRow({ icon: ic, title, sub, trailing, onClick, id, cls }) {
  const inner = [ic ? h('span', { class: 'row-lead' }, icon(ic)) : null,
    h('span', { class: 'row-text' }, h('span', { class: 'row-title', text: title }), sub ? h('span', { class: 'row-sub', text: sub, id: id ? id + '-sub' : null }) : null),
    trailing || (onClick ? icon('chev-right', 'row-chev') : null)];
  return onClick
    ? h('button', { type: 'button', class: 'row row-btn' + (cls ? ' ' + cls : ''), onclick: onClick }, ...inner)
    : h('div', { class: 'row' + (cls ? ' ' + cls : '') }, ...inner);
}

function SwitchRow({ icon: ic, title, sub, checked, onChange, disabled }) {
  const sid = 'sr' + Math.random().toString(36).slice(2, 7);
  const sw = Switch({ checked, label: title, onChange, disabled, describedBy: sub ? sid : null });
  const row = h('div', { class: 'row row-switch' + (disabled ? ' is-disabled' : '') },
    ic ? h('span', { class: 'row-lead' }, icon(ic)) : null,
    h('span', { class: 'row-text' }, h('span', { class: 'row-title', text: title }), sub ? h('span', { class: 'row-sub', id: sid, text: sub }) : null),
    sw);
  row.addEventListener('click', (e) => { if (e.target === row || e.target.closest('.row-text')) sw.click(); });
  return row;
}

function Checkbox(label, checked, onChange) {
  const input = h('input', { type: 'checkbox', class: 'cb-input' });
  input.checked = !!checked;
  input.addEventListener('change', () => onChange(input.checked));
  return h('label', { class: 'cb-row' }, input, h('span', { class: 'cb-box', 'aria-hidden': 'true' }, icon('check')), h('span', { class: 'cb-label', text: label }));
}

function EmptyState({ n = 8, ic = 'alarm', title, body, actions = [] }) {
  return h('section', { class: 'empty' },
    h('div', { class: 'empty-art' }, shapeSvg(n, 0.09, 'empty-shape'), icon(ic, 'empty-ic')),
    h('h2', { class: 'empty-title', text: title }),
    body ? h('p', { class: 'empty-body', text: body }) : null,
    actions.length ? h('div', { class: 'empty-actions' }, ...actions) : null);
}

/* 그룹 표지: Expressive 도형(이름 해시로 꼭짓점 수) + 첫 글자 */
function GroupMark(name, size = 48) {
  const hue = hueOf(name);
  const n = [4, 6, 8, 10, 12][hue % 5];
  const w = h('span', { class: 'gmark', 'aria-hidden': 'true', style: { '--av': String(hue), width: size + 'px', height: size + 'px', fontSize: Math.round(size * 0.4) + 'px' } });
  w.append(shapeSvg(n, n > 8 ? 0.06 : 0.1, 'gmark-shape'), h('span', { class: 'gmark-txt', text: [...name][0] || '?' }));
  return w;
}

/* ── 오버레이: 시트·대화상자 ─────────────── */
const FOCUSABLE = 'button:not(:disabled), [href], input:not(:disabled), select, textarea, [tabindex]:not([tabindex="-1"])';
function trapFocus(e, box) {
  if (e.key !== 'Tab') return;
  const f = [...box.querySelectorAll(FOCUSABLE)].filter((x) => x.offsetParent !== null);
  if (!f.length) return;
  const first = f[0], last = f[f.length - 1];
  if (e.shiftKey && document.activeElement === first) { last.focus(); e.preventDefault(); }
  else if (!e.shiftKey && document.activeElement === last) { first.focus(); e.preventDefault(); }
}

const layers = [];
function closeOverlays() { [...layers].reverse().forEach((l) => l.close(true)); }

function openSheet({ title, build, label, onClose }) {
  const overlay = $('#overlay');
  const scrim = h('div', { class: 'scrim' });
  const handle = h('div', { class: 'sheet-grip' }, h('button', { type: 'button', class: 'sheet-handle', 'aria-label': '시트 닫기' }, h('span')));
  const body = h('div', { class: 'sheet-body' });
  const sheet = h('section', { class: 'sheet', role: 'dialog', 'aria-modal': 'true', 'aria-label': label || title, tabindex: '-1' },
    handle, title ? h('h2', { class: 'sheet-title', text: title }) : null, body);
  const layer = h('div', { class: 'layer layer-sheet' }, scrim, sheet);
  overlay.append(layer);
  const prev = document.activeElement;
  const rec = { close: null };
  let closed = false;
  async function close(instant) {
    if (closed) return; closed = true;
    layers.splice(layers.indexOf(rec), 1);
    if (!instant) {
      const cur = getComputedStyle(sheet).transform;
      await Promise.all([
        Motion.animate(sheet, [{ transform: cur === 'none' ? 'translateY(0)' : cur }, { transform: 'translateY(100%)' }], { duration: 220, easing: Motion.EASE['emphasized-accel'], fill: 'forwards' }),
        Motion.animate(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 200, easing: 'linear', fill: 'forwards' }),
      ]);
    }
    layer.remove();
    if (prev && prev.isConnected) prev.focus();
    if (onClose) onClose();
  }
  rec.close = close; layers.push(rec);
  handle.querySelector('button').addEventListener('click', () => close());
  scrim.addEventListener('click', () => close());
  layer.addEventListener('keydown', (e) => { if (e.key === 'Escape') { e.stopPropagation(); close(); } trapFocus(e, sheet); });
  build(body, close, sheet);
  Motion.animate(scrim, [{ opacity: 0 }, { opacity: 1 }], { spring: 'default-effects' });
  Motion.animate(sheet, [{ transform: 'translateY(100%)' }, { transform: 'translateY(0)' }], { spring: 'default-spatial' });
  dragToDismiss(handle, sheet, close);
  setTimeout(() => (sheet.querySelector('[data-autofocus]') || sheet).focus(), 40);
  return close;
}

/* 핸들 끌어내리기(예측형 닫기 느낌): 100dp 이상 또는 빠르게 내리면 닫고, 아니면 스프링 복귀 */
function dragToDismiss(grip, sheet, close) {
  let y0 = null, t0 = 0, dy = 0;
  grip.addEventListener('pointerdown', (e) => { y0 = e.clientY; t0 = performance.now(); dy = 0; grip.setPointerCapture(e.pointerId); sheet.style.transition = 'none'; });
  grip.addEventListener('pointermove', (e) => {
    if (y0 == null) return;
    dy = Math.max(0, (e.clientY - y0) / phoneScale());
    sheet.style.transform = `translateY(${dy}px)`;
  });
  const end = () => {
    if (y0 == null) return;
    const v = dy / Math.max(1, performance.now() - t0);
    y0 = null;
    if (dy > 100 || v > 0.6) { close(); return; }
    const from = dy;
    sheet.style.transform = '';
    if (from > 2) Motion.animate(sheet, [{ transform: `translateY(${from}px)` }, { transform: 'translateY(0)' }], { spring: 'fast-spatial' });
  };
  grip.addEventListener('pointerup', end);
  grip.addEventListener('pointercancel', end);
}

function openDialog({ title, icon: ic, build, actions = [], cls, label }) {
  const overlay = $('#overlay');
  const scrim = h('div', { class: 'scrim' });
  const body = h('div', { class: 'dlg-body' });
  const foot = h('div', { class: 'dlg-actions' });
  const dlg = h('section', { class: 'dialog' + (cls ? ' ' + cls : ''), role: 'dialog', 'aria-modal': 'true', 'aria-label': label || title, tabindex: '-1' },
    ic ? h('span', { class: 'dlg-icon' }, icon(ic)) : null,
    title ? h('h2', { class: 'dlg-title', text: title }) : null, body, foot);
  const layer = h('div', { class: 'layer layer-dialog' }, scrim, dlg);
  overlay.append(layer);
  const prev = document.activeElement;
  const rec = { close: null };
  let closed = false;
  async function close(instant) {
    if (closed) return; closed = true;
    layers.splice(layers.indexOf(rec), 1);
    if (!instant) {
      await Promise.all([
        Motion.animate(dlg, [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'scale(.94)' }], { duration: 150, easing: Motion.EASE['emphasized-accel'], fill: 'forwards' }),
        Motion.animate(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 150, easing: 'linear', fill: 'forwards' }),
      ]);
    }
    layer.remove();
    if (prev && prev.isConnected) prev.focus();
  }
  rec.close = close; layers.push(rec);
  scrim.addEventListener('click', () => close());
  layer.addEventListener('keydown', (e) => { if (e.key === 'Escape') { e.stopPropagation(); close(); } trapFocus(e, dlg); });
  if (build) build(body, close, dlg);
  actions.forEach(([variant, text, fn, extra]) => foot.append(Btn(variant, text, { cls: extra, onClick: () => { const keep = fn && fn(close); if (keep !== true) close(); } })));
  if (!foot.children.length) foot.remove();
  Motion.animate(scrim, [{ opacity: 0 }, { opacity: 1 }], { spring: 'default-effects' });
  Motion.animate(dlg, [{ opacity: 0, transform: 'scale(.86) translateY(16px)' }, { opacity: 1, transform: 'none' }], { spring: 'default-spatial' });
  setTimeout(() => (dlg.querySelector('[data-autofocus]') || foot.querySelector('.btn:last-child') || dlg).focus(), 40);
  return close;
}

/* ── 스낵바(단일 동작) — FAB는 스낵바 높이만큼 비켜선다 ─── */
let snackEl = null, snackTimer = null;
function snackbar(text, { action, onAction, duration = 4000, host } = {}) {
  const hostEl = host || $('#snackHost');
  const app = hostEl.closest('.app, .web') || hostEl.parentElement;
  if (snackEl) { snackEl.remove(); clearTimeout(snackTimer); }
  const el = h('div', { class: 'snackbar', role: 'status' },
    h('span', { class: 'snack-text', text }),
    action ? h('button', { type: 'button', class: 'snack-action', text: action, onclick: () => { hide(); if (onAction) onAction(); } }) : null);
  hostEl.append(el);
  snackEl = el;
  app.style.setProperty('--snack-h', el.offsetHeight + 8 + 'px');
  app.classList.add('has-snack');
  Motion.animate(el, [{ opacity: 0, transform: 'translateY(20px) scale(.96)' }, { opacity: 1, transform: 'none' }], { spring: 'fast-spatial' });
  async function hide() {
    if (snackEl !== el) return;
    clearTimeout(snackTimer);
    app.classList.remove('has-snack');
    await Motion.animate(el, [{ opacity: 1 }, { opacity: 0, transform: 'translateY(8px)' }], { duration: 150, easing: Motion.EASE['emphasized-accel'], fill: 'forwards' });
    el.remove();
    if (snackEl === el) snackEl = null;
  }
  snackTimer = setTimeout(hide, action ? 6500 : duration);
  return hide;
}
/* 현재 보기에 맞는 스낵바 */
function toast(text, opts = {}) {
  if (ui.view === 'web' && $('#webSnack')) return snackbar(text, { ...opts, host: $('#webSnack') });
  return snackbar(text, opts);
}

/* ── 리플(머티리얼 터치 피드백) ────────────── */
const RIPPLE_SEL = '.btn, .icon-btn, .chip, .nav-item, .fab, .card-open, .row-btn, .seg-btn, .day, .rail-item, .account-row, .snack-action, .avatar-btn, .seed, .vnav-item, .time-display, .ring-dismiss, .ring-snooze';
document.addEventListener('pointerdown', (e) => {
  const t = e.target.closest(RIPPLE_SEL);
  if (!t || t.disabled || Motion.reduced()) return;
  const r = t.getBoundingClientRect();
  const sc = t.closest('.phone') ? phoneScale() : 1;
  const x = (e.clientX - r.left) / sc, y = (e.clientY - r.top) / sc;
  const w = r.width / sc, hh = r.height / sc;
  const rad = Math.hypot(Math.max(x, w - x), Math.max(y, hh - y));
  const rip = h('span', { class: 'ripple', style: { left: x - rad + 'px', top: y - rad + 'px', width: rad * 2 + 'px', height: rad * 2 + 'px' } });
  t.append(rip);
  const a = rip.animate([{ transform: 'scale(0)', opacity: 0.16 }, { transform: 'scale(1)', opacity: 0.12 }], { duration: 380, easing: Motion.EASE.standard, fill: 'forwards' });
  const out = () => { a.finished.then(() => rip.animate([{ opacity: 0.12 }, { opacity: 0 }], { duration: 220, fill: 'forwards' }).finished.then(() => rip.remove())); };
  t.addEventListener('pointerup', out, { once: true });
  t.addEventListener('pointerleave', out, { once: true });
  t.addEventListener('pointercancel', out, { once: true });
});

/* ── 디자인 노트(뷰어) ──────────────────── */
const NOTES = {
  today: ['큰 왼쪽 제목 + 오른쪽 계정 아바타 (Google Home)', '다음 울림 히어로 + 토널 알약 버튼 (Google Health 오늘)', '그림자 대신 tonal surface, 28dp 둥근 카드 (Home 자동화 목록)', '확장 FAB — 스크롤하면 아이콘형으로 축소 (Gmail 작성)', '끄기 후 “실행 취소” 스낵바, FAB는 스낵바만큼 비켜섬 (Photos·Health)'],
  edit: ['카드/FAB에서 열리는 컨테이너 변형 (M3 motion)', '전체 화면 대화상자: 닫기 X + 채운 “저장” (Calendar 일정 만들기)', 'M3 시간 선택기: 다이얼 ⇄ 키보드 입력', '요일 칩: 선택 시 원 → 둥근 사각 shape morph (M3 Expressive)', '범위는 세그먼트 버튼, 원격 허용은 위험 설명 하단 시트 + 체크 후 허용'],
  together: ['공유 목록 카드: 겹친 아바타 + 역할·다음 알람 (Maps 공유 목록)', '받은 초대는 tertiary 컨테이너 카드', 'Expressive 도형으로 그룹 표지(로고·일러스트 대신)', '확장 FAB “새 그룹”'],
  group: ['멤버 목록 + 상태 칩, “초대됨/나가기” 구성 (Photos 공유 관리 시트)', '비공개 멤버는 “비공개” 칩만, 개수 요약', '“해제는 기상 증명이 아니에요” 고정 노트', '공개 토글은 켤 때만 설명 시트(Photos 공유 설정)'],
  invite: ['“공유되는 정보”를 항목별로 먼저 보여 주고 가입 (Home 가족 초대)', '가입 후 원하는 알람만 켜는 2단계', '링크 열기만으로는 가입·울림 없음'],
  history: ['날짜 머리글 + 토널 카드, 빈 날은 “기록 없음” 카드 (Home 활동)', '필터 칩: 선택 시 체크 + tonal (Home 활동·Gmail 검색)', 'M3 Expressive 분절 목록(그룹 안 작은 모서리, 바깥 큰 모서리)'],
  ring: ['Expressive 도형(물결 원)이 천천히 회전·호흡', '해제 = XL 채운 버튼, 스누즈 = 토널 버튼으로 크기·모양 분리', '누르면 모서리가 줄어드는 shape morph, 해제 시 도형이 원으로 morph하며 화면을 채움', '각 버튼 아래 현재 범위, 항상 “이 기기만 해제”'],
  web: ['내비게이션 레일 + 레일 FAB (M3 대형 화면 레이아웃)', '닫을 수 없는 배너: 이 브라우저는 알람을 울리지 않음', '오른쪽 사이드 시트 편집: 저장 → 적용 대기 → 적용됨', '해제·스누즈 버튼 없음(조회 전용 현황)'],
};
function renderNotes() {
  const box = $('#notes'); if (!box) return;
  const key = ui.view === 'web' ? 'web' : (S().ring ? 'ring' : S().route.name);
  const list = NOTES[key] || NOTES.today;
  box.replaceChildren(h('h2', { class: 'vnotes-title', text: '이 화면의 Google 패턴' }), h('ul', {}, ...list.map((t) => h('li', { text: t }))),
    h('p', { class: 'vnotes-foot', text: '상표·로고·전용 글꼴·브랜드 색은 쓰지 않았어요. 색은 시드 하나에서 만든 자체 tonal palette예요.' }));
  document.querySelectorAll('.vnav-item').forEach((b) => b.classList.toggle('is-on', b.dataset.jump === key || (key === 'ring' && b.dataset.jump === 'ring')));
}
