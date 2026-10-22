/* 상태·시드·시연용 시각 계산. 실제 계획·회차·DST 계산은 shared 도메인이 한다(이 시안은 단순 계산). */
'use strict';

const STORE_KEY = 'letsalarm-brand-google-v1';
const DAY_KO = ['일', '월', '화', '수', '목', '금', '토'];

const at = (dayOffset, hh, mm) => { const d = new Date(); d.setDate(d.getDate() + dayOffset); d.setHours(hh, mm, 0, 0); return d.getTime(); };
const pad = (n) => String(n).padStart(2, '0');

function baseAlarm(o) {
  return { tz: 'Asia/Seoul', sound: true, vibrate: true, snoozeMin: 5, enabled: true, sync: 'synced', rev: 12, ...o };
}

function groupAlarm(o) {
  return baseAlarm({ kind: 'group', joined: false, dismissScope: 'SELF', snoozeScope: 'SELF', allowRemoteDismiss: false, allowRemoteSnooze: false, ...o });
}

const READINESS = () => [
  { id: 'exact', label: '정확한 알람', ok: true, why: '정해진 시각에 몇 초 안으로 울리게 해요. 꺼져 있으면 Android가 울림을 미룰 수 있어요.' },
  { id: 'notif', label: '알림', ok: true, why: '울림 화면과 스누즈 남은 시간을 보여 줘요.' },
  { id: 'fsi', label: '전체 화면 알림', ok: true, why: '잠금 화면 위에 울림 화면을 띄워요.' },
  { id: 'volume', label: '알람 음량', ok: false, problem: '알람 음량이 20%예요', fix: '음량 70%로', why: '알람 음량은 미디어 음량과 따로 정해져요.' },
  { id: 'battery', label: '배터리 최적화 제외', ok: true, why: '일부 제조사는 오래 쓰지 않은 앱의 예약을 지워요.' },
  { id: 'dnd', label: '방해 금지 중 알람 허용', ok: true, why: '방해 금지 모드에서도 알람은 울리게 해요.' },
];

function seedDemo() {
  return {
    v: 1, signedIn: true, ageOk: true, online: true,
    me: { name: '민서', email: 'minseo@example.com' },
    route: { name: 'today' }, filter: 'all', histFilter: 'all',
    devices: [
      { id: 'd1', name: 'Pixel 8', note: '이 기기', kind: 'phone', receiving: true, rev: 12, seen: '방금' },
      { id: 'd2', name: 'Galaxy Tab S9', note: '', kind: 'tablet', receiving: false, rev: 11, seen: '2일 전' },
      { id: 'web', name: 'Chrome · Windows', note: '웹 — 알람 기기 아님', kind: 'web', receiving: false, web: true, seen: '오늘' },
    ],
    readiness: READINESS(),
    alarms: [
      baseAlarm({ id: 'a1', kind: 'personal', h: 6, m: 40, days: [1, 2, 3, 4, 5], label: '출근 준비' }),
      groupAlarm({ id: 'g1', groupId: 'gr1', h: 7, m: 0, days: [1, 2, 3, 4, 5], label: '스터디 기상', joined: true }),
      baseAlarm({ id: 'a2', kind: 'personal', h: 9, m: 30, days: [0, 6], label: '주말 느긋하게', enabled: false, sync: 'local' }),
      groupAlarm({ id: 'g2', groupId: 'gr2', h: 8, m: 0, days: [6], label: '토요 산책', joined: false, rev: 4 }),
    ],
    groups: [
      {
        id: 'gr1', name: '새벽 스터디', role: 'Member', shareResponse: false,
        members: [
          { id: 'me', name: '민서', me: true, role: 'Member' },
          { id: 'm1', name: '하준', role: 'Owner', share: true, allowD: true, allowS: true },
          { id: 'm2', name: '서연', role: 'Admin', share: true, allowD: false, allowS: true },
          { id: 'm3', name: '도윤', role: 'Member', share: false, allowD: true },
          { id: 'm4', name: '지아', role: 'Member', share: false },
        ],
        round: {
          alarmId: 'g1', when: at(-1, 7, 0), updated: at(-1, 7, 4),
          states: { me: { s: 'dismissed', at: at(-1, 7, 2) }, m1: { s: 'dismissed', at: at(-1, 6, 59) }, m2: { s: 'snoozed', n: 1, at: at(-1, 7, 0) }, m3: { s: 'dismissed' }, m4: { s: 'none' } },
        },
      },
      {
        id: 'gr2', name: '우리 가족', role: 'Owner', shareResponse: true,
        members: [
          { id: 'me', name: '민서', me: true, role: 'Owner' },
          { id: 'f1', name: '엄마', role: 'Admin', share: true },
          { id: 'f2', name: '아빠', role: 'Member', share: false },
          { id: 'f3', name: '동생', role: 'Member', share: true },
        ],
        round: null,
      },
    ],
    invites: [
      { id: 'inv1', group: '한강 러닝 크루', inviter: '서연', members: 6, expires: '3일 후 만료',
        alarms: [{ label: '화목 러닝', h: 6, m: 0, days: [2, 4] }, { label: '일요 장거리', h: 7, m: 30, days: [0] }] },
    ],
    history: [
      { id: 'h1', at: at(-1, 7, 2), alarmId: 'g1', label: '스터디 기상', type: 'dismiss', scope: 'SELF', source: '이 기기' },
      { id: 'h2', at: at(-1, 6, 45), alarmId: 'a1', label: '출근 준비', type: 'dismiss', scope: 'SELF', source: '이 기기' },
      { id: 'h3', at: at(-1, 6, 40), alarmId: 'a1', label: '출근 준비', type: 'snooze', scope: 'SELF', source: '이 기기', n: 1 },
      { id: 'h4', at: at(-3, 7, 10), alarmId: 'g1', label: '스터디 기상', type: 'timeout', scope: 'SELF', source: '이 기기' },
      { id: 'h5', at: at(-3, 6, 52), alarmId: 'a1', label: '출근 준비', type: 'dismiss', scope: 'SELF', source: '계정 · Galaxy Tab S9' },
      { id: 'h6', at: at(-4, 21, 5), alarmId: 'test', label: '시험 울림', type: 'test', scope: 'DEVICE', source: '이 기기', heard: true },
    ],
    ring: null, snooze: {}, pendingRemote: {},
  };
}

