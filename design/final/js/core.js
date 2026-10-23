/* 알람 앱 최종 시안 — DOM 도우미·아이콘·시간(시간대/DST)·상태·시드.
   실제 계획·회차 계산은 shared가 한다. 여기의 다음 울림·DST 계산은 화면 시연용이다(Intl 시간대 데이터 사용, 6.3 규칙을 흉내 냄).
   사용자 입력은 항상 textContent로만 넣는다(innerHTML 미사용). 문자열은 js/i18n.js, 앱 이름은 그 사전의 appName 한 곳. */
(function () {
  'use strict';
  const LA = (window.LA = {});
  const SVGNS = 'http://www.w3.org/2000/svg';

  function add(el, kids) {
    kids.flat(Infinity).forEach((k) => {
      if (k == null || k === false || k === '') return;
      el.append(k instanceof Node ? k : document.createTextNode(String(k)));
    });
  }
  /* h('button', {class, text, onclick, 'aria-label'...}, ...children) — 문자열 자식은 텍스트 노드 */
  LA.h = function (tag, props, ...kids) {
    const el = document.createElement(tag);
    if (props) {
      for (const k in props) {
        const v = props[k];
        if (v == null || v === false) continue;
        if (k === 'class') el.className = v;
        else if (k === 'text') el.textContent = v;
        else if (k === 'style') { for (const p in v) el.style.setProperty(p, v[p]); }
        else if (k.slice(0, 2) === 'on' && typeof v === 'function') el.addEventListener(k.slice(2).toLowerCase(), v);
        else if (k === 'value') el.value = v;
        else if (k === 'checked' || k === 'disabled' || k === 'inert') el[k] = !!v;
        else el.setAttribute(k, v === true ? '' : String(v));
      }
    }
    add(el, kids);
    return el;
  };
  LA.s = function (tag, attrs, ...kids) {
    const el = document.createElementNS(SVGNS, tag);
    if (attrs) for (const k in attrs) if (attrs[k] != null) el.setAttribute(k, String(attrs[k]));
    add(el, kids);
    return el;
  };

  /* 직접 그린 라인 아이콘(24 그리드). 상표·외부 아이콘 미사용. 뒤로는 Android 화살표(←), iOS 꺾쇠 아님 */
  const ICONS = {
    plus: ['M12 5v14M5 12h14'],
    close: ['M6 6l12 12M18 6L6 18'],
    back: ['M20 12H5', 'M11 6l-6 6 6 6'],
    chev: ['M9 5l7 7-7 7'],
    chevDown: ['M6 9l6 6 6-6'],
    check: ['M5 12.5l4.5 4.5L19 7'],
    minus: ['M5 12h14'],
    sun: ['M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z', 'M12 2.5v2M12 19.5v2M4.6 4.6L6 6M18 18l1.4 1.4M2.5 12h2M19.5 12h2M4.6 19.4L6 18M18 6l1.4-1.4'],
    moon: ['M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z'],
    sunrise: ['M3 19h18', 'M6 19a6 6 0 0 1 12 0', 'M12 4.5v4M4.9 10.9l1.4 1.4M19.1 10.9l-1.4 1.4'],
    users: ['M9 11a3.5 3.5 0 1 0 0-7a3.5 3.5 0 0 0 0 7z', 'M2.5 20a6.5 6.5 0 0 1 13 0', 'M16 4.3a3.5 3.5 0 0 1 0 6.4', 'M18 14.3a6.5 6.5 0 0 1 3.5 5.7'],
    history: ['M12 7.5V12l3 2', 'M3.6 12a8.4 8.4 0 1 0 2.5-6', 'M3 4v4.2h4.2'],
    shield: ['M12 3l7 3v5.5c0 4.3-3 7.8-7 9.5-4-1.7-7-5.2-7-9.5V6z', 'M9 12l2 2 4-4'],
    bell: ['M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15z', 'M10 20.5a2 2 0 0 0 4 0'],
    bellOff: ['M3 3l18 18', 'M8.2 5.6A6 6 0 0 1 18 11v4.2', 'M6 11v5l-1.5 2H16', 'M10 20.5a2 2 0 0 0 4 0'],
    snooze: ['M4.5 5h5l-5 6h5', 'M12.5 11h7l-7 8h7'],
    phone: ['M8 2.5h8a1.5 1.5 0 0 1 1.5 1.5v16a1.5 1.5 0 0 1-1.5 1.5H8A1.5 1.5 0 0 1 6.5 20V4A1.5 1.5 0 0 1 8 2.5z', 'M11 18.5h2'],
    tablet: ['M5.5 3h13A1.5 1.5 0 0 1 20 4.5v15a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 19.5v-15A1.5 1.5 0 0 1 5.5 3z', 'M11 18h2'],
    globe: ['M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z', 'M3 12h18', 'M12 3c2.5 2.6 3.8 5.6 3.8 9s-1.3 6.4-3.8 9c-2.5-2.6-3.8-5.6-3.8-9S9.5 5.6 12 3z'],
    lock: ['M6 11h12v9.5H6z', 'M8.5 11V8a3.5 3.5 0 0 1 7 0v3'],
    info: ['M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z', 'M12 11v5.5M12 7.8v.2'],
    alert: ['M12 3.8L21.2 20H2.8z', 'M12 10v4.5M12 17.2v.2'],
    trash: ['M4 7h16M10 11v6M14 11v6', 'M6 7l1 13h10l1-13', 'M9 7V4h6v3'],
    link: ['M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1', 'M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1'],
    wifiOff: ['M3 3l18 18', 'M8.5 16.5a5 5 0 0 1 7 0', 'M5 12.6a10 10 0 0 1 4.2-2.4M19 12.6a10 10 0 0 0-3-2', 'M12 20h.01'],
    sync: ['M4 12a8 8 0 0 1 13.7-5.6L20 9', 'M20 4v5h-5', 'M20 12a8 8 0 0 1-13.7 5.6L4 15', 'M4 20v-5h5'],
    volume: ['M4 9.5h3.5L12 5.5v13l-4.5-4H4z', 'M16 9a4 4 0 0 1 0 6', 'M18.5 6.5a7.5 7.5 0 0 1 0 11'],
    battery: ['M3 8h15v8H3z', 'M21 11v2', 'M6 11v2'],
    full: ['M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5'],
    edit: ['M4 20h4L19 9l-4-4L4 16z', 'M13.5 6.5l4 4'],
    user: ['M12 12a4 4 0 1 0 0-8a4 4 0 0 0 0 8z', 'M4 21a8 8 0 0 1 16 0'],
    logout: ['M15 4h4v16h-4', 'M10 8l-4 4 4 4', 'M6 12h10'],
    clock: ['M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z', 'M12 7v5l3 2'],
    alarm: ['M12 21a8 8 0 1 0 0-16a8 8 0 0 0 0 16z', 'M12 9v4l2.5 1.5', 'M4 5l2.5-2M20 5l-2.5-2'],
    send: ['M4 12l16-8-6 16-2.5-6.5z', 'M11.5 13.5L20 4'],
    signal: ['M4 20h2v-3H4zM9 20h2v-7H9zM14 20h2V9h-2zM19 20h2V4h-2z'],
    wifi: ['M2 9a15 15 0 0 1 20 0', 'M5 12.6a10 10 0 0 1 14 0', 'M8.5 16.2a5 5 0 0 1 7 0', 'M12 20h.01'],
    keyboard: ['M3 6.5h18v11H3z', 'M6.5 10h.01M10 10h.01M14 10h.01M17.5 10h.01M8 14h8'],
    dialMode: ['M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z', 'M12 12l4-4', 'M12 5.5v1M18.5 12h-1M12 18.5v-1M5.5 12h1'],
    download: ['M12 4v11', 'M7 10.5l5 5 5-5', 'M5 20h14'],
    eye: ['M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z', 'M12 9.2a2.8 2.8 0 1 0 0 5.6a2.8 2.8 0 0 0 0-5.6z'],
    crown: ['M4 18h16', 'M4 15l1.5-8 4.5 4 2-6 2 6 4.5-4L20 15z'],
    archive: ['M3.5 5h17v4h-17z', 'M5 9v10h14V9', 'M10 13h4'],
    swap: ['M7 7h12l-3-3', 'M17 17H5l3 3'],
    calendar: ['M4 6h16v14H4z', 'M4 10h16', 'M8 3.5v4M16 3.5v4'],
    table: ['M4 5h16v14H4z', 'M4 10h16M4 14.5h16M10 5v14'],
    peek: ['M4 5h16v14H4z', 'M13 5v14'],
    undo: ['M9 7L5 11l4 4', 'M5 11h9a5 5 0 0 1 0 10h-2'],
    merge: ['M6 4v5a5 5 0 0 0 5 5h7', 'M15 11l3 3-3 3', 'M6 20v-4'],
    tz: ['M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z', 'M3.5 9h17M3.5 15h17', 'M12 3c-2.5 3-2.5 15 0 18'],
    sparkle: ['M12 3v4M12 17v4M3 12h4M17 12h4', 'M12 8.5l1.2 2.3 2.3 1.2-2.3 1.2L12 15.5l-1.2-2.3L8.5 12l2.3-1.2z'],
    navBack: ['M15.5 5.5L7 12l8.5 6.5z'],
    navHome: ['M12 6.5a5.5 5.5 0 1 0 0 11a5.5 5.5 0 0 0 0-11z'],
    navRecent: ['M7 7h10v10H7z']
  };
  LA.icon = function (name, size) {
    const z = size || 24;
    const svg = LA.s('svg', { viewBox: '0 0 24 24', width: z, height: z, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.7,
      'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true', focusable: 'false', class: 'ic', 'data-icon': name });
    (ICONS[name] || []).forEach((d) => svg.append(LA.s('path', { d })));
    return svg;
  };

  /* 로고: 글자 이름에 의존하지 않는 심볼(새벽 링 + 떠오르는 해). 앱 이름은 사전의 appName에서만 */
  LA.logo = function (size, opts) {
    const z = size || 32;
    const gid = 'lg' + Math.random().toString(36).slice(2, 7);
    return LA.s('svg', { viewBox: '0 0 32 32', width: z, height: z, class: 'logo-mark', 'aria-hidden': opts && opts.label ? null : 'true',
      role: opts && opts.label ? 'img' : null, 'aria-label': opts && opts.label ? opts.label : null, focusable: 'false' },
      LA.s('defs', null, LA.s('linearGradient', { id: gid, x1: '0', y1: '0', x2: '0', y2: '1' },
        LA.s('stop', { offset: '0', 'stop-color': '#0A1130' }), LA.s('stop', { offset: '.62', 'stop-color': '#463C70' }), LA.s('stop', { offset: '1', 'stop-color': '#583A5E' }))),
      LA.s('rect', { width: 32, height: 32, rx: 9, fill: 'url(#' + gid + ')' }),
      LA.s('circle', { cx: 16, cy: 16, r: 9.5, fill: 'none', stroke: '#F6F4FF', 'stroke-opacity': '.62', 'stroke-width': 1.1 }),
      LA.s('path', { d: 'M16 6.5A9.5 9.5 0 0 1 25.5 16', fill: 'none', stroke: '#FFC59A', 'stroke-width': 1.8, 'stroke-linecap': 'round' }),
      LA.s('circle', { cx: 23, cy: 9.5, r: 2.4, fill: '#FFD3B0' }));
  };

  /* ---------- 시간(시연용) ---------- */
  LA.TZ = 'Asia/Seoul'; // 시안의 기기 시간대
  /* 플랜별 한도(PRD 개정 8, 2026-10-23): 무료 값만 확정이고 유료 값·결제 수단은 미정. 제품은 서버가 준 값을 쓴다
     (GET /devices의 alarmDeviceLimit·webRingerLimit·webSessionLimit, 서버 PlanTable이 유일한 위치). 이미 한도를 넘는 계정은 그대로 두고 새 활성화만 막는다 */
  LA.PLAN = { name: 'free', alarmDevices: 3, webRingers: 1, webSessions: 1 };
  /* 지금 계정의 플랜 값. 시연에서만 s.planOverride로 바꾼다(예: 웹 로그인 한도가 울림 한도보다 큰 가상 플랜 — 현재 플랜 표에는 없음) */
  LA.plan = () => (LA.store && LA.store.s && LA.store.s.planOverride) || LA.PLAN;
  LA.clockOffset = 0;   // #at=HH:MM / #date=YYYY-MM-DD 로 시연 시각 고정
  LA.nowMs = () => Date.now() + LA.clockOffset;
  const fmtCache = {};
  LA.zoned = function (tz, ms) {
    const f = fmtCache[tz] || (fmtCache[tz] = new Intl.DateTimeFormat('en-US', { timeZone: tz, hourCycle: 'h23', year: 'numeric', month: 'numeric',
      day: 'numeric', hour: 'numeric', minute: 'numeric', second: 'numeric', weekday: 'short' }));
    const p = {};
    f.formatToParts(new Date(ms)).forEach((x) => { p[x.type] = x.value; });
    const dow = { Sun: 0, Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6 }[p.weekday];
    return { y: +p.year, m: +p.month, d: +p.day, h: +p.hour % 24, mi: +p.minute, s: +p.second, dow };
  };
  /* 시간대의 UTC 오프셋(분) */
  LA.offsetMin = function (tz, ms) {
    const z = LA.zoned(tz, ms);
    return Math.round((Date.UTC(z.y, z.m - 1, z.d, z.h, z.mi, z.s) - Math.floor(ms / 1000) * 1000) / 60000);
  };
  /* 벽시계 → UTC. 6.3-8: 없는 시각(DST 시작)은 간격만큼 뒤로, 두 번 있는 시각(DST 종료)은 먼저 오는 instant 하나 */
  LA.wallToUtc = function (tz, y, m, d, h, mi) {
    const local = Date.UTC(y, m - 1, d, h, mi);
    const oA = LA.offsetMin(tz, local - 14 * 3600000), oB = LA.offsetMin(tz, local + 14 * 3600000);
    const ok = (t) => { const z = LA.zoned(tz, t); return z.h === h && z.mi === mi && z.d === d; };
    const cand = [local - oA * 60000, local - oB * 60000].filter((t, i, arr) => ok(t) && arr.indexOf(t) === i).sort((a, b) => a - b);
    if (cand.length === 2) return { ms: cand[0], kind: 'overlap' };
    if (cand.length === 1) return { ms: cand[0], kind: 'normal' };
    return { ms: local - oA * 60000, kind: 'gap', shiftMin: oB - oA };
  };
  LA.setDemoClock = function (hhmm, ymd) {
    const m = /^(\d{1,2}):?(\d{2})$/.exec(hhmm || '');
    const dm = /^(\d{4})-(\d{2})-(\d{2})$/.exec(ymd || '');
    if (!m && !dm) { LA.clockOffset = 0; return; }
    const z = LA.zoned(LA.TZ, Date.now());
    const hh = m ? +m[1] % 24 : z.h, mi = m ? +m[2] % 60 : z.mi;
    const target = dm ? LA.wallToUtc(LA.TZ, +dm[1], +dm[2], +dm[3], hh, mi).ms : LA.wallToUtc(LA.TZ, z.y, z.m, z.d, hh, mi).ms;
    LA.clockOffset = target - Date.now();
  };
  const pad = (n) => String(n).padStart(2, '0');
  LA.pad = pad;
  LA.hm = (h, m) => pad(h) + ':' + pad(m);

  /* 다음 회차들 {ms, kind, snoozed}. 알람의 고정 IANA 시간대 벽시계 기준(6.3-8), 스누즈 중이면 첫 항목은 재울림 */
  LA.nextOccs = function (a, n) {
    const now = LA.nowMs();
    const out = [];
    if (a.occ && a.occ.state === 'snoozed' && a.occ.until > now) out.push({ ms: a.occ.until, snoozed: true });
    const z = LA.zoned(a.tz, now);
    for (let k = 0; k < 22 && out.length < n; k++) {
      const dt = new Date(Date.UTC(z.y, z.m - 1, z.d + k));
      const dow = dt.getUTCDay();
      if (a.days.length && a.days.indexOf(dow) < 0) continue;
      const r = LA.wallToUtc(a.tz, dt.getUTCFullYear(), dt.getUTCMonth() + 1, dt.getUTCDate(), a.hour, a.minute);
      if (r.ms <= now) continue;
      out.push({ ms: r.ms, kind: r.kind, shiftMin: r.shiftMin });
      if (!a.days.length) break;
    }
    return out;
  };
  LA.nextOcc = (a) => LA.nextOccs(a, 1)[0] || null;
  /* 앞으로 days일 안의 오프셋 변경(DST) — {ms, deltaMin} 또는 null */
  LA.dstChange = function (tz, days) {
    const now = LA.nowMs();
    let prev = LA.offsetMin(tz, now);
    for (let t = now + 3600000; t <= now + (days || 14) * 86400000; t += 3600000) {
      const o = LA.offsetMin(tz, t);
      if (o !== prev) return { ms: t, deltaMin: o - prev };
      prev = o;
    }
    return null;
  };
  /* 하늘 단계: 밤 21–4, 새벽 4–8, 아침(낮) 8–17, 황혼 17–21 */
  LA.phaseOf = function (h) {
    if (h >= 4 && h < 8) return 'dawn';
    if (h >= 8 && h < 17) return 'day';
    if (h >= 17 && h < 21) return 'dusk';
    return 'night';
  };
  /* 항상 어둡게: 시간 표시는 유지하고 하늘만 밤 팔레트로 고정한다. */
  LA.skyOf = (phase) => LA.store && LA.store.s.settings.theme === 'dark' ? 'night' : phase;
  LA.themeOf = (phase) => (phase === 'day' && !(LA.store && LA.store.s.settings.theme === 'dark') ? 'light' : 'dark');

  /* 시드 이름: {ko, en} 객체 또는 문자열(사용자가 입력한 이름은 문자열 그대로, 번역하지 않음) */
  LA.loc = (v) => (v && typeof v === 'object' ? (v[LA.lang] || v.ko) : v || '');

  /* ---------- 상태 ---------- */
  const KEY = 'letsalarm-final-v3'; // v3: 불변 초안 기준·설치/계정 기기 분리. 상태 스키마 5(2026-10-22): 소유권 자동 승계용 가입 시각, 승계 요청·대기 상태 제거. 이전 데모 상태 재사용 금지
  let seq = 0;
  LA.uid = (p) => (p || 'x') + '-' + Date.now().toString(36) + (seq++).toString(36);

  function alarm(o) {
    return Object.assign({
      id: LA.uid('a'), name: '', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], tz: LA.TZ, enabled: true,
      kind: 'personal', groupId: null, participating: true, sound: 'both', snoozeMin: 5,
      dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false,
      owner: 'local', remoteUnconfirmed: false, revision: 1, apply: {},
      consentEpoch: { dismiss: 1, snooze: 1 }, consentSource: { dismiss: 'snapshot', snooze: 'snapshot' }, revoke: null, draftDef: null, draftOnly: false,
      occ: { state: 'idle', count: 0, until: 0 }
    }, o);
  }
  LA.newAlarm = alarm;

  const ME = { ko: '지윤', en: 'Jiyun' };
  LA.ME = ME;
  /* 언어(문자열)와 지역 형식(날짜 표기·주 시작)·시간 형식·시간대는 서로 독립(PRD 4절) */
  function settings() { return { lang: 'ko', region: 'auto', weekStart: 'auto', h12: false, tz: 'Asia/Seoul', theme: 'sky' }; }
  function seedFirst(prev) {
    return {
      v: 5, onboarded: false, hasSavedAlarm: false, loggedIn: false, user: null, online: true, settings: Object.assign(settings(), prev || {}),
      revokeOutbox: [],
      alarms: [], groups: [], invites: [], remoteEffects: [],
      installation: { id: 'd-phone', kind: 'phone', name: 'Pixel 8', os: 'Android 15', receive: true, current: true },
      devices: [],
      history: [], groupOcc: {},
      readiness: { exact: 'ok', notif: 'ask', fullscreen: 'ok', volume: 'ok', battery: 'check', dnd: 'ok' }
    };
  }
  const CAMP_INVITE = {
    id: 'inv-camp', inviter: { ko: '서연', en: 'Seoyeon' }, expiresDays: 6,
    group: { id: 'g-camp', name: { ko: '가을 캠핑', en: 'Autumn camping' }, orb: ['#FFF0C4', '#F2A65A', '#7A3E58'], memberCount: 5 },
    alarms: [
      { id: 'c1', name: { ko: '일출 보러 가기', en: 'Catch the sunrise' }, hour: 5, minute: 40, days: [6] },
      { id: 'c2', name: { ko: '텐트 정리', en: 'Pack the tent' }, hour: 9, minute: 0, days: [0] },
      { id: 'c3', name: { ko: '장보기 출발', en: 'Grocery run' }, hour: 15, minute: 30, days: [6] }
    ]
  };
  LA.CAMP_INVITE = CAMP_INVITE;
  const N = (ko, en) => ({ ko, en: en || ko });

  function seedDemo(prev) {
    const s = seedFirst(prev);
    s.onboarded = true; s.hasSavedAlarm = true; s.loggedIn = true;
    s.user = { id: 'demo-account', name: ME, email: 'ji•••@gmail.com', initial: N('지', 'J') };
    s.readiness = { exact: 'ok', notif: 'ok', fullscreen: 'ok', volume: 'ok', battery: 'check', dnd: 'ok' };
    /* joinedAt = 가입 시각(자동 승계 순서). 그룹 구슬 색은 서버에 0~5 번호로 저장된다(2026-10-22 결정 D2) — 시안은 팔레트 값을 그대로 둔다 */
    const dayAgo = (d) => LA.nowMs() - d * 86400000;
    s.groups = [
      { id: 'g-family', name: N('우리 가족', 'Our family'), orb: ['#FFE3CF', '#F09A8C', '#5A3F8C'], role: 'owner', shareResponse: true,
        members: [
          { id: 'me', name: ME, ini: N('지', 'J'), role: 'owner', share: true, joinedAt: dayAgo(400) },
          { id: 'm1', name: N('엄마', 'Mom'), ini: N('엄', 'M'), role: 'admin', share: true, joinedAt: dayAgo(398) },
          { id: 'm2', name: N('아빠', 'Dad'), ini: N('아', 'D'), role: 'member', share: false, joinedAt: dayAgo(397) },
          { id: 'm3', name: N('민호', 'Minho'), ini: N('민', 'M'), role: 'member', share: true, joinedAt: dayAgo(380) }
        ] },
      { id: 'g-study', name: N('새벽 스터디', 'Dawn study'), orb: ['#E2E8FF', '#8FA2F5', '#3A2F86'], role: 'member', shareResponse: false,
        members: [
          { id: 'me', name: ME, ini: N('지', 'J'), role: 'member', share: false, joinedAt: dayAgo(120) },
          { id: 's1', name: N('하린', 'Harin'), ini: N('하', 'H'), role: 'owner', share: true, joinedAt: dayAgo(200) },
          { id: 's2', name: N('도윤', 'Doyun'), ini: N('도', 'D'), role: 'member', share: true, joinedAt: dayAgo(150) },
          { id: 's3', name: 'Priya', ini: 'P', role: 'member', share: false, joinedAt: dayAgo(100) },
          { id: 's4', name: 'Alex', ini: 'A', role: 'member', share: false, joinedAt: dayAgo(60) },
          { id: 's5', name: N('서준', 'Seojun'), ini: N('서', 'S'), role: 'admin', share: true, joinedAt: dayAgo(180) }
        ] },
      { id: 'g-run', name: N('토요 러닝 크루', 'Saturday run crew'), orb: ['#DDF7EA', '#7CC9B0', '#2C5C7A'], role: 'admin', shareResponse: false,
        members: [
          { id: 'me', name: ME, ini: N('지', 'J'), role: 'admin', share: false, joinedAt: dayAgo(80) },
          { id: 'r1', name: N('태오', 'Taeo'), ini: N('태', 'T'), role: 'owner', share: true, joinedAt: dayAgo(90) },
          { id: 'r2', name: N('수아', 'Sua'), ini: N('수', 'S'), role: 'member', share: false, joinedAt: dayAgo(70) },
          { id: 'r3', name: N('건우', 'Gunwoo'), ini: N('건', 'G'), role: 'member', share: true, joinedAt: dayAgo(60) },
          { id: 'r4', name: N('나래', 'Narae'), ini: N('나', 'N'), role: 'member', share: false, joinedAt: dayAgo(30) }
        ] }
    ];
    s.invites = [JSON.parse(JSON.stringify(CAMP_INVITE))];
    const ok = { 'd-phone': 'applied', 'd-tab': 'applied' };
    s.alarms = [
      alarm({ id: 'a-work', name: N('출근 준비', 'Get ready for work'), hour: 7, minute: 0, days: [1, 2, 3, 4, 5], owner: 'account', revision: 12, apply: Object.assign({}, ok) }),
      alarm({ id: 'a-fam', name: N('가족 아침 식사', 'Family breakfast'), hour: 7, minute: 30, days: [0, 1, 2, 3, 4, 5, 6], kind: 'group', groupId: 'g-family',
        dismissScope: 'group', allowRemoteDismiss: true, owner: 'group', revision: 42, apply: { 'd-phone': 'applied', 'd-tab': 'saved' } }),
      alarm({ id: 'a-study', name: N('스터디 접속', 'Study check-in'), hour: 5, minute: 50, days: [1, 2, 3, 4, 5], kind: 'group', groupId: 'g-study', owner: 'group', revision: 8,
        apply: { 'd-phone': 'applied', 'd-tab': 'queued' } }),
      alarm({ id: 'a-run', name: N('한강 러닝 집합', 'Riverside run meetup'), hour: 6, minute: 30, days: [6], kind: 'group', groupId: 'g-run', snoozeMin: 10, owner: 'group', revision: 5,
        remoteUnconfirmed: true, apply: { 'd-phone': 'applied', 'd-tab': 'failed' } }),
      alarm({ id: 'a-shop', name: N('주말 장보기', 'Weekend groceries'), hour: 10, minute: 0, days: [6], kind: 'group', groupId: 'g-family', participating: false, owner: 'group', revision: 3, apply: Object.assign({}, ok) }),
      alarm({ id: 'a-la', name: N('LA 팀 회의', 'LA team sync'), hour: 8, minute: 0, days: [1, 2, 3, 4], tz: 'America/Los_Angeles', owner: 'account', revision: 4, apply: Object.assign({}, ok) }),
      alarm({ id: 'a-weekend', name: N('주말 늦잠', 'Weekend sleep-in'), hour: 9, minute: 30, days: [0, 6], enabled: false, owner: 'account', revision: 6, apply: Object.assign({}, ok) })
    ];
    s.devices = [
      { id: 'd-phone', kind: 'phone', name: 'Pixel 8', os: 'Android 15', receive: true, rev: 42, current: true, seenMin: 0 },
      { id: 'd-tab', kind: 'tablet', name: 'Galaxy Tab S9', os: 'Android 14', receive: true, rev: 41, seenMin: 180 },
      // 웹 행 이름 “Chrome · Windows”는 웹이 로그인 때 `POST /sessions/web`의 `deviceName`(브라우저·OS 이름, s1-verification 14.9)을 보내 기기 행 이름으로 쓴 뒤의 모습. 그 전 서버 행에는 이름이 없다(플랫폼 이름으로 표시)
      { id: 'd-web', kind: 'web', name: 'Chrome · Windows', os: '', receive: false, rev: null, web: true, seenMin: 1500 }
    ];
    const day = 86400000, now = LA.nowMs();
    const at = (d, h, m) => { const z = LA.zoned(LA.TZ, now - d * day); return LA.wallToUtc(LA.TZ, z.y, z.m, z.d, h, m).ms; };
    s.history = [
      { id: LA.uid('h'), at: at(1, 7, 31), alarmId: 'a-fam', name: N('가족 아침 식사', 'Family breakfast'), kind: 'dismiss', scope: 'group', source: 'device', store: 'account' },
      { id: LA.uid('h'), at: at(1, 7, 6), alarmId: 'a-work', name: N('출근 준비', 'Get ready for work'), kind: 'dismiss', scope: 'self', source: 'device', store: 'account' },
      { id: LA.uid('h'), at: at(1, 7, 5), alarmId: 'a-work', name: N('출근 준비', 'Get ready for work'), kind: 'snooze', n: 1, mins: 5, scope: 'self', source: 'device', store: 'account' },
      { id: LA.uid('h'), at: at(1, 5, 51), alarmId: 'a-study', name: N('스터디 접속', 'Study check-in'), kind: 'applied', by: N('하린', 'Harin'), byShare: true, action: 'dismiss', source: 'account', store: 'account' },
      { id: LA.uid('h'), at: at(2, 7, 40), alarmId: 'a-fam', name: N('가족 아침 식사', 'Family breakfast'), kind: 'timeout', source: 'device', store: 'account' },
      { id: LA.uid('h'), at: at(2, 7, 2), alarmId: 'a-work', name: N('출근 준비', 'Get ready for work'), kind: 'dismiss', scope: 'self', source: 'device', store: 'account' },
      { id: LA.uid('h'), at: at(3, 22, 10), alarmId: null, name: N('1분 시험 울림', '1-minute test'), kind: 'test', ok: true, source: 'device', store: 'local' },
      { id: LA.uid('h'), at: at(3, 6, 30), alarmId: 'a-run', name: N('한강 러닝 집합', 'Riverside run meetup'), kind: 'unknown', source: 'account', store: 'account', device: 'Galaxy Tab S9' }
    ];
    /* 나를 대상으로 서버가 아직 전달하지 못한 원격 명령(RemoteEffect PENDING). 동의를 철회하면 이 기기에서 즉시 무효화한다(FR-025) */
    s.remoteEffects = [{ id: 're-1', alarmId: 'a-fam', type: 'dismiss', status: 'pending', at: now - 2 * 60000 }];
    /* 현재 회차 응답(서버에 있는 그대로 — 비공개 멤버의 응답도 들어 있다). 화면은 공개 멤버만 그리고,
       ‘업데이트’ 시각도 공개 멤버의 변화에서만 계산한다(LA.publicUpdated). */
    const recent = (h, m) => { const t = at(0, h, m); return t < now - 10 * 60000 ? t : at(1, h, m); };
    const fam = recent(7, 30), study = recent(5, 50), run = at(Math.max(1, ((LA.zoned(LA.TZ, now).dow + 1) % 7) || 7), 6, 30);
    const mn = 60000;
    s.groupOcc = {
      'g-family': { alarmId: 'a-fam', occMs: fam, responses: { m1: { kind: 'dismiss', at: fam + mn }, m3: { kind: 'snooze', n: 1, at: fam + 2 * mn }, m2: { kind: 'dismiss', at: fam + 9 * mn }, me: { kind: 'none' } } },
      'g-study': { alarmId: 'a-study', occMs: study, responses: { s1: { kind: 'dismiss', at: study + mn }, s2: { kind: 'applied', by: 's1', at: study + mn }, s5: { kind: 'ringing', at: study }, s3: { kind: 'snooze', n: 2, at: study + 8 * mn } } },
      'g-run': { alarmId: 'a-run', occMs: run, responses: { r1: { kind: 'dismiss', at: run + mn }, r3: { kind: 'none' }, r2: { kind: 'dismiss', at: run + 11 * mn } } }
    };
    return s;
  }

  function load() {
    try {
      const raw = localStorage.getItem(KEY);
      if (raw) { const s = JSON.parse(raw); if (s && s.v === 5) { if (s.hasSavedAlarm == null) s.hasSavedAlarm = !!s.alarms.length; return s; } }
    } catch (e) { /* 저장소를 못 쓰면 메모리만 사용 */ }
    return seedDemo();
  }

  LA.store = {
    s: load(),
    ui: { view: 'app', skyMode: 'auto', route: { name: 'today' }, stack: [], sheet: null, dialog: null, draft: null, ring: null, toast: null,
      filter: 'all', histFilter: 'all', ringLocked: false, ringMulti: false, webPage: 'schedules', webGroup: 'g-family', webTab: 'status', webView: 'table',
      webPeek: null, inviteStep: 'preview', conflictNext: false, timeInput: 'dial', navMode: 'gesture', fscale: 1, noblur: false },
    save() { try { localStorage.setItem(KEY, JSON.stringify(this.s)); } catch (e) { /* noop */ } },
    reset(kind) { const keep = this.s && this.s.settings; this.s = kind === 'first' ? seedFirst(keep) : seedDemo(keep); this.save(); }
  };
  LA.group = (id) => LA.store.s.groups.find((g) => g.id === id);
  LA.alarm = (id) => LA.store.s.alarms.find((a) => a.id === id);
  /* 이 기기에서 울릴 알람: 켜짐 + (개인 또는 참여 중인 그룹) */
  LA.armed = (a) => a.enabled && !a.draftOnly && (a.kind === 'personal' || a.participating);
  LA.readyIssues = () => { const r = LA.store.s.readiness; return Object.keys(r).filter((k) => r[k] !== 'ok'); };
  LA.canEditDef = (a) => a.kind === 'personal' || (function () { const g = LA.group(a.groupId); return !!g && (g.role === 'owner' || g.role === 'admin'); })();
  /* 알람을 받는 기기(웹 제외). 로그인 전·로컬 알람은 이 기기만 */
  LA.alarmDevices = function (a) {
    const st = LA.store.s;
    if (!st.loggedIn || a.owner === 'local') return [st.installation];
    return st.devices.filter((d) => !d.web && d.receive);
  };
  /* 기기 적용 상태(Linear의 상태 아이콘 문법을 시안 A의 궤도 링으로): queued → saved → delivered → applied, failed, off */
  const RANK = { failed: 5, queued: 4, saved: 3, delivered: 2, applied: 1 };
  LA.applyOf = function (a, d) {
    if (a.draftOnly) return 'queued';
    if (!LA.store.s.loggedIn || a.owner === 'local') return 'applied';
    if (a.kind === 'group' && !a.participating) return 'off';
    return (a.apply && a.apply[d.id]) || 'applied';
  };
  LA.applySummary = function (a) {
    let worst = 'applied';
    LA.alarmDevices(a).forEach((d) => { const v = LA.applyOf(a, d); if ((RANK[v] || 0) > (RANK[worst] || 0)) worst = v; });
    return worst;
  };
  /* 그룹 소유권 자동 승계(2026-10-22 사용자 결정 D1): 소유자가 나가거나 계정을 삭제하면 관리자 중 가입 순 → 없으면 멤버 중 가입 순.
     계정 삭제 진행 중(deleting)·장기 미접속(seenDays ≥ LA.INACTIVE_DAYS, 제안값 30일)인 멤버는 자동 대상에서 빠지고, 대상이 없으면 보관.
     실제 판정은 서버(shared OwnershipSuccession)가 하고 화면은 결과(autoSuccessorUserId)만 받는다 — 다른 멤버의 접속 시각은 어디에도 보이지 않는다.
     직접 넘기기·삭제 시 지정은 삭제 진행 중이 아닌 모든 멤버 중에서 고른다(요청·수락 단계 없음, 받은 사람도 바로 다시 넘길 수 있음). */
  LA.INACTIVE_DAYS = 30;
  const ROLE_RANK = { admin: 0, member: 1, owner: 2 };
  LA.ownerCandidates = function (g, leavingId) {
    const out = (leavingId || 'me');
    return g.members.map((m, i) => ({ m, i })).filter((x) => x.m.id !== out && !x.m.deleting)
      .sort((x, y) => (ROLE_RANK[x.m.role] - ROLE_RANK[y.m.role]) || ((x.m.joinedAt != null ? x.m.joinedAt : Infinity) - (y.m.joinedAt != null ? y.m.joinedAt : Infinity)) || (x.i - y.i))
      .map((x) => x.m);
  };
  LA.autoSuccessor = (g, leavingId) => LA.ownerCandidates(g, leavingId).find((m) => (m.seenDays || 0) < LA.INACTIVE_DAYS) || null;
  /* 그룹 회차 ‘업데이트’ 시각: 응답을 공개한 멤버의 변화에서만(비공개 멤버의 활동 시점은 어디에도 쓰지 않는다) */
  LA.publicUpdated = function (g, occ) {
    let t = 0;
    g.members.forEach((m) => {
      const pub = m.id === 'me' ? g.shareResponse : m.share;
      const r = occ.responses[m.id];
      if (pub && r && r.at && r.at > t) t = r.at;
    });
    return t || null;
  };
})();
