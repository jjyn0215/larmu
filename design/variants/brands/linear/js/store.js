/* 시안 상태(메모리 + localStorage `letsalarm-brand-linear-v1`).
   실제 계획·회차 계산은 shared가 한다. 여기의 다음 울림은 화면 시연용 단순 계산(DST 판정 없음),
   기기 적용 진행(저장 대기 → 서버 저장 → 전달됨 → 적용됨)은 타이머로 흉내 낸 것이다. */
'use strict';

const Store = (() => {
  const KEY = 'letsalarm-brand-linear-v1';
  const uid = () => Math.random().toString(36).slice(2, 9);
  const DOW = ['일', '월', '화', '수', '목', '금', '토'];
  const DOW_FULL = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];
  const ZONES = [
    ['Asia/Seoul', '서울'], ['America/Los_Angeles', '로스앤젤레스'], ['Asia/Kolkata', '콜카타'],
    ['Europe/London', '런던'], ['America/New_York', '뉴욕'], ['Australia/Sydney', '시드니']
  ];
  const zoneName = (tz) => (ZONES.find((z) => z[0] === tz) || [tz, tz])[1];

  function alarm(o) {
    return Object.assign({
      id: 'a-' + uid(), name: '', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], tz: 'Asia/Seoul', enabled: true,
      kind: 'personal', groupId: null, participating: false, sound: 'both', snoozeMin: 5,
      dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false,
      rev: 1, apply: {}, remoteUnconfirmed: false, created: Date.now(),
      occ: { state: 'idle', snoozeCount: 0, snoozeUntil: null }
    }, o);
  }

  function first() {
    return {
      v: 1, onboarded: false, loggedIn: false, age16: false, online: true, h12: false,
      user: null, alarms: [], groups: [], invites: [demoInvite()], devices: [
        { id: 'd-phone', kind: 'phone', name: '이 기기', model: 'Pixel 8', os: 'Android 15', receive: true, current: true, seen: 0 }
      ],
      history: [], groupOcc: {}, readiness: { exact: 'ok', notif: 'ask', fullscreen: 'ok', volume: 'ok', battery: 'ask', dnd: 'ok' },
      lastTest: null, readyChecked: false
    };
  }
  function demoInvite() {
    return {
      id: 'inv-camp', group: { id: 'g-camp', name: '가을 캠핑', tone: 3, memberCount: 5 }, inviter: '서연', expires: 6, unread: true,
      alarms: [
        { id: 'c1', name: '일출 보러 가기', hour: 5, minute: 40, days: [6] },
        { id: 'c2', name: '텐트 정리', hour: 9, minute: 0, days: [0] },
        { id: 'c3', name: '장보기 출발', hour: 15, minute: 30, days: [6] }
      ]
    };
  }

  function demo() {
    const s = first();
    s.onboarded = true; s.loggedIn = true; s.age16 = true; s.readyChecked = true;
    s.user = { name: '지윤', initial: '지', email: 'ji•••@gmail.com' };
    s.readiness = { exact: 'ok', notif: 'ok', fullscreen: 'limited', volume: 'ok', battery: 'problem', dnd: 'ok' };
    s.devices = [
      { id: 'd-phone', kind: 'phone', name: '이 기기', model: 'Pixel 8', os: 'Android 15', receive: true, current: true, seen: 0 },
      { id: 'd-tab', kind: 'tablet', name: '거실 태블릿', model: 'Galaxy Tab S9', os: 'Android 14', receive: true, seen: 3 },
      { id: 'd-web', kind: 'web', name: '이 브라우저', model: 'Chrome · Windows', os: '', receive: false, web: true, seen: 0 }
    ];
    s.groups = [
      { id: 'g-family', name: '우리 가족', tone: 1, role: 'owner', shareResponse: true, members: [
        { id: 'me', name: '지윤', ini: '지', role: 'owner', share: true, me: true },
        { id: 'm1', name: '엄마', ini: '엄', role: 'admin', share: true },
        { id: 'm2', name: '아빠', ini: '아', role: 'member', share: false },
        { id: 'm3', name: '민호', ini: '민', role: 'member', share: true }
      ] },
      { id: 'g-study', name: '새벽 스터디', tone: 2, role: 'member', shareResponse: false, members: [
        { id: 'me', name: '지윤', ini: '지', role: 'member', share: false, me: true },
        { id: 's1', name: '하린', ini: '하', role: 'owner', share: true },
        { id: 's2', name: '도윤', ini: '도', role: 'member', share: true },
        { id: 's3', name: 'Priya', ini: 'P', role: 'member', share: false },
        { id: 's5', name: '서준', ini: '서', role: 'admin', share: true }
      ] }
    ];
    const both = (st1, st2, r1, r2) => ({ 'd-phone': { st: st1, rev: r1 }, 'd-tab': { st: st2, rev: r2 == null ? r1 : r2 } });
    s.alarms = [
      alarm({ id: 'a-work', name: '출근 준비', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], rev: 12, apply: both('applied', 'sent', 12) }),
      alarm({ id: 'a-fam', name: '가족 아침 식사', hour: 7, minute: 30, days: [0, 1, 2, 3, 4, 5, 6], kind: 'group', groupId: 'g-family', participating: true,
        dismissScope: 'group', allowRemoteDismiss: true, rev: 42, apply: both('applied', 'applied', 42) }),
      alarm({ id: 'a-study', name: '스터디 접속', hour: 5, minute: 50, days: [1, 2, 3, 4, 5], kind: 'group', groupId: 'g-study', participating: true,
        rev: 8, apply: both('applied', 'failed', 8, 7) }),
      alarm({ id: 'a-la', name: 'LA 팀 회의', hour: 8, minute: 0, days: [1, 2, 3, 4], tz: 'America/Los_Angeles', rev: 4, apply: both('applied', 'applied', 4), remoteUnconfirmed: false }),
      alarm({ id: 'a-shop', name: '주말 장보기', hour: 10, minute: 0, days: [6], kind: 'group', groupId: 'g-family', participating: false, rev: 3, apply: both('off', 'off', 3) }),
      alarm({ id: 'a-weekend', name: '주말 늦잠', hour: 9, minute: 30, days: [0, 6], enabled: false, rev: 6, apply: both('off', 'off', 6) })
    ];
    const day = 86400000; const now = Date.now();
    const at = (d, hh, mm) => { const x = new Date(now - d * day); x.setHours(hh, mm, 0, 0); return x.getTime(); };
    s.history = [
      { id: uid(), at: at(1, 7, 31), alarmId: 'a-fam', kind: 'dismiss', scope: 'group', source: 'device' },
      { id: uid(), at: at(1, 7, 6), alarmId: 'a-work', kind: 'dismiss', scope: 'self', source: 'device' },
      { id: uid(), at: at(1, 7, 0), alarmId: 'a-work', kind: 'snooze', n: 1, mins: 5, scope: 'self', source: 'device' },
      { id: uid(), at: at(1, 5, 51), alarmId: 'a-study', kind: 'applied', by: '하린', action: 'dismiss', source: 'account' },
      { id: uid(), at: at(2, 7, 40), alarmId: 'a-fam', kind: 'timeout', source: 'device' },
      { id: uid(), at: at(2, 7, 2), alarmId: 'a-work', kind: 'dismiss', scope: 'self', source: 'device' },
      { id: uid(), at: at(3, 5, 50), alarmId: 'a-study', kind: 'unknown', source: 'account', device: '거실 태블릿' },
      { id: uid(), at: at(3, 22, 10), alarmId: null, kind: 'test', ok: true, source: 'device' }
    ];
    s.groupOcc = {
      'g-family': { alarmId: 'a-fam', updated: now - 40000, responses: { m1: { kind: 'dismiss', at: '07:31' }, m3: { kind: 'snooze', n: 1, at: '07:32' }, me: { kind: 'none' } } },
      'g-study': { alarmId: 'a-study', updated: now - 95000, responses: { s1: { kind: 'dismiss', at: '05:51' }, s2: { kind: 'applied', at: '05:51' }, s5: { kind: 'ringing', at: '05:50' } } }
    };
    s.lastTest = { at: at(3, 22, 10), ok: true };
    return s;
  }

  function load() {
    try { const raw = localStorage.getItem(KEY); if (raw) { const s = JSON.parse(raw); if (s && s.v === 1) return s; } } catch (e) { /* 메모리만 */ }
    return demo();
  }

  const store = {
    s: load(),
    save() { try { localStorage.setItem(KEY, JSON.stringify(this.s)); } catch (e) { /* noop */ } },
    reset(kind) { this.s = kind === 'first' ? first() : demo(); this.save(); },
    alarm, uid, DOW, DOW_FULL, ZONES, zoneName
  };

  /* ---------- 시간(시연용) ---------- */
  const fmtCache = {};
  function zonedNow(tz, date) {
    const d = date || new Date();
    const f = fmtCache[tz] || (fmtCache[tz] = new Intl.DateTimeFormat('en-US', { timeZone: tz, hourCycle: 'h23', year: 'numeric', month: 'numeric', day: 'numeric', hour: 'numeric', minute: 'numeric', second: 'numeric', weekday: 'short' }));
    const p = {}; f.formatToParts(d).forEach((x) => { p[x.type] = x.value; });
    const dow = { Sun: 0, Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6 }[p.weekday];
    return { y: +p.year, m: +p.month, d: +p.day, h: +p.hour % 24, mi: +p.minute, s: +p.second, dow };
  }
  function nextOccs(a, count) {
    const n = zonedNow(a.tz);
    const nowMin = n.h * 60 + n.mi + n.s / 60;
    const target = a.hour * 60 + a.minute;
    const res = [];
    for (let k = 0; k < 15 && res.length < (count || 1); k++) {
      const dow = (n.dow + k) % 7;
      if (a.days.length && a.days.indexOf(dow) < 0) continue;
      if (k === 0 && target <= nowMin) continue;
      const dt = new Date(Date.UTC(n.y, n.m - 1, n.d + k));
      res.push({ minutes: Math.round(k * 1440 + target - nowMin), k, m: dt.getUTCMonth() + 1, d: dt.getUTCDate(), dow, hour: a.hour, minute: a.minute });
      if (!a.days.length) break;
    }
    return res;
  }
  function nextOcc(a) {
    if (a.occ.state === 'snoozed' && a.occ.snoozeUntil) {
      const mins = Math.max(0, (a.occ.snoozeUntil - Date.now()) / 60000);
      const z = zonedNow(a.tz, new Date(a.occ.snoozeUntil));
      return { minutes: Math.ceil(mins), m: z.m, d: z.d, dow: z.dow, hour: z.h, minute: z.mi, snoozed: true, k: 0 };
    }
    return nextOccs(a, 1)[0];
  }
  /* 내 기본 시간대(서울)로 환산 */
  function inMyZone(a, occ) {
    if (a.tz === 'Asia/Seoul') return null;
    const when = new Date(Date.now() + occ.minutes * 60000);
    const z = zonedNow('Asia/Seoul', when);
    return { hour: z.h, minute: z.mi, dow: z.dow, m: z.m, d: z.d };
  }

  store.zonedNow = zonedNow; store.nextOccs = nextOccs; store.nextOcc = nextOcc; store.inMyZone = inMyZone;

  store.pad = (n) => String(n).padStart(2, '0');
  store.time = (hh, mm) => {
    if (store.s.h12) { const ap = hh < 12 ? '오전' : '오후'; const x = hh % 12 === 0 ? 12 : hh % 12; return ap + ' ' + x + ':' + store.pad(mm); }
    return store.pad(hh) + ':' + store.pad(mm);
  };
  store.days = (days) => {
    const d = days.slice().sort();
    if (!d.length) return '한 번';
    if (d.length === 7) return '매일';
    if (d.join() === '1,2,3,4,5') return '평일';
    if (d.join() === '0,6') return '주말';
    return d.map((x) => DOW[x]).join(' ');
  };
  store.left = (mins) => {
    const m = Math.max(0, Math.round(mins));
    const dd = Math.floor(m / 1440), hh = Math.floor((m % 1440) / 60), mm = m % 60;
    if (dd) return dd + '일 ' + hh + '시간 후';
    if (hh) return hh + '시간 ' + mm + '분 후';
    return mm + '분 후';
  };
  store.ago = (ms) => {
    const sec = Math.max(0, Math.round((Date.now() - ms) / 1000));
    if (sec < 10) return '방금';
    if (sec < 60) return sec + '초 전';
    if (sec < 3600) return Math.round(sec / 60) + '분 전';
    if (sec < 86400) return Math.round(sec / 3600) + '시간 전';
    return Math.round(sec / 86400) + '일 전';
  };
  store.when = (o) => (o.k === 0 ? '오늘' : o.k === 1 ? '내일' : o.m + '월 ' + o.d + '일 (' + DOW[o.dow] + ')');

  /* ---------- 파생 ---------- */
  store.group = (id) => store.s.groups.find((g) => g.id === id);
  store.alarmById = (id) => store.s.alarms.find((a) => a.id === id);
  store.armed = (a) => a.enabled && (a.kind === 'personal' || a.participating);
  store.receivers = () => store.s.devices.filter((d) => d.receive && !d.web && (store.s.loggedIn || d.current));
  store.canEditSchedule = (a) => a.kind === 'personal' || ['owner', 'admin'].includes((store.group(a.groupId) || {}).role);
  store.devState = (a, devId) => {
    if (!store.armed(a)) return 'off';
    const r = a.apply[devId];
    if (!store.s.loggedIn) return r && r.st === 'queued' ? 'queued' : 'local';
    return r ? r.st : 'queued';
  };
  /* 알람 전체 적용 상태: 실패 > 대기 > 서버 저장 > 전달됨 > 적용됨 */
  store.applyState = (a) => {
    if (!store.armed(a)) return 'off';
    const devs = store.receivers();
    if (!devs.length) return 'queued';
    const sts = devs.map((d) => store.devState(a, d.id));
    if (!store.s.loggedIn) return sts[0];
    for (const k of ['failed', 'queued', 'saved', 'sent']) if (sts.includes(k)) return k;
    return 'applied';
  };
  store.applyCount = (a) => {
    const devs = store.receivers();
    return { done: devs.filter((d) => ['applied', 'local'].includes(store.devState(a, d.id))).length, total: devs.length };
  };
  store.readyIssues = () => Object.keys(store.s.readiness).filter((k) => store.s.readiness[k] !== 'ok');
  store.nextArmed = () => {
    const list = store.s.alarms.filter(store.armed).map((a) => ({ a, o: store.nextOcc(a) })).filter((x) => x.o);
    list.sort((x, y) => x.o.minutes - y.o.minutes);
    return list[0] || null;
  };

  return store;
})();
