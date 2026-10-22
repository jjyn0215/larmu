/* 시안 D 상태(메모리 + localStorage). 실제 계획·회차 계산은 shared가 한다.
   여기의 다음 울림 계산은 화면 시연용 단순 계산(DST 판정 없음). */
(function () {
  const KEY = 'letsalarm-variant-d-motion-v1';
  const uid = () => Math.random().toString(36).slice(2, 9);
  const DAY = 86400000;
  const DOW = ['일', '월', '화', '수', '목', '금', '토'];
  const DOW_FULL = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];
  const ZONES = [
    ['Asia/Seoul', '서울'], ['America/Los_Angeles', '로스앤젤레스'], ['Asia/Kolkata', '콜카타'],
    ['Europe/London', '런던'], ['America/New_York', '뉴욕'], ['Australia/Sydney', '시드니']
  ];

  function alarm(o) {
    return Object.assign({
      id: 'a-' + uid(), name: '', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], tz: 'Asia/Seoul', enabled: true,
      kind: 'personal', groupId: null, participating: true, sound: 'both', snoozeMin: 5,
      dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false,
      sync: 'local', remoteUnconfirmed: false, revision: 1,
      occ: { state: 'idle', snoozeCount: 0, snoozeUntil: null }
    }, o);
  }

  function readiness(first) {
    return first
      ? { exact: 'ok', notif: 'ask', fullscreen: 'ok', volume: 'ok', battery: 'check', dnd: 'ok' }
      : { exact: 'ok', notif: 'ok', fullscreen: 'limited', volume: 'ok', battery: 'check', dnd: 'ok' };
  }

  function invite() {
    return {
      id: 'inv-camp', groupId: 'g-camp', groupName: '가을 캠핑', inviter: '서연', memberCount: 5, expiresDays: 6,
      alarms: [
        { id: 'c1', name: '일출 보러 가기', hour: 5, minute: 40, days: [6] },
        { id: 'c2', name: '텐트 정리', hour: 9, minute: 0, days: [0] },
        { id: 'c3', name: '장보기 출발', hour: 15, minute: 30, days: [6] }
      ]
    };
  }

  function seedFirst() {
    return {
      v: 1, onboarded: false, loggedIn: false, online: true, hour12: false,
      user: null, readiness: readiness(true),
      alarms: [], groups: [], invites: [invite()], devices: [], history: [], groupOcc: {}, webApply: {}
    };
  }

  function seedDemo() {
    const s = seedFirst();
    s.onboarded = true; s.loggedIn = true; s.firstSaveDone = true;
    s.user = { name: '지윤', email: 'ji•••@gmail.com' };
    s.readiness = readiness(false);
    s.groups = [
      { id: 'g-family', name: '우리 가족', role: 'owner', share: true, members: [
        { id: 'me', name: '지윤', me: true, role: 'owner', share: true },
        { id: 'm1', name: '엄마', role: 'admin', share: true },
        { id: 'm2', name: '아빠', role: 'member', share: false },
        { id: 'm3', name: '민호', role: 'member', share: true }] },
      { id: 'g-study', name: '새벽 스터디', role: 'member', share: false, members: [
        { id: 'me', name: '지윤', me: true, role: 'member', share: false },
        { id: 's1', name: '하린', role: 'owner', share: true },
        { id: 's2', name: '도윤', role: 'member', share: true },
        { id: 's3', name: 'Priya', role: 'member', share: false },
        { id: 's4', name: 'Alex', role: 'member', share: false },
        { id: 's5', name: '서준', role: 'admin', share: true }] },
      { id: 'g-run', name: '토요 러닝 크루', role: 'admin', share: false, members: [
        { id: 'me', name: '지윤', me: true, role: 'admin', share: false },
        { id: 'r1', name: '태오', role: 'owner', share: true },
        { id: 'r2', name: '수아', role: 'member', share: false },
        { id: 'r3', name: '건우', role: 'member', share: true },
        { id: 'r4', name: '나래', role: 'member', share: false }] }
    ];
    s.alarms = [
      alarm({ id: 'a-work', name: '출근 준비', hour: 7, minute: 0, sync: 'synced', revision: 12 }),
      alarm({ id: 'a-fam', name: '가족 아침 식사', hour: 7, minute: 30, days: [0, 1, 2, 3, 4, 5, 6], kind: 'group', groupId: 'g-family',
        dismissScope: 'group', allowRemoteDismiss: true, sync: 'synced', revision: 42 }),
      alarm({ id: 'a-study', name: '스터디 접속', hour: 5, minute: 50, kind: 'group', groupId: 'g-study', sync: 'pending', revision: 8 }),
      alarm({ id: 'a-run', name: '한강 러닝 집합', hour: 6, minute: 30, days: [6], kind: 'group', groupId: 'g-run', snoozeMin: 10,
        sync: 'synced', revision: 5, remoteUnconfirmed: true }),
      alarm({ id: 'a-shop', name: '주말 장보기', hour: 10, minute: 0, days: [6], kind: 'group', groupId: 'g-family', participating: false, sync: 'synced', revision: 3 }),
      alarm({ id: 'a-la', name: 'LA 팀 회의', hour: 8, minute: 0, days: [1, 2, 3, 4], tz: 'America/Los_Angeles', sync: 'synced', revision: 4 }),
      alarm({ id: 'a-weekend', name: '주말 늦잠', hour: 9, minute: 30, days: [0, 6], enabled: false, sync: 'synced', revision: 6 })
    ];
    s.devices = [
      { id: 'd-phone', name: 'Pixel 8', os: 'Android 15', receive: true, rev: 42, applied: true, seen: '지금', current: true },
      { id: 'd-tab', name: 'Galaxy Tab S9', os: 'Android 14', receive: true, rev: 41, applied: false, seen: '3시간 전' },
      { id: 'd-web', name: 'Chrome · Windows', os: '웹 브라우저', receive: false, rev: null, applied: null, seen: '어제', web: true }
    ];
    const now = Date.now();
    const at = (d, hh, mm) => { const x = new Date(now - d * DAY); x.setHours(hh, mm, 0, 0); return x.getTime(); };
    s.history = [
      { id: uid(), at: at(1, 7, 31), alarmId: 'a-fam', kind: 'dismiss', scope: 'group', source: 'device' },
      { id: uid(), at: at(1, 7, 6), alarmId: 'a-work', kind: 'dismiss', scope: 'self', source: 'device' },
      { id: uid(), at: at(1, 7, 5), alarmId: 'a-work', kind: 'snooze', n: 1, mins: 5, scope: 'self', source: 'device' },
      { id: uid(), at: at(1, 5, 50), alarmId: 'a-study', kind: 'applied', by: '하린', action: 'dismiss', source: 'account' },
      { id: uid(), at: at(2, 7, 40), alarmId: 'a-fam', kind: 'timeout', source: 'device' },
      { id: uid(), at: at(2, 7, 0), alarmId: 'a-work', kind: 'dismiss', scope: 'self', source: 'device' },
      { id: uid(), at: at(3, 22, 10), alarmId: null, kind: 'test', ok: true, source: 'device' },
      { id: uid(), at: at(3, 6, 30), alarmId: 'a-run', kind: 'unknown', source: 'account', device: 'Galaxy Tab S9' }
    ];
    s.groupOcc = {
      'g-family': { alarmId: 'a-fam', updated: at(0, 7, 34), responses: { m1: { kind: 'dismiss', at: '07:31' }, m3: { kind: 'snooze', n: 1, at: '07:32' } } },
      'g-study': { alarmId: 'a-study', updated: at(1, 5, 53), responses: { s1: { kind: 'dismiss', at: '05:51' }, s2: { kind: 'applied', by: '하린', at: '05:51' }, s5: { kind: 'ringing', at: '05:50' } } },
      'g-run': { alarmId: 'a-run', updated: at(3, 6, 40), responses: { r1: { kind: 'dismiss', at: '06:31' } } }
    };
    return s;
  }

  function load() {
    try {
      const raw = localStorage.getItem(KEY);
      if (raw) { const s = JSON.parse(raw); if (s && s.v === 1) return s; }
    } catch (e) { /* 저장 불가 → 메모리만 */ }
    return seedDemo();
  }

  /* ---------- 시간(시연용) ---------- */
  const fmtCache = {};
  function zoned(tz, date) {
    const f = fmtCache[tz] || (fmtCache[tz] = new Intl.DateTimeFormat('en-US', {
      timeZone: tz, hourCycle: 'h23', year: 'numeric', month: 'numeric', day: 'numeric',
      hour: 'numeric', minute: 'numeric', second: 'numeric', weekday: 'short' }));
    const p = {}; f.formatToParts(date || new Date()).forEach((x) => { p[x.type] = x.value; });
    const map = { Sun: 0, Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6 };
    return { y: +p.year, m: +p.month, d: +p.day, h: +p.hour % 24, mi: +p.minute, s: +p.second, dow: map[p.weekday] };
  }
  function nextOccs(a, count) {
    const n = zoned(a.tz);
    const nowMin = n.h * 60 + n.mi + n.s / 60;
    const target = a.hour * 60 + a.minute;
    const out = [];
    for (let k = 0; k < 15 && out.length < count; k++) {
      const dow = (n.dow + k) % 7;
      if (a.days.length && a.days.indexOf(dow) < 0) continue;
      if (k === 0 && target <= nowMin) continue;
      const dt = new Date(Date.UTC(n.y, n.m - 1, n.d + k));
      out.push({ k, minutes: Math.round(k * 1440 + target - nowMin), m: dt.getUTCMonth() + 1, d: dt.getUTCDate(), dow, hour: a.hour, minute: a.minute,
        at: Date.now() + (k * 1440 + target - nowMin) * 60000 });
    }
    return out;
  }
  function nextOcc(a) {
    if (a.occ && a.occ.state === 'snoozed' && a.occ.snoozeUntil) {
      const z = zoned(a.tz, new Date(a.occ.snoozeUntil));
      return { k: 0, minutes: Math.max(0, Math.round((a.occ.snoozeUntil - Date.now()) / 60000)), m: z.m, d: z.d, dow: z.dow,
        hour: z.h, minute: z.mi, snoozed: true, at: a.occ.snoozeUntil };
    }
    return nextOccs(a, 1)[0];
  }

  const pad = (n) => (n < 10 ? '0' : '') + n;
  const store = {
    s: load(), KEY, uid, DOW, DOW_FULL, ZONES, alarm, seedDemo, seedFirst, zoned, nextOcc, nextOccs, pad,
    save() { try { localStorage.setItem(KEY, JSON.stringify(this.s)); } catch (e) { /* noop */ } },
    reset(kind) { this.s = kind === 'first' ? seedFirst() : seedDemo(); this.save(); },
    armed(a) { return a.enabled && (a.kind === 'personal' || a.participating); },
    group(id) { return this.s.groups.find((g) => g.id === id); },
    alarmById(id) { return this.s.alarms.find((a) => a.id === id); },
    issues() { const r = this.s.readiness; return Object.keys(r).filter((k) => r[k] !== 'ok'); },
    /* 시각 표기: 24시간 기본, 12시간이면 {t:'7:00', ap:'오전'} */
    time(hh, mm) {
      if (!this.s.hour12) return { t: pad(hh) + ':' + pad(mm), ap: '' };
      const h12 = hh % 12 === 0 ? 12 : hh % 12;
      return { t: h12 + ':' + pad(mm), ap: hh < 12 ? '오전' : '오후' };
    },
    timeStr(hh, mm) { const x = this.time(hh, mm); return (x.ap ? x.ap + ' ' : '') + x.t; },
    days(days) {
      const d = days.slice().sort();
      if (!d.length) return '한 번';
      if (d.length === 7) return '매일';
      if (d.join() === '1,2,3,4,5') return '평일';
      if (d.join() === '0,6') return '주말';
      return [1, 2, 3, 4, 5, 6, 0].filter((x) => d.indexOf(x) >= 0).map((x) => DOW[x]).join(' ');
    },
    left(min) {
      if (min < 1) return '곧';
      const hh = Math.floor(min / 60), mm = min % 60;
      if (hh >= 24) { const dd = Math.floor(hh / 24); return dd + '일 ' + (hh % 24) + '시간 후'; }
      return (hh ? hh + '시간 ' : '') + mm + '분 후';
    },
    when(o) {
      if (!o) return '';
      if (o.k === 0) return '오늘';
      if (o.k === 1) return '내일';
      return o.m + '월 ' + o.d + '일 ' + DOW[o.dow] + '요일';
    },
    zoneName(tz) { const z = ZONES.find((x) => x[0] === tz); return z ? z[1] : tz; },
    dateKey(ts) { const d = new Date(ts); return d.getFullYear() + '-' + d.getMonth() + '-' + d.getDate(); },
    clock(ts) { const d = new Date(ts); return this.timeStr(d.getHours(), d.getMinutes()); }
  };
  window.store = store;
})();
