/* 상태·시드·시연용 다음 울림 계산. 실제 계획/회차 계산은 shared가 한다(시안은 단순 계산, DST 판정 없음). */
(function () {
  'use strict';
  const KEY = 'letsalarm-brand-duolingo-v1';
  const DAY_KO = ['일', '월', '화', '수', '목', '금', '토'];
  const DAY_FULL = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];
  const WEEK_ORDER = [1, 2, 3, 4, 5, 6, 0];

  let seq = 100;
  const uid = (p) => p + (++seq).toString(36) + Math.random().toString(36).slice(2, 5);

  function dayKey(d) { return d.getFullYear() + '-' + (d.getMonth() + 1) + '-' + d.getDate(); }
  function at(daysAgo, hh, mm) {
    const d = new Date(); d.setDate(d.getDate() - daysAgo); d.setHours(hh, mm, 0, 0); return d.getTime();
  }

  function demo() {
    return {
      firstRun: false,
      signedIn: true,
      notif: 'granted',
      battery: 'warn',
      me: { name: '나', display: '지우' },
      groups: [
        { id: 'g1', name: '아침 스터디', tone: 'brand', role: 'admin', myShare: true,
          members: [
            { id: 'm1', name: '민지', share: true, consentDismiss: true, consentSnooze: false },
            { id: 'm2', name: '준호', share: true, consentDismiss: true, consentSnooze: true },
            { id: 'm3', name: '서연', share: false },
            { id: 'm4', name: '도윤', share: false },
          ] },
        { id: 'g2', name: '룸메이트', tone: 'sun', role: 'member', myShare: false,
          members: [
            { id: 'm5', name: '하린', share: true, consentDismiss: false, consentSnooze: false },
            { id: 'm6', name: '태오', share: false },
          ] },
      ],
      alarms: [
        { id: 'a1', kind: 'personal', h: 6, m: 40, days: [1, 2, 3, 4, 5], label: '아침 운동', on: true, snoozeMin: 5, sync: 'synced', migrated: true },
        { id: 'a2', kind: 'group', groupId: 'g1', h: 7, m: 0, days: [1, 2, 3, 4, 5], label: '스터디 출석', on: true, joined: true, snoozeMin: 10,
          dismissScope: 'group', snoozeScope: 'self', allowDismiss: true, allowSnooze: false, sync: 'synced' },
        { id: 'a3', kind: 'group', groupId: 'g1', h: 8, m: 30, days: [6], label: '주말 모의고사', on: true, joined: false, snoozeMin: 5,
          dismissScope: 'self', snoozeScope: 'self', allowDismiss: false, allowSnooze: false, sync: 'synced' },
        { id: 'a4', kind: 'group', groupId: 'g2', h: 7, m: 30, days: [4], label: '분리수거 날', on: true, joined: true, snoozeMin: 5,
          dismissScope: 'self', snoozeScope: 'self', allowDismiss: false, allowSnooze: false, sync: 'pending' },
        { id: 'a5', kind: 'personal', h: 22, m: 30, days: [0, 1, 2, 3, 4, 5, 6], label: '약 먹기', on: false, snoozeMin: 5, sync: 'local' },
      ],
      history: [
        { id: 'h1', ts: at(1, 7, 2), alarmId: 'a2', label: '스터디 출석', type: 'dismiss', scope: 'group', src: 'device' },
        { id: 'h2', ts: at(1, 6, 46), alarmId: 'a1', label: '아침 운동', type: 'dismiss', scope: 'self', src: 'device' },
        { id: 'h3', ts: at(1, 6, 41), alarmId: 'a1', label: '아침 운동', type: 'snooze', scope: 'self', src: 'device' },
        { id: 'h4', ts: at(2, 7, 1), alarmId: 'a2', label: '스터디 출석', type: 'groupApplied', scope: 'group', src: 'account', by: '민지' },
        { id: 'h5', ts: at(2, 6, 42), alarmId: 'a1', label: '아침 운동', type: 'dismiss', scope: 'self', src: 'device' },
        { id: 'h6', ts: at(3, 6, 40), alarmId: 'a1', label: '아침 운동', type: 'dismiss', scope: 'self', src: 'device' },
        { id: 'h7', ts: at(3, 7, 10), alarmId: 'a2', label: '스터디 출석', type: 'timeout', scope: 'self', src: 'device' },
        { id: 'h8', ts: at(4, 6, 44), alarmId: 'a1', label: '아침 운동', type: 'dismiss', scope: 'self', src: 'device' },
        { id: 'h9', ts: at(5, 6, 41), alarmId: 'a1', label: '아침 운동', type: 'dismiss', scope: 'self', src: 'device' },
        { id: 'h10', ts: at(6, 21, 12), alarmId: null, label: '1분 시험 울림', type: 'test', scope: 'self', src: 'device', heard: true },
      ],
      round: { // 현재 회차(스터디 출석 07:00)의 공개 멤버 응답 — 시연용
        g1: { alarmId: 'a2', m1: 'dismiss', m2: 'pending' },
        g2: { alarmId: 'a4', m5: 'pending' },
      },
      invite: { id: 'inv1', group: '새벽 러닝 크루', from: '하준', members: 7, alarms: [
        { id: 'ia1', label: '토요일 러닝', h: 5, m: 50, days: [6] },
        { id: 'ia2', label: '평일 스트레칭', h: 6, m: 20, days: [1, 3, 5] },
      ] },
      ringing: null,
    };
  }

  function first() {
    return {
      firstRun: true, signedIn: false, notif: 'ask', battery: 'warn', me: { name: '나', display: '' },
      groups: [], alarms: [], history: [], round: {}, ringing: null,
      invite: { id: 'inv1', group: '새벽 러닝 크루', from: '하준', members: 7, alarms: [
        { id: 'ia1', label: '토요일 러닝', h: 5, m: 50, days: [6] },
        { id: 'ia2', label: '평일 스트레칭', h: 6, m: 20, days: [1, 3, 5] },
      ] },
    };
  }

  let state = load() || demo();
  function load() { try { const s = JSON.parse(localStorage.getItem(KEY)); return s && s.alarms ? s : null; } catch { return null; } }
  function save() { try { localStorage.setItem(KEY, JSON.stringify(state)); } catch { /* 시안: 무시 */ } }
  function reset(kind) { state = kind === 'first' ? first() : demo(); save(); return state; }

  const pad = (n) => String(n).padStart(2, '0');
  const fmtTime = (h, m) => pad(h) + ':' + pad(m);
  const fmtTs = (ts) => { const d = new Date(ts); return fmtTime(d.getHours(), d.getMinutes()); };

  function daysLabel(days) {
    const s = [...days].sort().join(',');
    if (s === '0,1,2,3,4,5,6') return '매일';
    if (s === '1,2,3,4,5') return '평일';
    if (s === '0,6') return '주말';
    if (!days.length) return '한 번';
    return WEEK_ORDER.filter((d) => days.includes(d)).map((d) => DAY_KO[d]).join(' ');
  }

  function groupOf(a) { return a.kind === 'group' ? state.groups.find((g) => g.id === a.groupId) : null; }
  function active(a) { return a.on && (a.kind === 'personal' || a.joined); }

  /* 다음 울림(시연용 단순 계산) */
  function nextFire(a, from) {
    const now = from || new Date();
    if (a.snoozedUntil && a.snoozedUntil > now.getTime()) return new Date(a.snoozedUntil);
    for (let i = 0; i < 8; i++) {
      const d = new Date(now); d.setDate(d.getDate() + i); d.setHours(a.h, a.m, 0, 0);
      if (d <= now) continue;
      if (!a.days.length || a.days.includes(d.getDay())) return d;
    }
    return null;
  }
  function upcoming(a, n) {
    const out = []; let from = new Date();
    for (let i = 0; i < n; i++) { const d = nextFire({ ...a, snoozedUntil: null }, from); if (!d) break; out.push(d); from = new Date(d.getTime() + 1000); }
    return out;
  }
  function nextActive() {
    let best = null;
    for (const a of state.alarms) {
      if (!active(a)) continue;
      const d = nextFire(a);
      if (d && (!best || d < best.at)) best = { alarm: a, at: d };
    }
    return best;
  }
  function untilText(d) {
    const ms = d - Date.now();
    const min = Math.max(1, Math.round(ms / 60000));
    const hh = Math.floor(min / 60), mm = min % 60;
    if (hh >= 24) return Math.floor(hh / 24) + '일 ' + (hh % 24) + '시간 후';
    if (hh) return hh + '시간 ' + mm + '분 후';
    return mm + '분 후';
  }
  function whenText(d) {
    const now = new Date();
    const diff = Math.round((new Date(d).setHours(0, 0, 0, 0) - new Date(now).setHours(0, 0, 0, 0)) / 86400000);
    const day = diff === 0 ? '오늘' : diff === 1 ? '내일' : DAY_FULL[d.getDay()];
    return day + ' ' + fmtTime(d.getHours(), d.getMinutes());
  }

  /* 본인 기록: 직접 해제한 날 연속 일수(제안 — 그룹에 공개하지 않는 내 기록) */
  function directDays() {
    const set = new Set(state.history.filter((e) => e.type === 'dismiss' && e.src === 'device').map((e) => dayKey(new Date(e.ts))));
    return set;
  }
  function streak() {
    const set = directDays();
    let n = 0; const d = new Date();
    if (!set.has(dayKey(d))) d.setDate(d.getDate() - 1);
    while (set.has(dayKey(d))) { n++; d.setDate(d.getDate() - 1); }
    return n;
  }
  function weekDots() {
    const set = directDays(); const today = new Date();
    const monday = new Date(today); monday.setDate(today.getDate() - ((today.getDay() + 6) % 7));
    return WEEK_ORDER.map((wd, i) => {
      const d = new Date(monday); d.setDate(monday.getDate() + i);
      return { label: DAY_KO[wd], done: set.has(dayKey(d)), today: dayKey(d) === dayKey(today), future: d > today && dayKey(d) !== dayKey(today) };
    });
  }

  function addHistory(e) { state.history.unshift(Object.assign({ id: uid('h'), ts: Date.now(), src: 'device' }, e)); }

  window.LA.store = {
    get state() { return state; }, save, reset, uid, DAY_KO, DAY_FULL, WEEK_ORDER,
    fmtTime, fmtTs, daysLabel, groupOf, active, nextFire, upcoming, nextActive, untilText, whenText, streak, weekDots, addHistory, dayKey,
  };
})();
