/* 상태·시드·시연용 시간 계산. 실제 계획·회차·DST는 shared 모듈 책임이며, 여기 계산은 화면 시연용 단순 계산이다. */
(function () {
  'use strict';
  const KEY = 'letsalarm-apps-headspace-v1';
  const DAY = ['일', '월', '화', '수', '목', '금', '토'];
  const DAY_FULL = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];

  const groupAlarm = (o) => Object.assign({
    kind: 'group', sound: true, vibrate: true, snoozeMin: 5,
    dismissScope: 'self', snoozeScope: 'self', allowRemoteDismiss: false, allowRemoteSnooze: false,
  }, o);

  function demoSeed() {
    return {
      v: 1,
      loggedIn: true,
      onboarded: true,
      me: { id: 'me', name: '하늘', color: 0 },
      alarms: [
        groupAlarm({ id: 'g1a', groupId: 'g1', h: 6, m: 50, days: [1, 2, 3, 4, 5], name: '스터디 출석 전 기상', emblem: 'book', joined: true,
          dismissScope: 'group', allowRemoteDismiss: true }),
        { id: 'a1', kind: 'personal', h: 7, m: 0, days: [1, 2, 3, 4, 5], name: '평일 기상', emblem: 'sunhill', enabled: true, sound: true, vibrate: true, snoozeMin: 5 },
        groupAlarm({ id: 'g2a', groupId: 'g2', h: 7, m: 30, days: [0, 1, 2, 3, 4, 5, 6], name: '아침 준비', emblem: 'sprout', joined: true, pendingSync: true, snoozeMin: 10 }),
        groupAlarm({ id: 'g1b', groupId: 'g1', h: 7, m: 40, days: [6], name: '토요일 모의고사', emblem: 'window', joined: false }),
        { id: 'a2', kind: 'personal', h: 9, m: 30, days: [0, 6], name: '주말엔 느긋하게', emblem: 'cup', enabled: false, sound: true, vibrate: false, snoozeMin: 10 },
        { id: 'a3', kind: 'personal', h: 13, m: 40, days: [1, 2, 3, 4, 5], name: '점심 뒤 짧은 낮잠', emblem: 'cloud', enabled: true, sound: false, vibrate: true, snoozeMin: 5 },
      ],
      groups: [
        { id: 'g1', name: '아침 스터디', emblem: 'book', role: 'owner', myShare: false, zone: 'Asia/Seoul', updated: '06:58',
          members: [
            { id: 'm1', name: '지민', role: 'admin', color: 1, share: true, consentDismiss: true, status: 'dismissed', at: '06:52' },
            { id: 'm2', name: '도윤', role: 'member', color: 2, share: true, consentDismiss: true, status: 'applied', at: '06:52', by: '지민' },
            { id: 'm3', name: '서연', role: 'member', color: 3, share: false, consentDismiss: false, status: 'snoozed', at: '06:55' },
            { id: 'm4', name: '하준', role: 'member', color: 4, share: true, consentDismiss: false, status: 'snoozed', at: '06:56' },
            { id: 'm7', name: '예린', role: 'member', color: 5, share: false, consentDismiss: true, status: 'waiting' },
          ] },
        { id: 'g2', name: '우리집', emblem: 'sprout', role: 'member', myShare: true, zone: 'Asia/Seoul', updated: '어제 07:41',
          members: [
            { id: 'm5', name: '민서', role: 'owner', color: 5, share: true, consentDismiss: true, status: 'waiting' },
            { id: 'm6', name: '태오', role: 'member', color: 1, share: false, consentDismiss: false, status: 'waiting' },
          ] },
      ],
      invites: [
        { id: 'inv1', group: '새벽 러닝 크루', inviter: '유나', inviterColor: 2, members: 6, emblem: 'road', expires: '6일 뒤 만료', zone: 'Asia/Seoul',
          alarms: [{ id: 'r1', h: 5, m: 40, days: [2, 4], name: '한강 러닝', emblem: 'road' }, { id: 'r2', h: 6, m: 0, days: [6], name: '주말 장거리', emblem: 'sunhill' }] },
      ],
      history: seedHistory(),
      devices: [
        { id: 'd1', name: '이 기기 · Galaxy S24', kind: 'phone', on: true, rev: 'rev 12 적용', seen: '지금' },
        { id: 'd2', name: '태블릿', kind: 'tablet', on: false, rev: 'rev 11 적용', seen: '2일 전' },
        { id: 'd3', name: '웹 브라우저', kind: 'web', on: false, web: true, seen: '1시간 전' },
      ],
      ready: { notif: true, exact: true, fsi: false, battery: true, dnd: true },
      snooze: {},
      tested: false,
    };
  }

  function seedHistory() {
    const d = (offset, hh, mm) => { const t = new Date(); t.setDate(t.getDate() - offset); t.setHours(hh, mm, 0, 0); return t.getTime(); };
    return [
      { id: 'h1', at: d(0, 6, 52), alarmId: 'g1a', name: '스터디 출석 전 기상', emblem: 'book', kind: 'dismiss', scope: 'self', src: '이 기기', occ: '06:50' },
      { id: 'h2', at: d(0, 6, 50), alarmId: 'g1a', name: '스터디 출석 전 기상', emblem: 'book', kind: 'snooze', scope: 'self', src: '이 기기', occ: '06:45' },
      { id: 'h3', at: d(1, 7, 31), alarmId: 'g2a', name: '아침 준비', emblem: 'sprout', kind: 'groupCmd', scope: 'group', src: '민서의 그룹 해제', occ: '07:30' },
      { id: 'h4', at: d(1, 7, 0), alarmId: 'a1', name: '평일 기상', emblem: 'sunhill', kind: 'dismiss', scope: 'self', src: '태블릿', occ: '07:00' },
      { id: 'h5', at: d(2, 7, 10), alarmId: 'a1', name: '평일 기상', emblem: 'sunhill', kind: 'timeout', scope: 'self', src: '이 기기', occ: '07:00' },
      { id: 'h6', at: d(2, 6, 58), alarmId: 'g1a', name: '스터디 출석 전 기상', emblem: 'book', kind: 'unknown', scope: 'self', src: '태블릿', occ: '06:50' },
      { id: 'h7', at: d(3, 7, 2), alarmId: 'a1', name: '평일 기상', emblem: 'sunhill', kind: 'dismiss', scope: 'self', src: '이 기기', occ: '07:00' },
      { id: 'h8', at: d(4, 21, 12), alarmId: 'test', name: '1분 시험 울림', emblem: 'window', kind: 'test', heard: true, scope: 'self', src: '이 기기', occ: '시험' },
    ];
  }

  function firstSeed() {
    const s = demoSeed();
    return Object.assign(s, {
      loggedIn: false, onboarded: false, alarms: [], groups: [], invites: [], history: [], snooze: {}, tested: false,
      devices: [{ id: 'd1', name: '이 기기', kind: 'phone', on: true, rev: '로컬', seen: '지금' }],
      ready: { notif: false, exact: false, fsi: false, battery: true, dnd: true },
    });
  }

  function load() {
    try {
      const raw = localStorage.getItem(KEY);
      if (raw) { const s = JSON.parse(raw); if (s && s.v === 1) return s; }
    } catch (e) { /* file:// 등 저장소 불가 → 메모리만 */ }
    return demoSeed();
  }
  function save(s) { try { localStorage.setItem(KEY, JSON.stringify(s)); } catch (e) { /* 무시 */ } }

  const pad = (n) => String(n).padStart(2, '0');
  const fmt = (h, m) => pad(h) + ':' + pad(m);

  function daysLabel(days) {
    const s = [...days].sort((a, b) => a - b);
    if (s.length === 0) return '한 번';
    if (s.length === 7) return '매일';
    if (s.join() === '1,2,3,4,5') return '평일';
    if (s.join() === '0,6') return '주말';
    return [1, 2, 3, 4, 5, 6, 0].filter((d) => s.includes(d)).map((d) => DAY[d]).join('·');
  }

  /** 다음 울림(시연용: 기기 현지 시간, DST 판정 없음). */
  function nextRing(a, now = new Date()) {
    for (let i = 0; i < 8; i++) {
      const t = new Date(now); t.setDate(now.getDate() + i); t.setHours(a.h, a.m, 0, 0);
      if (t <= now) continue;
      if (a.days.length === 0 || a.days.includes(t.getDay())) return t;
    }
    return null;
  }
  function nextRings(a, n = 3, now = new Date()) {
    const out = []; let from = now;
    for (let i = 0; i < n; i++) { const t = nextRing(a, from); if (!t) break; out.push(t); from = new Date(t.getTime() + 1000); }
    return out;
  }
  function rel(t, now = new Date()) {
    const mins = Math.max(0, Math.round((t - now) / 60000));
    const h = Math.floor(mins / 60), m = mins % 60;
    if (h >= 24) return Math.floor(h / 24) + '일 ' + (h % 24) + '시간';
    if (h === 0) return m + '분';
    return h + '시간 ' + m + '분';
  }
  function dayWord(t, now = new Date()) {
    const a = new Date(now); a.setHours(0, 0, 0, 0);
    const b = new Date(t); b.setHours(0, 0, 0, 0);
    const diff = Math.round((b - a) / 86400000);
    const base = diff === 0 ? '오늘' : diff === 1 ? '내일' : diff === -1 ? '어제' : (t.getMonth() + 1) + '월 ' + t.getDate() + '일';
    return base + ' (' + DAY[t.getDay()] + ')';
  }
  function greeting(now = new Date()) {
    const h = now.getHours();
    if (h >= 5 && h < 11) return '좋은 아침이에요';
    if (h >= 11 && h < 17) return '좋은 오후예요';
    if (h >= 17 && h < 22) return '편안한 저녁이에요';
    return '고요한 밤이에요';
  }
  function period(h) {
    if (h >= 4 && h < 11) return 'morning';
    if (h >= 11 && h < 17) return 'day';
    return 'night';
  }
  const PERIOD_LABEL = { morning: '새벽·아침', day: '낮', night: '저녁·밤' };

  /** 이 기기에서 울리는 상태인가(개인=켜짐, 그룹=내 참여). */
  const active = (a) => (a.kind === 'personal' ? a.enabled : a.joined);

  window.Store = { KEY, DAY, DAY_FULL, demoSeed, firstSeed, load, save, pad, fmt, daysLabel, nextRing, nextRings, rel, dayWord, greeting, period, PERIOD_LABEL, active };
})();
