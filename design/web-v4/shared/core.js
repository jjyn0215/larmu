/* Shared prototype runtime: routing, theme and language, state, icons, fake QR, toast, the prototype tool.
   Each direction calls Proto.start({ render, onAct, onKey }) and returns HTML strings from render(route). */
(function () {
  const D = window.LD;
  const qs = new URLSearchParams(location.search);
  const capture = qs.has('capture');
  const S = {
    theme: qs.get('theme') || localStorage.getItem('v4-theme') ||
      (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'),
    lang: qs.get('lang') || localStorage.getItem('v4-lang') || 'ko',
    h12: (qs.get('h12') || localStorage.getItem('v4-h12')) === '1',
    alarms: D.alarms.map((a) => ({ ...a, days: [...a.days] })),
    invites: JSON.parse(JSON.stringify(D.invites)),
    devices: D.devices.map((d) => ({ ...d })),
    fresh: null, base: 'list', home: 'list', draft: null, removed: null, snooze: 5, qrLeft: 161, ringMore: false,
    hidden: {}, menu: false, palette: false,
  };

  /* ---------- strings and formats ---------- */
  function t(key, vars) {
    const table = window.LSTR[S.lang] || window.LSTR.ko;
    let s = table[key] ?? window.LSTR.ko[key] ?? key;
    if (vars && typeof s === 'string') for (const k in vars) s = s.replace('{' + k + '}', vars[k]);
    return s;
  }
  function fmt(time) {
    const [h, m] = time.split(':').map(Number);
    if (!S.h12) return { t: time, ap: '' };
    const ap = h < 12 ? t('am') : t('pm');
    const hh = h % 12 === 0 ? 12 : h % 12;
    return { t: hh + ':' + String(m).padStart(2, '0'), ap };
  }
  function fmtStr(time) {
    const f = fmt(time);
    if (!f.ap) return f.t;
    return S.lang === 'en' ? f.t + ' ' + f.ap : f.ap + ' ' + f.t;
  }
  function rep(a) {
    if (a.repeat === 'once') return t('rep.once') + ' ' + (a.date || '');
    if (a.repeat !== 'custom') return t('rep.' + a.repeat);
    const names = t('days');
    return a.days.map((d) => names[d - 1]).join(' ');
  }
  function next(a) {
    if (!a.on || !a.next) return t('off');
    return t(a.next[0]) + ' ' + fmtStr(a.next[1]);
  }
  const group = (id) => D.groups.find((g) => g.id === id);
  const alarm = (id) => S.alarms.find((a) => a.id === Number(id));
  const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  const minutes = (time) => { const [h, m] = time.split(':').map(Number); return h * 60 + m; };
  function nextAlarm() {
    return S.alarms.filter((a) => a.on && a.next && !a.hide)
      .sort((x, y) => (order(x.next[0]) - order(y.next[0])) || minutes(x.next[1]) - minutes(y.next[1]))[0];
  }
  const order = (d) => ({ today: 0, tomorrow: 1, sat: 3 }[d] ?? 9);

  /* ---------- icons ---------- */
  const P = {
    list: 'M8 6h13M8 12h13M8 18h13M3.5 6h.01M3.5 12h.01M3.5 18h.01',
    week: 'M5 4.5h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-12a2 2 0 0 1 2-2zM3 9.5h18M8 2.5v4M16 2.5v4',
    users: 'M9 4.5a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7zM2.5 20c.8-3.6 3.4-5.5 6.5-5.5s5.7 1.9 6.5 5.5M16 4.6a3.2 3.2 0 0 1 0 6.3M18 14.6c1.8.6 3 2.4 3.5 5.4',
    devices: 'M4 4h10a1.5 1.5 0 0 1 1.5 1.5v7A1.5 1.5 0 0 1 14 14H4a1.5 1.5 0 0 1-1.5-1.5v-7A1.5 1.5 0 0 1 4 4zM6 18h6M9 14v4M18.2 8h2.1a1.2 1.2 0 0 1 1.2 1.2v8.6a1.2 1.2 0 0 1-1.2 1.2h-2.1a1.2 1.2 0 0 1-1.2-1.2V9.2A1.2 1.2 0 0 1 18.2 8z',
    user: 'M12 4a4 4 0 1 1 0 8 4 4 0 0 1 0-8zM4 21c1-4.4 4.2-6.5 8-6.5s7 2.1 8 6.5',
    plus: 'M12 5v14M5 12h14', minus: 'M5 12h14',
    trash: 'M4 7h16M9 7V4.5h6V7M6.5 7l1 13h9l1-13M10 11v5M14 11v5',
    x: 'M6 6l12 12M18 6L6 18',
    left: 'M15 5l-7 7 7 7', right: 'M9 5l7 7-7 7', down: 'M5 9l7 7 7-7',
    sun: 'M12 8a4 4 0 1 1 0 8 4 4 0 0 1 0-8zM12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4',
    moon: 'M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z',
    bell: 'M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15zM10 20.5a2 2 0 0 0 4 0',
    link: 'M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1',
    copy: 'M10 8h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-8a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2zM16 8V5a1 1 0 0 0-1-1H5a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h3',
    phone: 'M9 2.5h6a2.5 2.5 0 0 1 2.5 2.5v14a2.5 2.5 0 0 1-2.5 2.5H9A2.5 2.5 0 0 1 6.5 19V5A2.5 2.5 0 0 1 9 2.5zM11 18.5h2',
    desktop: 'M4.5 4h15A1.5 1.5 0 0 1 21 5.5v9a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 14.5v-9A1.5 1.5 0 0 1 4.5 4zM8 20h8M12 16v4',
    browser: 'M4.5 4h15a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-15a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zM2.5 8.5h19M6 6.3h.01M8.5 6.3h.01',
    logout: 'M14 4h4a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4M10 16l-4-4 4-4M6 12h10',
    download: 'M12 4v11M7 10l5 5 5-5M4 20h16',
    alert: 'M12 3.5l9.5 16.5h-19zM12 10v4.5M12 17.5h.01',
    offline: 'M3 3l18 18M8.5 16.5a5 5 0 0 1 7 0M5 12.5a10 10 0 0 1 5-2.6M19 12.5a10 10 0 0 0-3-2M2 8.5a15 15 0 0 1 4-2.3M22 8.5a15 15 0 0 0-9.5-3.4M12 20h.01',
    search: 'M11 4.5a6.5 6.5 0 1 1 0 13 6.5 6.5 0 0 1 0-13zM16 16l5 5',
    check: 'M5 12.5l4.5 4.5L19 7.5',
    clock: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM12 7v5l3 2',
    volume: 'M4 9.5h3.5L12 6v12l-4.5-3.5H4zM16 9a4 4 0 0 1 0 6M18.5 6.5a7.5 7.5 0 0 1 0 11',
    more: 'M5 12h.01M12 12h.01M19 12h.01',
    refresh: 'M20 11a8 8 0 1 0-2.3 5.7M20 4v7h-7',
    menu: 'M4 7h16M4 12h16M4 17h16',
    qr: 'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h3v3M20 14v.01M14 20h.01M17 17h4v4',
    arrow: 'M5 12h14M13 6l6 6-6 6',
    edit: 'M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4',
    globe: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM3 12h18M12 3a14 14 0 0 1 0 18M12 3a14 14 0 0 0 0 18',
    play: 'M8 5.5v13l10.5-6.5z',
    lock: 'M6 10.5h12a1.5 1.5 0 0 1 1.5 1.5v7.5A1.5 1.5 0 0 1 18 21H6a1.5 1.5 0 0 1-1.5-1.5V12A1.5 1.5 0 0 1 6 10.5zM8 10.5V7a4 4 0 0 1 8 0v3.5',
  };
  function icon(name, size = 20, cls = '') {
    const w = name === 'more' ? 3 : 1.75;
    return `<svg class="ic ${cls}" width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="${w}" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false"><path d="${P[name]}"/></svg>`;
  }
  const google = (s = 18) => `<svg width="${s}" height="${s}" viewBox="0 0 48 48" aria-hidden="true" focusable="false"><path fill="#FFC107" d="M43.6 20.5H42V20H24v8h11.3C33.7 32.7 29.2 36 24 36c-6.6 0-12-5.4-12-12s5.4-12 12-12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 12.9 4 4 12.9 4 24s8.9 20 20 20 20-8.9 20-20c0-1.3-.1-2.4-.4-3.5z"/><path fill="#FF3D00" d="M6.3 14.7l6.6 4.8C14.7 15.1 19 12 24 12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 16.3 4 9.7 8.3 6.3 14.7z"/><path fill="#4CAF50" d="M24 44c5.2 0 9.9-2 13.4-5.2l-6.2-5.2C29.2 35.1 26.7 36 24 36c-5.2 0-9.6-3.3-11.3-8l-6.5 5C9.5 39.6 16.2 44 24 44z"/><path fill="#1976D2" d="M43.6 20.5H42V20H24v8h11.3c-.8 2.2-2.2 4.2-4.1 5.6l6.2 5.2C37 39.2 44 34 44 24c0-1.3-.1-2.4-.4-3.5z"/></svg>`;
  const M = { viewBox: '2 2 28 28', bells: 'M6.3 12.8C3.6 9.6 9.5 4.2 12.5 7.0Q9.8 10.3 6.3 12.8ZM19.5 7.0C22.5 4.2 28.4 9.6 25.7 12.8Q22.2 10.3 19.5 7.0Z', legs: 'M11.0 23.5L9.5 25.4M21.0 23.5L22.5 25.4', sun: 'M10.0 21.7A6.8 6.8 0 0 1 22.0 21.7A7.6 7.6 0 0 1 10.0 21.7Z', hands: 'M16 11.4V15.6L19.8 13.5' };
  const logo = (s = 28) => `<svg class="logo" width="${s}" height="${s}" viewBox="${M.viewBox}" aria-hidden="true" focusable="false"><path class="lm-ink" d="${M.bells}"/><path class="lm-legs" d="${M.legs}" fill="none" stroke-width="2.2" stroke-linecap="round"/><circle class="lm-ink" cx="16" cy="17" r="9"/><path class="lm-sun" d="${M.sun}"/><path class="lm-hands" d="${M.hands}" fill="none" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round"/></svg>`;

  /* ---------- fake QR (placeholder pattern, not a real code) ---------- */
  function qr(seed = 7, px = 200) {
    const n = 29; let r = seed * 9301 + 49297;
    const rnd = () => ((r = (r * 9301 + 49297) % 233280) / 233280);
    const cells = [];
    const finder = (x, y) => x < 7 && y < 7 || x >= n - 7 && y < 7 || x < 7 && y >= n - 7;
    const inFinder = (x, y) => { const fx = x >= n - 7 ? x - (n - 7) : x; const fy = y >= n - 7 ? y - (n - 7) : y;
      return fx === 0 || fx === 6 || fy === 0 || fy === 6 || (fx >= 2 && fx <= 4 && fy >= 2 && fy <= 4); };
    for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) {
      let on;
      if (finder(x, y)) on = inFinder(x, y);
      else if (x < 8 && y < 8 || x >= n - 8 && y < 8 || x < 8 && y >= n - 8) on = false;
      else if (x === 6) on = y % 2 === 0; else if (y === 6) on = x % 2 === 0;
      else if (x >= 12 && x <= 16 && y >= 12 && y <= 16) on = false;
      else on = rnd() > 0.52;
      if (on) cells.push(`M${x} ${y}h1v1h-1z`);
    }
    return `<svg class="qr" width="${px}" height="${px}" viewBox="-2 -2 ${n + 4} ${n + 4}" role="img" aria-label="QR"><rect x="-2" y="-2" width="${n + 4}" height="${n + 4}" fill="#fff"/><path d="${cells.join('')}" fill="#111"/><g transform="translate(12.2 12.2) scale(.16)"><svg viewBox="2 2 28 28" width="28" height="28"><path d="${M.bells}" fill="#111"/><circle cx="16" cy="17" r="9" fill="#111"/><path d="${M.sun}" fill="#FFB48A"/><path d="${M.hands}" stroke="#fff" fill="none" stroke-width="2.1" stroke-linecap="round"/></svg></g></svg>`;
  }

  /* ---------- routing ---------- */
  function parse() {
    const h = location.hash.replace(/^#\/?/, '') || S.home;
    const [name, id] = h.split('/');
    if (name === 'edit' || name === 'new') {
      if (!S.draft || S.draft._for !== (name + id)) {
        const src = name === 'edit' ? alarm(id) : { id: 0, time: '07:00', name: '', group: null, days: [1, 2, 3, 4, 5], repeat: 'weekdays', on: true, sound: '아침 새', snooze: 5, browser: true };
        S.draft = { ...src, days: [...src.days], _for: name + id };
      }
      return { name: S.base, peek: { mode: name, id: Number(id) || 0 } };
    }
    S.draft = null;
    if (name === 'list' || name === 'week') S.base = name;
    if (name === 'groups') return { name, id: id || 'g1' };
    return { name, id };
  }

  /* ---------- toast ---------- */
  let toastTimer;
  function toast(msg, undo) {
    if (dir && dir.toast) return dir.toast(msg, undo);
    const el = document.getElementById('toast');
    el.innerHTML = `<div class="toast" role="status"><span>${esc(msg)}</span>${undo ? `<button type="button" class="toast-act" data-act="undo">${t('undo')}</button>` : ''}<button type="button" class="toast-x" data-act="toast-x" aria-label="${t('close')}">${icon('x', 16)}</button></div>`;
    clearTimeout(toastTimer);
    if (!capture) toastTimer = setTimeout(() => (el.innerHTML = ''), 7000);
  }

  /* ---------- render ---------- */
  let dir;
  function render() {
    const route = parse();
    document.documentElement.dataset.theme = S.theme;
    document.documentElement.lang = S.lang;
    const active = document.activeElement;
    const key = active && active.dataset ? (active.dataset.act || active.dataset.go || active.id) + '|' + (active.dataset.id || '') : null;
    const html = dir.render(route, S);
    if (dir.mount) dir.mount(html, route); else document.getElementById('app').innerHTML = html;
    document.title = 'Larmu v4 ' + dir.code + ' ' + (route.peek ? route.peek.mode : route.name);
    const auto = document.querySelector('[data-autofocus]');
    if (auto && route.peek && !render.peekOpen) { auto.focus(); }
    else if (key) {
      const [k, id] = key.split('|');
      const el = [...document.querySelectorAll('[data-act],[data-go],[id]')].find((e) => (e.dataset.act || e.dataset.go || e.id) === k && (e.dataset.id || '') === id);
      if (el) el.focus();
    }
    render.peekOpen = !!route.peek;
    if (!dir.noTool) tool();
    dir.mounted && dir.mounted(route, S);
  }

  function base() { location.hash = '#/' + S.base; }

  const builtin = {
    theme: () => { S.theme = S.theme === 'dark' ? 'light' : 'dark'; localStorage.setItem('v4-theme', S.theme); render(); },
    lang: (el) => { S.lang = el.dataset.v || el.value; localStorage.setItem('v4-lang', S.lang); render(); },
    h12: (el) => { S.h12 = el.dataset.v === '1'; localStorage.setItem('v4-h12', S.h12 ? '1' : '0'); render(); },
    toggle: (el) => { const a = alarm(el.dataset.id); a.on = !a.on; if (a.on && !a.next) a.next = ['sat', a.time]; render(); },
    day: (el) => { const d = Number(el.dataset.v); const ds = S.draft.days; const i = ds.indexOf(d); if (i >= 0) ds.splice(i, 1); else ds.push(d); ds.sort(); S.draft.repeat = 'custom'; render(); },
    hour: (el) => { const [h, m] = S.draft.time.split(':').map(Number); const nh = (h + Number(el.dataset.v) + 24) % 24; S.draft.time = String(nh).padStart(2, '0') + ':' + String(m).padStart(2, '0'); render(); },
    minute: (el) => { const [h, m] = S.draft.time.split(':').map(Number); const nm = (m + Number(el.dataset.v) + 60) % 60; S.draft.time = String(h).padStart(2, '0') + ':' + String(nm).padStart(2, '0'); render(); },
    draftBrowser: () => { S.draft.browser = !S.draft.browser; render(); },
    save: () => {
      const d = S.draft; const name = (document.getElementById('f-name') || {}).value;
      if (name !== undefined) d.name = name || '알람';
      if (d._for.startsWith('new')) { const id = Math.max(...S.alarms.map((a) => a.id)) + 1; S.alarms.push({ ...d, id, next: ['tomorrow', d.time] }); }
      else Object.assign(alarm(d.id), { ...d, next: alarm(d.id).next ? [alarm(d.id).next[0], d.time] : null });
      S.draft = null; base(); toast(t('saved'));
    },
    del: (el) => { const a = alarm(el.dataset.id); const i = S.alarms.indexOf(a); S.alarms.splice(i, 1); S.removed = { a, i }; S.draft = null; base(); toast(t('deleted'), true); },
    undo: () => { if (S.removed) { S.alarms.splice(S.removed.i, 0, S.removed.a); S.removed = null; } document.getElementById('toast').innerHTML = ''; render(); },
    'toast-x': () => { document.getElementById('toast').innerHTML = ''; },
    close: () => { S.draft = null; base(); },
    browser: (el) => { const d = S.devices.find((x) => x.id === el.dataset.id); d.ring = !d.ring; render(); },
    signout: (el) => { const i = S.devices.findIndex((x) => x.id === el.dataset.id); S.devices.splice(i, 1); render(); toast(t('d.signout')); },
    invite: (el) => { const g = el.dataset.id; const tail = Math.random().toString(36).slice(2, 6); S.invites[g].unshift({ id: 'n' + tail, tail, created: '12월 9일', expires: '12월 16일', uses: 0 }); S.fresh = { g, url: 'https://larmu.app/i#' + tail + 'Hq82LmZ0' + tail }; render(); },
    revoke: (el) => { for (const g in S.invites) S.invites[g] = S.invites[g].filter((i) => i.id !== el.dataset.id); S.fresh = null; render(); },
    copy: () => toast(t('g.copied')),
    'qr-refresh': () => { S.qrLeft = 180; render(); },
    'snooze-dec': () => { S.snooze = Math.max(1, S.snooze - 1); render(); },
    'snooze-inc': () => { S.snooze = Math.min(30, S.snooze + 1); render(); },
    'ring-more': () => { S.ringMore = !S.ringMore; render(); },
    'ring-stop': () => { location.hash = '#/list'; toast(t('ring.stop')); },
    'ring-snooze': () => { location.hash = '#/list'; toast(t('ring.snooze', { n: S.snooze })); },
    retry: () => { location.hash = '#/list'; },
    hide: (el) => { S.hidden[el.dataset.id] = !S.hidden[el.dataset.id]; render(); },
    menu: () => { S.menu = !S.menu; render(); },
  };

  document.addEventListener('click', (e) => {
    const go = e.target.closest('[data-go]');
    if (go) { e.preventDefault(); S.menu = false; location.hash = go.dataset.go; return; }
    const el = e.target.closest('[data-act]');
    if (!el) return;
    const act = el.dataset.act;
    if (el.tagName === 'SELECT') return;
    if (dir.onAct && dir.onAct(act, el, S, render) === true) return;
    if (builtin[act]) { e.preventDefault(); builtin[act](el); }
  });
  document.addEventListener('change', (e) => {
    const el = e.target.closest('select[data-act]');
    if (el && builtin[el.dataset.act]) builtin[el.dataset.act](el);
  });
  document.addEventListener('keydown', (e) => {
    if (dir.onKey && dir.onKey(e, S, render)) return;
    if (e.key === 'Escape') {
      if (S.palette || S.menu) { S.palette = false; S.menu = false; render(); return; }
      if (location.hash.match(/#\/(edit|new)/)) base();
    }
  });
  window.addEventListener('hashchange', render);

  /* ---------- prototype tool (hidden in captures) ---------- */
  const SCREENS = [['list', '일정 목록'], ['week', '주간'], ['edit/2', '편집 피크'], ['groups/g1', '그룹 상세'], ['devices', '기기'], ['account', '계정'], ['ring', '울림'], ['login', '로그인'], ['empty', '빈 상태'], ['error', '오류']];
  function tool() {
    let el = document.getElementById('proto-tool');
    if (capture) { if (el) el.remove(); return; }
    if (!el) { el = document.createElement('div'); el.id = 'proto-tool'; document.body.appendChild(el); }
    const open = el.dataset.open === '1';
    el.innerHTML = `<style>#proto-tool{position:fixed;left:12px;bottom:12px;z-index:9999;font:13px/1.4 system-ui,sans-serif}#proto-tool button.pt{background:#111;color:#fff;border:1px solid #444;border-radius:8px;padding:8px 12px;cursor:pointer}#proto-tool .pm{position:absolute;bottom:44px;left:0;background:#111;color:#eee;border:1px solid #444;border-radius:10px;padding:10px;width:220px;display:grid;gap:2px}#proto-tool .pm a,#proto-tool .pm button{all:unset;cursor:pointer;padding:5px 8px;border-radius:6px}#proto-tool .pm a:hover,#proto-tool .pm button:hover,#proto-tool .pm :focus-visible{background:#333}#proto-tool .row{display:flex;gap:4px;flex-wrap:wrap;margin-top:6px;border-top:1px solid #333;padding-top:6px}</style>
      <button class="pt" type="button" aria-expanded="${open}" onclick="this.parentNode.dataset.open=this.parentNode.dataset.open==='1'?'0':'1';Proto.tool()">시안 ${dir.code}</button>
      ${open ? `<div class="pm">${SCREENS.map(([h, n]) => `<a href="#/${h}">${n}</a>`).join('')}
      <div class="row"><button data-act="theme">${S.theme === 'dark' ? '라이트' : '다크'}</button>${['ko', 'en', 'ja'].map((l) => `<button data-act="lang" data-v="${l}">${l}</button>`).join('')}</div>
      <div class="row">${['a', 'b', 'b2', 'c'].map((d) => `<a href="../${d}/${location.hash}">${d.toUpperCase()}</a>`).join('')}<a href="../README.md">README</a><a href="../b2/system.html">B2 시스템</a></div></div>` : ''}`;
  }

  function start(d) {
    dir = d; S.home = d.home || 'list'; S.base = S.home;
    if (capture) document.documentElement.classList.add('capture');
    if (!capture && !d.noQrTimer) setInterval(() => { S.qrLeft = S.qrLeft > 0 ? S.qrLeft - 1 : 180; const q = document.querySelector('[data-qr-left]'); if (q) q.textContent = t('login.qrLeft', { s: Math.floor(S.qrLeft / 60) + ':' + String(S.qrLeft % 60).padStart(2, '0') }); }, 1000);
    render();
  }
  const qrLeft = () => t('login.qrLeft', { s: Math.floor(S.qrLeft / 60) + ':' + String(S.qrLeft % 60).padStart(2, '0') });

  window.Proto = { S, D, t, fmt, fmtStr, rep, next, group, alarm, esc, icon, google, logo, qr, qrLeft, toast, render, start, tool, minutes, nextAlarm, base, capture };
})();
