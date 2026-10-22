/* 시안 상태(메모리 + localStorage). 실제 앱의 계획/회차 계산은 shared가 하며,
   여기의 다음 울림 계산은 화면 시연용 단순 계산이다(DST 경계 판정 없음). */
(function () {
  const KEY = 'letsalarm-design-v1';
  const PHOTO = (n) => 'assets/photos/' + n + '.jpg';

  function uid() { return Math.random().toString(36).slice(2, 9); }

  const ZONES = ['Asia/Seoul', 'America/Los_Angeles', 'Asia/Kolkata', 'Europe/London', 'America/New_York', 'Australia/Sydney'];

  function seedReadiness(first) {
    return first
      ? { exact: 'ok', notif: 'ask', fullscreen: 'ok', volume: 'ok', battery: 'check', dnd: 'ok' }
      : { exact: 'ok', notif: 'ok', fullscreen: 'limited', volume: 'ok', battery: 'check', dnd: 'ok' };
  }

  function baseAlarm(o) {
    return Object.assign({
      id: 'a-' + uid(), name: '', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], tz: 'Asia/Seoul', enabled: true,
      kind: 'personal', groupId: null, participating: true, sound: 'both', snoozeMin: 5,
      dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false,
      owner: 'local', sync: 'local', remoteUnconfirmed: false, revision: 1,
      occ: { state: 'idle', snoozeCount: 0, snoozeUntil: null }
    }, o);
  }

  function seedFirstRun() {
    return {
      v: 1, onboarded: false, loggedIn: false, age16: false, online: true,
      user: null,
      settings: { hourCycle: '24', tz: 'Asia/Seoul', region: 'KR' },
      alarms: [], groups: [], invites: [], devices: [], history: [],
      readiness: seedReadiness(true),
      webRoute: { page: 'schedules', groupId: null, editId: null }
    };
  }

  function seedDemo() {
    const s = seedFirstRun();
    s.onboarded = true; s.loggedIn = true; s.age16 = true;
    s.user = { name: '지윤', nameEn: 'Jiyun', email: 'ji•••@gmail.com', initial: '지', initialEn: 'J' };
    s.readiness = seedReadiness(false);
    s.groups = [
      { id: 'g-family', name: ['우리 가족', 'Our family'], photo: PHOTO('breakfast-table'), role: 'owner', shareResponse: true,
        members: [
          { id: 'me', name: ['지윤 (나)', 'Jiyun (me)'], ini: ['지', 'J'], role: 'owner', share: true },
          { id: 'm1', name: ['엄마', 'Mom'], ini: ['엄', 'M'], role: 'admin', share: true },
          { id: 'm2', name: ['아빠', 'Dad'], ini: ['아', 'D'], role: 'member', share: false },
          { id: 'm3', name: ['민호', 'Minho'], ini: ['민', 'M'], role: 'member', share: true }
        ] },
      { id: 'g-study', name: ['새벽 스터디', 'Dawn study club'], photo: PHOTO('study-notebook'), role: 'member', shareResponse: false,
        members: [
          { id: 'me', name: ['지윤 (나)', 'Jiyun (me)'], ini: ['지', 'J'], role: 'member', share: false },
          { id: 's1', name: ['하린', 'Harin'], ini: ['하', 'H'], role: 'owner', share: true },
          { id: 's2', name: ['도윤', 'Doyun'], ini: ['도', 'D'], role: 'member', share: true },
          { id: 's3', name: ['Priya', 'Priya'], ini: ['P', 'P'], role: 'member', share: false },
          { id: 's4', name: ['Alex', 'Alex'], ini: ['A', 'A'], role: 'member', share: false },
          { id: 's5', name: ['서준', 'Seojun'], ini: ['서', 'S'], role: 'admin', share: true }
        ] },
      { id: 'g-run', name: ['토요 러닝 크루', 'Saturday run crew'], photo: PHOTO('runner-bridge'), role: 'admin', shareResponse: false,
        members: [
          { id: 'me', name: ['지윤 (나)', 'Jiyun (me)'], ini: ['지', 'J'], role: 'admin', share: false },
          { id: 'r1', name: ['태오', 'Theo'], ini: ['태', 'T'], role: 'owner', share: true },
          { id: 'r2', name: ['수아', 'Sua'], ini: ['수', 'S'], role: 'member', share: false },
          { id: 'r3', name: ['건우', 'Gunwoo'], ini: ['건', 'G'], role: 'member', share: true },
          { id: 'r4', name: ['나래', 'Narae'], ini: ['나', 'N'], role: 'member', share: false }
        ] }
    ];
    s.invites = [
      { id: 'inv-camp', group: { id: 'g-camp', name: ['가을 캠핑', 'Autumn camping'], photo: PHOTO('tent-sunrise'), memberCount: 5 },
        inviter: ['서연', 'Seoyeon'], expires: 6,
        alarms: [
          { id: 'c1', name: ['일출 보러 가기', 'Catch the sunrise'], hour: 5, minute: 40, days: [6] },
          { id: 'c2', name: ['텐트 정리', 'Pack up the tent'], hour: 9, minute: 0, days: [0] },
          { id: 'c3', name: ['장보기 출발', 'Grocery run'], hour: 15, minute: 30, days: [6] }
        ] }
    ];
    s.alarms = [
      baseAlarm({ id: 'a-work', name: '출근 준비', nameEn: 'Get ready for work', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], owner: 'account', sync: 'synced', revision: 12 }),
      baseAlarm({ id: 'a-fam', name: '가족 아침 식사', nameEn: 'Family breakfast', hour: 7, minute: 30, days: [0, 1, 2, 3, 4, 5, 6], kind: 'group', groupId: 'g-family',
        dismissScope: 'group', allowRemoteDismiss: true, owner: 'group', sync: 'synced', revision: 42 }),
      baseAlarm({ id: 'a-study', name: '스터디 접속', nameEn: 'Join study call', hour: 5, minute: 50, days: [1, 2, 3, 4, 5], kind: 'group', groupId: 'g-study',
        owner: 'group', sync: 'pending', revision: 8 }),
      baseAlarm({ id: 'a-run', name: '한강 러닝 집합', nameEn: 'Riverside run meetup', hour: 6, minute: 30, days: [6], kind: 'group', groupId: 'g-run',
        snoozeMin: 10, owner: 'group', sync: 'synced', revision: 5, remoteUnconfirmed: true }),
      baseAlarm({ id: 'a-shop', name: '주말 장보기', nameEn: 'Weekend groceries', hour: 10, minute: 0, days: [6], kind: 'group', groupId: 'g-family',
        participating: false, owner: 'group', sync: 'synced', revision: 3 }),
      baseAlarm({ id: 'a-la', name: 'LA 팀 회의', nameEn: 'LA team sync', hour: 8, minute: 0, days: [1, 2, 3, 4], tz: 'America/Los_Angeles', owner: 'account', sync: 'synced', revision: 4 }),
      baseAlarm({ id: 'a-weekend', name: '주말 늦잠', nameEn: 'Weekend sleep-in', hour: 9, minute: 30, days: [0, 6], enabled: false, owner: 'account', sync: 'synced', revision: 6 })
    ];
    s.devices = [
      { id: 'd-phone', kind: 'phone', name: 'Pixel 8', os: 'Android 15', receive: true, rev: 42, applied: true, seen: 0, current: true },
      { id: 'd-tab', kind: 'tablet', name: 'Galaxy Tab S9', os: 'Android 14', receive: true, rev: 41, applied: false, seen: 180 },
      { id: 'd-web', kind: 'web', name: 'Chrome · Windows', os: '', receive: false, rev: null, applied: null, seen: 1440, web: true }
    ];
    // 기록: 최근 3일
    const day = 86400000; const now = Date.now();
    const at = (d, h, m) => { const x = new Date(now - d * day); x.setHours(h, m, 0, 0); return x.getTime(); };
    s.history = [
      { id: uid(), at: at(1, 7, 31), alarmId: 'a-fam', kind: 'dismiss', scope: 'group', source: 'local' },
      { id: uid(), at: at(1, 7, 5), alarmId: 'a-work', kind: 'snooze', snoozeN: 1, mins: 5, source: 'local' },
      { id: uid(), at: at(1, 7, 6), alarmId: 'a-work', kind: 'dismiss', scope: 'self', source: 'local' },
      { id: uid(), at: at(1, 5, 50), alarmId: 'a-study', kind: 'applied', by: ['하린', 'Harin'], action: 'dismiss', source: 'account' },
      { id: uid(), at: at(2, 7, 40), alarmId: 'a-fam', kind: 'timeout', source: 'local' },
      { id: uid(), at: at(2, 7, 0), alarmId: 'a-work', kind: 'dismiss', scope: 'self', source: 'local' },
      { id: uid(), at: at(3, 6, 30), alarmId: 'a-run', kind: 'unknown', source: 'account', device: 'Galaxy Tab S9' },
      { id: uid(), at: at(3, 22, 10), alarmId: null, kind: 'test', ok: true, source: 'local' }
    ];
    // 그룹 현재 회차 응답(공개 허용 멤버만 노출)
    s.groupOcc = {
      'g-family': { alarmId: 'a-fam', updated: at(0, 7, 34), responses: { m1: { kind: 'dismiss', self: true, at: '07:31' }, m3: { kind: 'snooze', self: true, n: 1, at: '07:32' }, me: { kind: 'none' } } },
      'g-study': { alarmId: 'a-study', updated: at(1, 5, 53), responses: { s1: { kind: 'dismiss', self: true, at: '05:51' }, s2: { kind: 'applied', by: ['하린', 'Harin'], at: '05:51' }, s5: { kind: 'ringing', at: '05:50' } } },
      'g-run': { alarmId: 'a-run', updated: at(3, 6, 40), responses: { r1: { kind: 'dismiss', self: true, at: '06:31' }, r3: { kind: 'none' } } }
    };
    return s;
  }

  function load() {
    try {
      const raw = localStorage.getItem(KEY);
      if (raw) { const s = JSON.parse(raw); if (s && s.v === 1) return s; }
    } catch (e) { /* 저장소 불가 시 메모리만 */ }
    return seedFirstRun();
  }

  const store = {
    s: load(),
    ui: { view: 'mobile', theme: 'light', lang: 'ko', textScale: 1, rtl: false, route: null, stack: [], sheet: null, sysdialog: null, toasts: [], ringLocked: false, ringMulti: false, editDraft: null, testCountdown: null, webDrawer: null },
    save() { try { localStorage.setItem(KEY, JSON.stringify(this.s)); } catch (e) { /* noop */ } },
    reset(kind) { this.s = kind === 'demo' ? seedDemo() : seedFirstRun(); this.save(); },
    seedDemo, seedFirstRun, baseAlarm, uid, ZONES, PHOTO
  };

  /* ---------- 시간 계산(시연용) ---------- */
  const partsCache = {};
  function zonedNow(tz, date) {
    const d = date || new Date();
    const f = partsCache[tz] || (partsCache[tz] = new Intl.DateTimeFormat('en-US', { timeZone: tz, hourCycle: 'h23', year: 'numeric', month: 'numeric', day: 'numeric', hour: 'numeric', minute: 'numeric', second: 'numeric', weekday: 'short' }));
    const p = {}; f.formatToParts(d).forEach((x) => { p[x.type] = x.value; });
    const dowMap = { Sun: 0, Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6 };
    return { y: +p.year, m: +p.month, d: +p.day, h: +p.hour % 24, mi: +p.minute, s: +p.second, dow: dowMap[p.weekday] };
  }
  /* 알람의 다음 울림: {minutes, y, m, d, dow, hour, minute} — tz 벽시계 기준 */
  function nextOcc(a, skip) {
    if (a.occ && a.occ.state === 'snoozed' && a.occ.snoozeUntil && !skip) {
      const mins = Math.max(0, Math.round((a.occ.snoozeUntil - Date.now()) / 60000));
      const z = zonedNow(a.tz, new Date(a.occ.snoozeUntil));
      return { minutes: mins, y: z.y, m: z.m, d: z.d, dow: z.dow, hour: z.h, minute: z.mi, snoozed: true };
    }
    const n = zonedNow(a.tz);
    const nowMin = n.h * 60 + n.mi + n.s / 60;
    const target = a.hour * 60 + a.minute;
    const res = [];
    for (let k = 0; k < 15 && res.length < (skip || 1); k++) {
      const dow = (n.dow + k) % 7;
      if (a.days.length && a.days.indexOf(dow) < 0) continue;
      if (k === 0 && target <= nowMin) continue;
      const dt = new Date(Date.UTC(n.y, n.m - 1, n.d + k));
      res.push({ minutes: Math.round(k * 1440 + target - nowMin), y: dt.getUTCFullYear(), m: dt.getUTCMonth() + 1, d: dt.getUTCDate(), dow, hour: a.hour, minute: a.minute });
    }
    return skip ? res : res[0];
  }
  function prevOcc(a) {
    const n = zonedNow(a.tz);
    const nowMin = n.h * 60 + n.mi;
    const target = a.hour * 60 + a.minute;
    for (let k = 0; k < 8; k++) {
      const dow = ((n.dow - k) % 7 + 7) % 7;
      if (a.days.length && a.days.indexOf(dow) < 0) continue;
      if (k === 0 && target > nowMin) continue;
      const dt = new Date(Date.UTC(n.y, n.m - 1, n.d - k));
      return { k, y: dt.getUTCFullYear(), m: dt.getUTCMonth() + 1, d: dt.getUTCDate(), dow };
    }
    return null;
  }
  store.zonedNow = zonedNow; store.nextOcc = nextOcc; store.prevOcc = prevOcc;

  /* 이 기기에서 울릴 알람(활성 + 개인 또는 참여 중인 그룹) */
  store.armed = function (a) { return a.enabled && (a.kind === 'personal' || a.participating); };
  store.group = function (id) { return store.s.groups.find((g) => g.id === id); };
  store.alarm = function (id) { return store.s.alarms.find((a) => a.id === id); };
  store.readyIssues = function () {
    const r = store.s.readiness; return Object.keys(r).filter((k) => r[k] !== 'ok');
  };

  window.store = store;
})();
