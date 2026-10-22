/* 시안 C 상태·시드 데이터·시연용 시간 계산.
   실제 계획·회차 계산은 shared가 한다. 여기의 다음 울림 계산은 화면 시연용 단순 계산이다(DST 경계 판정 없음). */
(function () {
  'use strict';

  const KEY = 'letsalarm-variant-c-motion-v1'; // 원본 시안 C와 상태를 섞지 않도록 별도 키
  const TEX = (n) => 'assets/textures/' + n + '.jpg';
  const uid = () => Math.random().toString(36).slice(2, 9);

  /* 그룹 고유 단색. 흰 글자 대비 6.5:1 이상(README 표). */
  const COLORS = {
    persimmon: '#AD3A14',
    raspberry: '#9B2F55',
    cobalt: '#2D3FB8',
    forest: '#1E6447',
    plum: '#6E2C5E'
  };
  const BRAND = COLORS.persimmon;
  const DOW = ['일', '월', '화', '수', '목', '금', '토'];
  const DOW_FULL = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];
  const ZONES = [
    ['Asia/Seoul', '서울'], ['America/Los_Angeles', '로스앤젤레스'], ['Asia/Kolkata', '콜카타'],
    ['Europe/London', '런던'], ['America/New_York', '뉴욕'], ['Australia/Sydney', '시드니']
  ];
  const SNOOZE_TOTAL = 3;
  const REMOTE_SNOOZE_MAX = 2;
  const RING_LIMIT_SEC = 600;

  function alarm(o) {
    return Object.assign({
      id: 'a-' + uid(), name: '', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], tz: 'Asia/Seoul', enabled: true,
      kind: 'personal', groupId: null, participating: true, sound: 'both', snoozeMin: 5,
      dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false,
      sync: 'local', remoteUnconfirmed: false,
      occ: { state: 'idle', snoozeCount: 0, snoozeUntil: null }
    }, o);
  }

  /* 멤버: share = 응답 공개(기본 OFF), rd/rs = 원격 해제/스누즈 수신 허용(시연용 값) */
  function member(id, name, ini, role, share, rd, rs, hue) {
    return { id, name, ini, role, share: !!share, rd: !!rd, rs: !!rs, hue };
  }

  function seedFirstRun() {
    return {
      v: 1, onboarded: false, loggedIn: false, age16: false, online: true,
      me: null, tz: 'Asia/Seoul',
      readiness: { exact: 'ok', notif: 'ask', fullscreen: 'ok', volume: 'ok', battery: 'check' },
      alarms: [], groups: [], invites: [], history: [], groupOcc: {}, devices: []
    };
  }

  function seedDemo() {
    const s = seedFirstRun();
    s.onboarded = true; s.loggedIn = true; s.age16 = true;
    s.me = { name: '지윤', ini: '지' };
    s.readiness = { exact: 'ok', notif: 'ok', fullscreen: 'ok', volume: 'ok', battery: 'check' };
    s.groups = [
      { id: 'g-family', name: '우리 가족', color: COLORS.raspberry, tex: TEX('wc-carnival'), role: 'owner', shareResponse: true,
        members: [
          member('me', '지윤', '지', 'owner', true, true, false, 18),
          member('m1', '엄마', '엄', 'admin', true, true, true, 32),
          member('m2', '아빠', '아', 'member', false, true, false, 200),
          member('m3', '민지', '민', 'member', true, false, true, 280)
        ] },
      { id: 'g-study', name: '새벽 스터디', color: COLORS.cobalt, tex: TEX('fog-railway'), role: 'member', shareResponse: false,
        members: [
          member('me', '지윤', '지', 'member', false, false, false, 18),
          member('s1', '하린', '하', 'owner', true, true, false, 220),
          member('s2', '도윤', '도', 'member', true, true, false, 150),
          member('s3', 'Priya', 'P', 'member', false, false, false, 330),
          member('s4', 'Alex', 'A', 'member', false, false, false, 60),
          member('s5', '서준', '서', 'admin', true, false, false, 100)
        ] },
      { id: 'g-run', name: '토요 러닝 크루', color: COLORS.forest, tex: TEX('wc-green'), role: 'admin', shareResponse: false,
        members: [
          member('me', '지윤', '지', 'admin', false, false, false, 18),
          member('r1', '태오', '태', 'owner', true, false, false, 120),
          member('r2', '수아', '수', 'member', false, false, false, 300),
          member('r3', '건우', '건', 'member', true, false, false, 40),
          member('r4', '나래', '나', 'member', false, false, false, 260)
        ] }
    ];
    s.invites = [
      { id: 'inv-camp', inviter: '서연', expiresDays: 6,
        group: { id: 'g-camp', name: '가을 캠핑', color: COLORS.plum, tex: TEX('wc-ember'), memberCount: 5,
          members: [
            member('c1', '서연', '서', 'owner', true, false, false, 300),
            member('c2', '현우', '현', 'member', true, false, false, 190),
            member('c3', '유나', '유', 'member', false, false, false, 20),
            member('c4', '지호', '지', 'member', false, false, false, 90)
          ] },
        alarms: [
          { id: 'c-a1', name: '일출 보러 가기', hour: 5, minute: 40, days: [6] },
          { id: 'c-a2', name: '텐트 정리', hour: 9, minute: 0, days: [0] },
          { id: 'c-a3', name: '장보기 출발', hour: 15, minute: 30, days: [6] }
        ] }
    ];
    s.alarms = [
      alarm({ id: 'a-work', name: '출근 준비', hour: 7, minute: 0, days: [1, 2, 3, 4, 5], sync: 'synced' }),
      alarm({ id: 'a-fam', name: '가족 아침 식사', hour: 7, minute: 30, days: [0, 1, 2, 3, 4, 5, 6], kind: 'group', groupId: 'g-family',
        dismissScope: 'group', allowRemoteDismiss: true, sync: 'synced' }),
      alarm({ id: 'a-study', name: '스터디 접속', hour: 5, minute: 50, days: [1, 2, 3, 4, 5], kind: 'group', groupId: 'g-study', sync: 'pending' }),
      alarm({ id: 'a-run', name: '한강 러닝 집합', hour: 6, minute: 30, days: [6], kind: 'group', groupId: 'g-run',
        snoozeMin: 10, sync: 'synced', remoteUnconfirmed: true }),
      alarm({ id: 'a-shop', name: '주말 장보기', hour: 10, minute: 0, days: [6], kind: 'group', groupId: 'g-family',
        participating: false, sync: 'synced' }),
      alarm({ id: 'a-la', name: 'LA 팀 회의', hour: 8, minute: 0, days: [1, 2, 3, 4], tz: 'America/Los_Angeles', sync: 'synced' }),
      alarm({ id: 'a-weekend', name: '주말 늦잠', hour: 9, minute: 30, days: [0, 6], enabled: false, sync: 'synced' })
    ];
    s.devices = [
      { id: 'd-phone', name: 'Pixel 8', kind: 'phone', receive: true, applied: true, current: true, seen: '지금' },
      { id: 'd-tab', name: 'Galaxy Tab S9', kind: 'tablet', receive: true, applied: false, seen: '3시간 전' },
      { id: 'd-web', name: 'Chrome · Windows', kind: 'web', receive: false, applied: null, seen: '어제', web: true }
    ];
    const day = 86400000;
    const at = (d, hh, mm) => { const x = new Date(Date.now() - d * day); x.setHours(hh, mm, 0, 0); return x.getTime(); };
    const H = (o) => Object.assign({ id: uid(), source: 'this' }, o);
    s.history = [
      H({ at: at(1, 7, 31), alarmId: 'a-fam', name: '가족 아침 식사', kind: 'dismiss', scope: 'group' }),
      H({ at: at(1, 7, 6), alarmId: 'a-work', name: '출근 준비', kind: 'dismiss', scope: 'self' }),
      H({ at: at(1, 7, 5), alarmId: 'a-work', name: '출근 준비', kind: 'snooze', n: 1, mins: 5, scope: 'self' }),
      H({ at: at(1, 5, 51), alarmId: 'a-study', name: '스터디 접속', kind: 'applied', by: '하린', action: 'dismiss', source: 'account' }),
      H({ at: at(2, 7, 40), alarmId: 'a-fam', name: '가족 아침 식사', kind: 'timeout' }),
      H({ at: at(2, 7, 2), alarmId: 'a-work', name: '출근 준비', kind: 'dismiss', scope: 'device' }),
      H({ at: at(3, 6, 30), alarmId: 'a-run', name: '한강 러닝 집합', kind: 'unknown', source: 'account', device: 'Galaxy Tab S9' }),
      H({ at: at(3, 22, 10), alarmId: null, name: '시험 울림', kind: 'test', ok: true })
    ];
    /* 그룹 현재 회차 응답. 공개(share) 멤버만 화면에 나온다. */
    s.groupOcc = {
      'g-family': { alarmId: 'a-fam', updated: '7:34', responses: {
        m1: { kind: 'dismiss', at: '7:31' }, m3: { kind: 'snooze', n: 1, at: '7:32' }, m2: { kind: 'dismiss', at: '7:33' }, me: { kind: 'none' } } },
      'g-study': { alarmId: 'a-study', updated: '5:53', responses: {
        s1: { kind: 'dismiss', at: '5:51' }, s2: { kind: 'applied', action: 'dismiss', by: '하린', at: '5:51' }, s5: { kind: 'ringing', at: '5:50' } } },
      'g-run': { alarmId: 'a-run', updated: '6:40', responses: { r1: { kind: 'dismiss', at: '6:31' }, r3: { kind: 'none' } } }
    };
    return s;
  }

  function load() {
    try {
      const raw = localStorage.getItem(KEY);
      if (raw) { const s = JSON.parse(raw); if (s && s.v === 1) return s; }
    } catch (e) { /* 저장소를 못 쓰면 메모리만 */ }
    return seedDemo();
  }

  /* ---------- 시간(시연용) ---------- */
  const fmtCache = {};
  function zoned(tz, date) {
    const f = fmtCache[tz] || (fmtCache[tz] = new Intl.DateTimeFormat('en-US', {
      timeZone: tz, hourCycle: 'h23', year: 'numeric', month: 'numeric', day: 'numeric',
      hour: 'numeric', minute: 'numeric', second: 'numeric', weekday: 'short' }));
    const p = {};
    f.formatToParts(date || new Date()).forEach((x) => { p[x.type] = x.value; });
    const dow = { Sun: 0, Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6 }[p.weekday];
    return { y: +p.year, m: +p.month, d: +p.day, h: +p.hour % 24, mi: +p.minute, s: +p.second, dow };
  }

  /* 다음 울림 {mins, y, m, d, dow, h, mi, snoozed}. tz 벽시계 기준. */
  function nextOcc(a) {
    if (a.occ && a.occ.state === 'snoozed' && a.occ.snoozeUntil) {
      const z = zoned(a.tz, new Date(a.occ.snoozeUntil));
      return { mins: Math.max(0, Math.round((a.occ.snoozeUntil - Date.now()) / 60000)), y: z.y, m: z.m, d: z.d, dow: z.dow, h: z.h, mi: z.mi, snoozed: true };
    }
    const n = zoned(a.tz);
    const nowMin = n.h * 60 + n.mi + n.s / 60;
    const target = a.hour * 60 + a.minute;
    for (let k = 0; k < 8; k++) {
      const dow = (n.dow + k) % 7;
      if (a.days.length && a.days.indexOf(dow) < 0) continue;
      if (k === 0 && target <= nowMin) continue;
      const dt = new Date(Date.UTC(n.y, n.m - 1, n.d + k));
      return { mins: Math.round(k * 1440 + target - nowMin), y: dt.getUTCFullYear(), m: dt.getUTCMonth() + 1, d: dt.getUTCDate(), dow, h: a.hour, mi: a.minute };
    }
    return null;
  }

  const pad = (n) => (n < 10 ? '0' : '') + n;
  const fmtT = (h, m) => h + ':' + pad(m);
  function nowHM() { const d = new Date(); return fmtT(d.getHours(), d.getMinutes()); }

  function relDur(mins) {
    if (mins < 1) return '곧';
    const d = Math.floor(mins / 1440), h = Math.floor((mins % 1440) / 60), m = mins % 60;
    if (d >= 1) return d + '일 ' + (h ? h + '시간 ' : '') + '후';
    if (h >= 1) return h + '시간 ' + (m ? m + '분 ' : '') + '후';
    return m + '분 후';
  }

  /* 사용자 시간대 기준 "오늘/내일/10월 20일 월요일" */
  function dayWord(o, tz) {
    const n = zoned(tz || 'Asia/Seoul');
    const a = Date.UTC(o.y, o.m - 1, o.d), b = Date.UTC(n.y, n.m - 1, n.d);
    const diff = Math.round((a - b) / 86400000);
    if (diff === 0) return '오늘';
    if (diff === 1) return '내일';
    return o.m + '월 ' + o.d + '일 ' + DOW_FULL[o.dow];
  }

  function daysLabel(days) {
    const s = days.slice().sort().join(',');
    if (!days.length) return '한 번';
    if (s === '0,1,2,3,4,5,6') return '매일';
    if (s === '1,2,3,4,5') return '평일';
    if (s === '0,6') return '주말';
    return days.slice().sort((x, y) => ((x + 6) % 7) - ((y + 6) % 7)).map((d) => DOW[d]).join('·');
  }

  function zoneName(tz) { const z = ZONES.find((x) => x[0] === tz); return z ? z[1] : tz; }

  const store = {
    KEY, COLORS, BRAND, DOW, DOW_FULL, ZONES, SNOOZE_TOTAL, REMOTE_SNOOZE_MAX, RING_LIMIT_SEC, TEX,
    s: load(),
    save() { try { localStorage.setItem(KEY, JSON.stringify(this.s)); } catch (e) { /* noop */ } },
    reset(kind) { this.s = kind === 'first' ? seedFirstRun() : seedDemo(); this.save(); },
    seedDemo, seedFirstRun, uid, alarm, member, zoned, nextOcc, fmtT, nowHM, pad, relDur, dayWord, daysLabel, zoneName,
    group(id) { return this.s.groups.find((g) => g.id === id) || null; },
    alarmById(id) { return this.s.alarms.find((a) => a.id === id) || null; },
    /* 이 기기에서 울릴 알람: 켜짐 + (개인 또는 참여 중인 그룹) */
    armed(a) { return a.enabled && (a.kind === 'personal' || a.participating); },
    nextOverall() {
      let best = null;
      this.s.alarms.filter((a) => this.armed(a)).forEach((a) => {
        const o = nextOcc(a);
        if (o && (!best || o.mins < best.o.mins)) best = { a, o };
      });
      return best;
    },
    readyIssues() { const r = this.s.readiness; return Object.keys(r).filter((k) => r[k] !== 'ok'); }
  };

  window.LA = store;
})();
