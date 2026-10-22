/* Let's alarm — 시안 A 모션판 "Dawn motion": DOM 도우미·아이콘·시간·상태(원본 a-dawn과 같고 저장 키만 다름).
   실제 계획·회차 계산은 shared가 한다. 여기의 다음 울림 계산은 화면 시연용 단순 계산이다(DST 판정 없음).
   사용자 입력은 항상 textContent로만 넣는다(innerHTML 미사용). */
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
  /* h('button', {class, text, onclick, 'aria-label'...}, ...children) */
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
        else if (k === 'checked' || k === 'disabled') el[k] = !!v;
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

  /* 직접 그린 라인 아이콘(24 그리드). 상표·외부 아이콘 미사용 */
  const ICONS = {
    plus: ['M12 5v14M5 12h14'],
    close: ['M6 6l12 12M18 6L6 18'],
    back: ['M15 5l-7 7 7 7'],
    chev: ['M9 5l7 7-7 7'],
    check: ['M5 12.5l4.5 4.5L19 7'],
    minus: ['M5 12h14'],
    sun: ['M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z', 'M12 2.5v2M12 19.5v2M4.6 4.6L6 6M18 18l1.4 1.4M2.5 12h2M19.5 12h2M4.6 19.4L6 18M18 6l1.4-1.4'],
    moon: ['M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z'],
    sunrise: ['M3 19h18', 'M6 19a6 6 0 0 1 12 0', 'M12 4.5v4M4.9 10.9l1.4 1.4M19.1 10.9l-1.4 1.4'],
    users: ['M9 11a3.5 3.5 0 1 0 0-7a3.5 3.5 0 0 0 0 7z', 'M2.5 20a6.5 6.5 0 0 1 13 0', 'M16 4.3a3.5 3.5 0 0 1 0 6.4', 'M18 14.3a6.5 6.5 0 0 1 3.5 5.7'],
    history: ['M12 7.5V12l3 2', 'M3.6 12a8.4 8.4 0 1 0 2.5-6', 'M3 4v4.2h4.2'],
    shield: ['M12 3l7 3v5.5c0 4.3-3 7.8-7 9.5-4-1.7-7-5.2-7-9.5V6z', 'M9 12l2 2 4-4'],
    bell: ['M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15z', 'M10 20.5a2 2 0 0 0 4 0'],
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
    wifi: ['M2 9a15 15 0 0 1 20 0', 'M5 12.6a10 10 0 0 1 14 0', 'M8.5 16.2a5 5 0 0 1 7 0', 'M12 20h.01']
  };
  LA.icon = function (name, size) {
    const z = size || 24;
    const svg = LA.s('svg', { viewBox: '0 0 24 24', width: z, height: z, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.7,
      'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true', focusable: 'false', class: 'ic' });
    (ICONS[name] || []).forEach((d) => svg.append(LA.s('path', { d })));
    return svg;
  };

  /* ---------- 시간(시연용) ---------- */
  LA.TZ = 'Asia/Seoul'; // 시안의 기기 시간대
  LA.clockOffset = 0;   // #at=HH:MM 로 시연 시각 고정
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
  LA.setDemoClock = function (hhmm) {
    const m = /^(\d{1,2}):?(\d{2})$/.exec(hhmm || '');
    if (!m) { LA.clockOffset = 0; return; }
    const z = LA.zoned(LA.TZ, Date.now());
    const cur = z.h * 60 + z.mi + z.s / 60;
    const want = (+m[1] % 24) * 60 + (+m[2] % 60);
    LA.clockOffset = Math.round((want - cur) * 60000);
  };
  const pad = (n) => String(n).padStart(2, '0');
  LA.pad = pad;
  LA.hm = (h, m) => pad(h) + ':' + pad(m);
  LA.DOW = ['일', '월', '화', '수', '목', '금', '토'];
  LA.DOW_FULL = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];
  LA.spokenTime = (h, m) => (h < 12 ? '오전 ' : '오후 ') + ((h % 12) || 12) + '시 ' + m + '분';
  LA.daysLabel = function (days) {
    const d = days.slice().sort();
    if (!d.length) return '한 번';
    if (d.length === 7) return '매일';
    if (d.join() === '1,2,3,4,5') return '평일';
    if (d.join() === '0,6') return '주말';
    return d.map((x) => LA.DOW[x]).join('·');
  };
  /* 다음 회차들(ms). 스누즈 중이면 첫 항목은 스누즈 재울림 */
  LA.nextOccs = function (a, n) {
    const now = LA.nowMs();
    const out = [];
    if (a.occ && a.occ.state === 'snoozed' && a.occ.until > now) out.push({ ms: a.occ.until, snoozed: true });
    const z = LA.zoned(a.tz, now);
    const nowMin = z.h * 60 + z.mi + z.s / 60;
    const target = a.hour * 60 + a.minute;
    for (let k = 0; k < 16 && out.length < n; k++) {
      const dow = (z.dow + k) % 7;
      if (a.days.length && a.days.indexOf(dow) < 0) continue;
      if (k === 0 && target <= nowMin) continue;
      out.push({ ms: Math.round(now + (k * 1440 + target - nowMin) * 60000) });
      if (!a.days.length) break;
    }
    return out;
  };
  LA.nextOcc = (a) => LA.nextOccs(a, 1)[0] || null;
  LA.remainLabel = function (ms) {
    const mins = Math.max(0, Math.round((ms - LA.nowMs()) / 60000));
    if (mins < 1) return '곧';
    if (mins < 60) return mins + '분 후';
    const d = Math.floor(mins / 1440), h = Math.floor((mins % 1440) / 60), m = mins % 60;
    if (d >= 1) return d + '일 ' + (h ? h + '시간 ' : '') + '후';
    return h + '시간' + (m ? ' ' + m + '분' : '') + ' 후';
  };
  LA.dateLabel = function (ms) {
    const z = LA.zoned(LA.TZ, ms), n = LA.zoned(LA.TZ, LA.nowMs());
    const day = (o) => Date.UTC(o.y, o.m - 1, o.d) / 86400000;
    const diff = day(z) - day(n);
    if (diff === 0) return '오늘';
    if (diff === 1) return '내일';
    if (diff === -1) return '어제';
    return z.m + '월 ' + z.d + '일 ' + LA.DOW_FULL[z.dow];
  };
  LA.shortDate = function (ms) {
    const l = LA.dateLabel(ms);
    if (l === '오늘' || l === '내일' || l === '어제') return l;
    const z = LA.zoned(LA.TZ, ms);
    return z.m + '/' + z.d + ' (' + LA.DOW[z.dow] + ')';
  };
  LA.localHM = function (ms) { const z = LA.zoned(LA.TZ, ms); return LA.hm(z.h, z.mi); };
  /* 하늘 단계: 밤 21–4, 새벽 4–8, 아침(낮) 8–17, 황혼 17–21 */
  LA.phaseOf = function (h) {
    if (h >= 4 && h < 8) return 'dawn';
    if (h >= 8 && h < 17) return 'day';
    if (h >= 17 && h < 21) return 'dusk';
    return 'night';
  };
  LA.PHASE_NAME = { dawn: '새벽', day: '아침', dusk: '황혼', night: '밤' };
  LA.PHASE_DESC = { dawn: '새벽 하늘 · 해 뜨기 전', day: '아침 하늘 · 해가 뜬 뒤', dusk: '황혼 하늘 · 해 질 무렵', night: '밤하늘 · 잠든 시간' };
  LA.themeOf = (phase) => (phase === 'day' ? 'light' : 'dark');
  LA.ZONE_NAME = { 'Asia/Seoul': '서울', 'America/Los_Angeles': 'LA' };

  /* ---------- 상태 ---------- */
  const KEY = 'letsalarm-variant-a-dawn-motion-v1'; // 원본 시안 A와 저장 키를 나눔
  let seq = 0;
  LA.uid = (p) => (p || 'x') + '-' + Date.now().toString(36) + (seq++).toString(36);

  function alarm(o) {
    return Object.assign({
      id: LA.uid('a'), name: '', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], tz: LA.TZ, enabled: true,
      kind: 'personal', groupId: null, participating: true, sound: 'both', snoozeMin: 5,
      dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false,
      owner: 'local', sync: 'local', remoteUnconfirmed: false, revision: 1,
      occ: { state: 'idle', count: 0, until: 0 }
    }, o);
  }
  LA.newAlarm = alarm;

  function seedFirst() {
    return {
      v: 1, onboarded: false, loggedIn: false, user: null, online: true,
      alarms: [], groups: [], invites: [], devices: [{ id: 'd-phone', kind: 'phone', name: 'Pixel 8', os: 'Android 15', receive: true, rev: null, applied: true, current: true }],
      history: [], groupOcc: {},
      readiness: { exact: 'ok', notif: 'ask', fullscreen: 'ok', volume: 'ok', battery: 'check', dnd: 'ok' }
    };
  }
  const CAMP_INVITE = {
    id: 'inv-camp', inviter: '서연', expiresDays: 6,
    group: { id: 'g-camp', name: '가을 캠핑', orb: ['#FFF0C4', '#F2A65A', '#7A3E58'], memberCount: 5 },
    alarms: [
      { id: 'c1', name: '일출 보러 가기', hour: 5, minute: 40, days: [6] },
      { id: 'c2', name: '텐트 정리', hour: 9, minute: 0, days: [0] },
      { id: 'c3', name: '장보기 출발', hour: 15, minute: 30, days: [6] }
    ]
  };
  LA.CAMP_INVITE = CAMP_INVITE;

  function seedDemo() {
    const s = seedFirst();
    s.onboarded = true; s.loggedIn = true;
    s.user = { name: '지윤', email: 'ji•••@gmail.com', initial: '지' };
    s.readiness = { exact: 'ok', notif: 'ok', fullscreen: 'ok', volume: 'ok', battery: 'check', dnd: 'ok' };
    s.groups = [
      { id: 'g-family', name: '우리 가족', orb: ['#FFE3CF', '#F09A8C', '#5A3F8C'], role: 'owner', shareResponse: true,
        members: [
          { id: 'me', name: '지윤 (나)', ini: '지', role: 'owner', share: true },
          { id: 'm1', name: '엄마', ini: '엄', role: 'admin', share: true },
          { id: 'm2', name: '아빠', ini: '아', role: 'member', share: false },
          { id: 'm3', name: '민호', ini: '민', role: 'member', share: true }
        ] },
      { id: 'g-study', name: '새벽 스터디', orb: ['#E2E8FF', '#8FA2F5', '#3A2F86'], role: 'member', shareResponse: false,
        members: [
          { id: 'me', name: '지윤 (나)', ini: '지', role: 'member', share: false },
          { id: 's1', name: '하린', ini: '하', role: 'owner', share: true },
          { id: 's2', name: '도윤', ini: '도', role: 'member', share: true },
          { id: 's3', name: 'Priya', ini: 'P', role: 'member', share: false },
          { id: 's4', name: 'Alex', ini: 'A', role: 'member', share: false },
          { id: 's5', name: '서준', ini: '서', role: 'admin', share: true }
        ] },
      { id: 'g-run', name: '토요 러닝 크루', orb: ['#DDF7EA', '#7CC9B0', '#2C5C7A'], role: 'admin', shareResponse: false,
        members: [
          { id: 'me', name: '지윤 (나)', ini: '지', role: 'admin', share: false },
          { id: 'r1', name: '태오', ini: '태', role: 'owner', share: true },
          { id: 'r2', name: '수아', ini: '수', role: 'member', share: false },
          { id: 'r3', name: '건우', ini: '건', role: 'member', share: true },
          { id: 'r4', name: '나래', ini: '나', role: 'member', share: false }
        ] }
    ];
    s.invites = [JSON.parse(JSON.stringify(CAMP_INVITE))];
    s.alarms = [
      alarm({ id: 'a-work', name: '출근 준비', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], owner: 'account', sync: 'synced', revision: 12 }),
      alarm({ id: 'a-fam', name: '가족 아침 식사', hour: 7, minute: 30, days: [0, 1, 2, 3, 4, 5, 6], kind: 'group', groupId: 'g-family',
        dismissScope: 'group', allowRemoteDismiss: true, owner: 'group', sync: 'synced', revision: 42 }),
      alarm({ id: 'a-study', name: '스터디 접속', hour: 5, minute: 50, days: [1, 2, 3, 4, 5], kind: 'group', groupId: 'g-study', owner: 'group', sync: 'pending', revision: 8 }),
      alarm({ id: 'a-run', name: '한강 러닝 집합', hour: 6, minute: 30, days: [6], kind: 'group', groupId: 'g-run', snoozeMin: 10, owner: 'group', sync: 'synced', revision: 5, remoteUnconfirmed: true }),
      alarm({ id: 'a-shop', name: '주말 장보기', hour: 10, minute: 0, days: [6], kind: 'group', groupId: 'g-family', participating: false, owner: 'group', sync: 'synced', revision: 3 }),
      alarm({ id: 'a-la', name: 'LA 팀 회의', hour: 8, minute: 0, days: [1, 2, 3, 4], tz: 'America/Los_Angeles', owner: 'account', sync: 'synced', revision: 4 }),
      alarm({ id: 'a-weekend', name: '주말 늦잠', hour: 9, minute: 30, days: [0, 6], enabled: false, owner: 'account', sync: 'synced', revision: 6 })
    ];
    s.devices = [
      { id: 'd-phone', kind: 'phone', name: 'Pixel 8', os: 'Android 15', receive: true, rev: 42, applied: true, current: true, seen: '지금' },
      { id: 'd-tab', kind: 'tablet', name: 'Galaxy Tab S9', os: 'Android 14', receive: true, rev: 41, applied: false, seen: '3시간 전' },
      { id: 'd-web', kind: 'web', name: 'Chrome · Windows', os: '', receive: false, rev: null, applied: null, web: true, seen: '어제' }
    ];
    const day = 86400000, now = LA.nowMs();
    const at = (d, h, m) => { const z = LA.zoned(LA.TZ, now - d * day); return now - d * day - ((z.h * 60 + z.mi) - (h * 60 + m)) * 60000 - z.s * 1000; };
    s.history = [
      { id: LA.uid('h'), at: at(1, 7, 31), alarmId: 'a-fam', name: '가족 아침 식사', kind: 'dismiss', scope: 'group', source: 'device' },
      { id: LA.uid('h'), at: at(1, 7, 6), alarmId: 'a-work', name: '출근 준비', kind: 'dismiss', scope: 'self', source: 'device' },
      { id: LA.uid('h'), at: at(1, 7, 5), alarmId: 'a-work', name: '출근 준비', kind: 'snooze', n: 1, mins: 5, scope: 'self', source: 'device' },
      { id: LA.uid('h'), at: at(1, 5, 51), alarmId: 'a-study', name: '스터디 접속', kind: 'applied', by: '하린', action: 'dismiss', source: 'account' },
      { id: LA.uid('h'), at: at(2, 7, 40), alarmId: 'a-fam', name: '가족 아침 식사', kind: 'timeout', source: 'device' },
      { id: LA.uid('h'), at: at(2, 7, 2), alarmId: 'a-work', name: '출근 준비', kind: 'dismiss', scope: 'self', source: 'device' },
      { id: LA.uid('h'), at: at(3, 22, 10), alarmId: null, name: '1분 시험 울림', kind: 'test', ok: true, source: 'device' },
      { id: LA.uid('h'), at: at(3, 6, 30), alarmId: 'a-run', name: '한강 러닝 집합', kind: 'unknown', source: 'account', device: 'Galaxy Tab S9' }
    ];
    s.groupOcc = {
      'g-family': { alarmId: 'a-fam', label: '오늘 07:30 회차', updated: '07:34', responses: { m1: { kind: 'dismiss', at: '07:31' }, m3: { kind: 'snooze', n: 1, at: '07:32' }, me: { kind: 'none' } } },
      'g-study': { alarmId: 'a-study', label: '어제 05:50 회차', updated: '05:53', responses: { s1: { kind: 'dismiss', at: '05:51' }, s2: { kind: 'applied', by: '하린', at: '05:51' }, s5: { kind: 'ringing', at: '05:50' } } },
      'g-run': { alarmId: 'a-run', label: '지난 토요일 06:30 회차', updated: '06:40', responses: { r1: { kind: 'dismiss', at: '06:31' }, r3: { kind: 'none' } } }
    };
    return s;
  }

  function load() {
    try {
      const raw = localStorage.getItem(KEY);
      if (raw) { const s = JSON.parse(raw); if (s && s.v === 1) return s; }
    } catch (e) { /* 저장소를 못 쓰면 메모리만 사용 */ }
    return seedDemo();
  }

  LA.store = {
    s: load(),
    ui: { view: 'app', skyMode: 'auto', route: { name: 'today' }, stack: [], sheet: null, draft: null, ring: null, toast: null,
      filter: 'all', histFilter: 'all', ringLocked: false, ringMulti: false, webPage: 'schedules', webGroup: 'g-family', webDrawer: null, inviteStep: 'preview' },
    save() { try { localStorage.setItem(KEY, JSON.stringify(this.s)); } catch (e) { /* noop */ } },
    reset(kind) { this.s = kind === 'first' ? seedFirst() : seedDemo(); this.save(); }
  };
  LA.group = (id) => LA.store.s.groups.find((g) => g.id === id);
  LA.alarm = (id) => LA.store.s.alarms.find((a) => a.id === id);
  /* 이 기기에서 울릴 알람: 켜짐 + (개인 또는 참여 중인 그룹) */
  LA.armed = (a) => a.enabled && (a.kind === 'personal' || a.participating);
  LA.readyIssues = () => { const r = LA.store.s.readiness; return Object.keys(r).filter((k) => r[k] !== 'ok'); };
  LA.canEditDef = (a) => a.kind === 'personal' || (function () { const g = LA.group(a.groupId); return !!g && (g.role === 'owner' || g.role === 'admin'); })();
})();