function seedFirst() {
  const s = seedDemo();
  return {
    ...s, signedIn: false, ageOk: false,
    alarms: [], groups: [], history: [],
    devices: [s.devices[0]],
    route: { name: 'today' },
    invites: s.invites,
  };
}

const Store = {
  state: null,
  load() {
    try { const raw = localStorage.getItem(STORE_KEY); if (raw) { const s = JSON.parse(raw); if (s && s.v === 1) { this.state = s; return; } } } catch (_) { /* 손상 시 시드 */ }
    this.state = seedDemo();
  },
  save() { try { localStorage.setItem(STORE_KEY, JSON.stringify(this.state)); } catch (_) { /* 저장 불가 무시 */ } },
  reset(kind) { this.state = kind === 'first' ? seedFirst() : seedDemo(); this.save(); },
  alarm(id) { return this.state.alarms.find((a) => a.id === id); },
  group(id) { return this.state.groups.find((g) => g.id === id); },
  uid(p) { return p + Date.now().toString(36) + Math.random().toString(36).slice(2, 5); },
};

/* ── 형식 ─────────────────────────────── */
const fmt = {
  period: (h) => (h < 12 ? '오전' : '오후'),
  h12: (h) => ((h + 11) % 12) + 1,
  time: (h, m) => `${fmt.period(h)} ${fmt.h12(h)}:${pad(m)}`,
  clock: (h, m) => `${fmt.h12(h)}:${pad(m)}`,
  ts: (t) => { const d = new Date(t); return fmt.time(d.getHours(), d.getMinutes()); },
  days(days) {
    const s = [...days].sort().join(',');
    if (!days.length) return '한 번';
    if (s === '0,1,2,3,4,5,6') return '매일';
    if (s === '1,2,3,4,5') return '평일';
    if (s === '0,6') return '주말';
    return [1, 2, 3, 4, 5, 6, 0].filter((d) => days.includes(d)).map((d) => DAY_KO[d]).join(', ');
  },
  remain(ms) {
    const mins = Math.max(0, Math.round(ms / 60000));
    const hh = Math.floor(mins / 60), mm = mins % 60;
    if (hh >= 24) return `${Math.floor(hh / 24)}일 ${hh % 24}시간 후`;
    if (!hh) return `${mm}분 후`;
    return mm ? `${hh}시간 ${mm}분 후` : `${hh}시간 후`;
  },
  dayHeader(t) {
    const d = new Date(t); const today = new Date(); today.setHours(0, 0, 0, 0);
    const diff = Math.round((new Date(d).setHours(0, 0, 0, 0) - today.getTime()) / 86400000);
    if (diff === 0) return '오늘';
    if (diff === -1) return '어제';
    if (diff === 1) return '내일';
    return `${d.getMonth() + 1}월 ${d.getDate()}일 ${DAY_KO[d.getDay()]}요일`;
  },
  whenShort(t) {
    const h = fmt.dayHeader(t);
    return `${h === '오늘' || h === '내일' ? h : h.replace(/요일$/, '')} ${fmt.ts(t)}`;
  },
};

/* 다음 회차(시연용 단순 계산: 기기 현지 시각, DST 판정 없음) */
function nextOccurrence(a, now = Date.now()) {
  for (let i = 0; i <= 7; i++) {
    const d = new Date(now); d.setDate(d.getDate() + i); d.setHours(a.h, a.m, 0, 0);
    if (d.getTime() <= now) continue;
    if (!a.days.length || a.days.includes(d.getDay())) return d.getTime();
  }
  return null;
}

function isActive(a) { return a.kind === 'group' ? a.enabled && a.joined : a.enabled; }

function nextRing() {
  const s = Store.state;
  const snoozed = Object.entries(s.snooze).map(([id, v]) => ({ a: Store.alarm(id) || (id === 'test' ? null : null), t: v.until, snoozed: true })).filter((x) => x.a);
  const list = s.alarms.filter(isActive).map((a) => ({ a, t: nextOccurrence(a) })).filter((x) => x.t);
  return [...snoozed, ...list].sort((x, y) => x.t - y.t)[0] || null;
}

function upcoming(a, n = 3) {
  const out = []; let t = Date.now();
  for (let i = 0; i < n; i++) { const x = nextOccurrence(a, t); if (!x) break; out.push(x); t = x + 60000; }
  return out;
}
